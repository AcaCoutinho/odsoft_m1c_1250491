#!/bin/sh
# Adjusts the number of instances of one service to its load, from the initial number up to MAX_REPLICAS:
#   ./scale.sh staging library          until it is stopped (Ctrl+C); the instances stay as they are
#   ./scale.sh staging library 600      for 600 seconds
# Every INTERVAL seconds it reads from the gateway how many requests per second the service got, and wants enough instances for
# each one to get at most TARGET % of its capacity (CAPACITY in environments/<env>.env, measured by campaign.sh).
# If the current ones are already at their limit, the requests that got through do not show the real demand: it doubles them.
# It adds instances at once, but only removes them after DOWN_AFTER checks in a row with too many.
# Prints one CSV line for each check.
set -eu
cd "$(dirname "$0")"
env=$1
service=$2
seconds=${3:-}
. "./environments/$env.env"
case $service in
    library) capacity=${LIBRARY_CAPACITY:-} min=$LIBRARY_REPLICAS ;;
    users) capacity=${USERS_CAPACITY:-} min=$USERS_REPLICAS ;;
    *) echo "unknown service: $service" >&2; exit 2 ;;
esac
max=${MAX_REPLICAS:-}
[ -n "$capacity" ] && [ -n "$max" ] || {
    echo "$env needs MAX_REPLICAS and the capacity of $service: run ./campaign.sh staging $service capacity" >&2
    exit 2
}
INTERVAL=${INTERVAL:-10}
TARGET=${TARGET:-70} # the rest is for the time a new instance takes to start, and to be fast
DOWN_AFTER=${DOWN_AFTER:-6}
name="${STACK}_$service"

# Requests the service got since the gateway started. Fails while the gateway is being replaced.
requests() {
    gateway=$(docker ps -q --filter "label=com.docker.swarm.service.name=${STACK}_gateway" | head -1)
    [ -n "$gateway" ] && metrics=$(docker exec "$gateway" wget -q -O - http://127.0.0.1:8082/metrics) || return 1
    echo "$metrics" | awk -v service="service=\"$service@swarm\"" '
        /^traefik_service_requests_total/ && index($0, service) { n += $NF } END { printf "%d\n", n }'
}

# Swarm keeps only one previous version of a service, and a change of instances counts as one: scaling during a deploy would
# leave it with nothing to roll back to. ponytail: only sees deploys of this machine, enough while there is only one
deploying() {
    pgrep -f "deploy.sh $env " >/dev/null
}

echo "time,seconds,requests_per_second,instances,wanted,action"
start=$(date +%s)
last_time=
last=
extra=0 # checks in a row with too many instances
needed=0 # the most instances wanted in those checks
while [ -z "$seconds" ] || [ $(($(date +%s) - start)) -lt "$seconds" ]; do
    now=$(date +%s)
    total=$(requests) || total=
    rate=
    # Without two readings of the same gateway there is no rate
    if [ -n "$total" ] && [ -n "$last" ] && [ "$total" -ge "$last" ]; then
        rate=$(((total - last) / (now - last_time)))
    fi
    last=$total
    last_time=$now

    current=$(docker service inspect --format '{{.Spec.Mode.Replicated.Replicas}}' "$name")
    running=$(docker service ps --filter desired-state=running --format '{{.CurrentState}}' "$name" | grep -c '^Running' || true)
    wanted=$current
    action=
    if deploying; then
        action=deploying
        extra=0
    elif [ -n "$rate" ]; then
        wanted=$(((rate * 100 + capacity * TARGET - 1) / (capacity * TARGET))) # rounded up
        if [ $((rate * 100)) -ge $((capacity * running * 95)) ] && [ "$running" = "$current" ] && [ "$wanted" -lt $((current * 2)) ]; then
            wanted=$((current * 2))
        fi
        [ "$wanted" -ge "$min" ] || wanted=$min
        [ "$wanted" -le "$max" ] || wanted=$max
        if [ "$wanted" -lt "$current" ]; then
            [ "$extra" -gt 0 ] || needed=$min
            extra=$((extra + 1))
            [ "$wanted" -le "$needed" ] || needed=$wanted
            if [ "$extra" -ge "$DOWN_AFTER" ]; then
                action="down to $needed"
                docker service scale -d "$name=$needed" >/dev/null
                extra=0
            fi
        else
            extra=0
            if [ "$wanted" -gt "$current" ]; then
                action="up to $wanted"
                docker service scale -d "$name=$wanted" >/dev/null
            fi
        fi
    fi
    echo "$(date -u +%H:%M:%S),$((now - start)),$rate,$running,$wanted,$action"
    pause=$((INTERVAL - $(date +%s) + now))
    [ "$pause" -le 0 ] || sleep "$pause"
done
