#!/bin/sh
# Load test of one service in a running environment, through its gateway. The measurement protocol is docs/project-2/protocolo-medicao.md
#   ./load.sh staging library|users normal     half of what the initial instances can handle
#   ./load.sh staging library|users high       one and a half times that: the peak
#   ./load.sh staging library|users elastic    from normal to high and back
#   ./load.sh staging library|users 120        120 requests per second
# Needs the capacity of one instance (CAPACITY in environments/<env>.env, measured by campaign.sh) or NORMAL_RPS and HIGH_RPS.
# Each run leaves its raw data, conditions and summary in load/results/. Ends with 99 if the acceptance criteria are not met.
# Variables: DURATION and WARMUP in seconds, MAX_P95 in milliseconds, LABEL to tell runs apart, LOAD_CPUS for the CPUs of the generator,
# TARGET_HOST to send the load from another machine (SECRETS_FILE must then be a copy of the secrets of that environment).
set -eu
cd "$(dirname "$0")"
env=$1
service=$2
profile=$3
[ "$env" != prod ] || { echo "no load tests in prod" >&2; exit 2; }
. "./environments/$env.env"
case $service in
    library) capacity=${LIBRARY_CAPACITY:-} replicas=$LIBRARY_REPLICAS ;;
    users) capacity=${USERS_CAPACITY:-} replicas=$USERS_REPLICAS ;;
    *) echo "unknown service: $service" >&2; exit 2 ;;
esac
K6=grafana/k6:2.4.0
WARMUP=${WARMUP:-30}
DURATION=${DURATION:-180}
MAX_P95=${MAX_P95:-500}
host=${TARGET_HOST:-127.0.0.1}

case $profile in
    normal | high | elastic)
        [ -n "$capacity" ] || { [ -n "${NORMAL_RPS:-}" ] && [ -n "${HIGH_RPS:-}" ]; } || {
            echo "unknown capacity of $service in $env: run ./campaign.sh $env $service capacity" >&2
            exit 2
        }
        low=${NORMAL_RPS:-$((capacity * replicas / 2))}
        high=${HIGH_RPS:-$((capacity * replicas * 3 / 2))}
        [ "$profile" != normal ] || high=$low
        ;;
    *[!0-9]* | '' | 0*) echo "unknown profile: $profile" >&2; exit 2 ;;
    *) low=$profile high=$profile ;;
esac

password=$(sed -n 's/^BOOTSTRAP_PASSWORD=//p' "${SECRETS_FILE:-environments/$env.secrets}")
results="$PWD/load/results/$(date -u +%Y%m%dT%H%M%SZ)-$env-$service-$profile${LABEL:+-$LABEL}"
mkdir -p "$results"

# The environment is on this machine: its data, versions and resources can be read
local=
if [ "$host" = 127.0.0.1 ]; then
    local=yes
    docker exec -i "$(docker ps -q --filter "label=com.docker.swarm.service.name=${STACK}_library-db")" \
        psql -q -v ON_ERROR_STOP=1 -U postgres -d library < load/seed.sql
fi

{
    echo "started: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
    echo "scripts: $(git rev-parse HEAD)$(git diff --quiet HEAD -- . || echo ' with local changes')"
    echo "target: $host, $env, $service"
    echo "profile: $profile, $low to $high requests/s, ${WARMUP}s of warm-up and ${DURATION}s measured"
    echo "criteria: p95 below $MAX_P95 ms, less than 1% of errors, less than 1% not sent"
    echo "generator: $K6 on $(uname -sm), CPUs: ${LOAD_CPUS:-all}"
    if [ -n "$local" ]; then
        docker info --format 'machine: {{.NCPU}} CPUs, {{.MemTotal}} bytes of memory, {{.OperatingSystem}} {{.Architecture}}, Docker {{.ServerVersion}}'
        docker service ls --filter "label=com.docker.stack.namespace=$STACK" --format 'service: {{.Name}} {{.Replicas}} {{.Image}}'
        docker service inspect --format 'limits: {{json .Spec.TaskTemplate.Resources.Limits}}' "${STACK}_$service"
        docker ps --format 'also running: {{.Names}}' | grep -v " ${STACK}_" || true
    fi
} > "$results/conditions.txt"

if [ -n "$local" ]; then
    (
        echo "time,container,cpu_pct,memory"
        while :; do
            docker stats --no-stream --format '{{.Name}},{{.CPUPerc}},{{.MemUsage}}' | sed -n "s/^${STACK}_/$(date -u +%H:%M:%S),/p" | sed 's/%//; s| / .*||'
        done
    ) > "$results/stats.csv" &
    sampler=$!
fi
# Without this, stopping the script would leave the load running
trap 'kill ${sampler:-} 2>/dev/null || true; [ ! -s "$results/k6.cid" ] || docker rm -f "$(cat "$results/k6.cid")" >/dev/null 2>&1 || true; rm -f "$results/k6.cid"' EXIT
trap 'exit 1' HUP INT TERM

# The password goes in the environment of docker, not in the command line
export PASSWORD="$password"
status=0
# The fixed name refuses a second load at the same time, which would spoil both
docker run --rm --name lms-load --cidfile "$results/k6.cid" --network host --user "$(id -u):$(id -g)" ${LOAD_CPUS:+--cpuset-cpus "$LOAD_CPUS"} \
    -v "$PWD/load:/load:ro" -v "$results:/results" \
    -e PASSWORD -e SERVICE="$service" -e PROFILE="$profile" -e LOW="$low" -e HIGH="$high" \
    -e K6_CSV_TIME_FORMAT=unix_milli -e WARMUP="$WARMUP" -e DURATION="$DURATION" -e MAX_P95="$MAX_P95" \
    -e LIBRARY="http://$host:$LIBRARY_PORT" -e USERS="http://$host:$USERS_PORT" \
    "$K6" run --quiet --no-usage-report --out csv=/results/requests.csv.gz /load/load.js > "$results/k6.log" 2>&1 || status=$?

case $status in
    0) verdict=PASS ;;
    99) verdict=FAIL ;;
    *) tail -20 "$results/k6.log" >&2; echo "the load test did not run: $results" >&2; exit 1 ;;
esac
# One line for each request is enough: the other metrics are repeated in every one of them
gzip -dc "$results/requests.csv.gz" | awk -F, 'NR == 1 || $1 == "http_req_duration"' | gzip > "$results/requests.tmp"
mv "$results/requests.tmp" "$results/requests.csv.gz"
echo "result: $verdict" >> "$results/conditions.txt"

echo "$verdict $service in $env, $profile: $low to $high requests/s ($results)"
column -t -s, "$results/summary.csv"
if [ -n "$local" ]; then
    # The average of each instance, and their sum for each service
    awk -F, 'NR > 1 { split($2, name, "."); cpu[$2] += $3; n[$2]++; of[$2] = name[1] }
        END { for (i in cpu) total[of[i]] += cpu[i] / n[i]; for (s in total) printf "cpu %-12s %6.0f%%\n", s, total[s] }' "$results/stats.csv" | sort
fi
exit "$status"
