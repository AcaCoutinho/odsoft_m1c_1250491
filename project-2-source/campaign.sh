#!/bin/sh
# Repeats load tests in the way docs/project-2/protocolo-medicao.md describes. Nothing else may be deployed meanwhile.
#   ./campaign.sh staging library|users capacity            the most requests per second that one instance handles
#   ./campaign.sh staging library|users load [times]        the peak, with each number of instances from the initial to the maximum
#   ./campaign.sh staging library|users elasticity [times]  a peak that comes and goes: scale.sh against a fixed number of instances
#   ./campaign.sh staging library|users failure [times]     loses one instance (crash), one that stops answering (hang), and, for the
#                                                           library, all of the users service for OUTAGE seconds (dependency)
#   ./campaign.sh staging library|users update [times]      a new version through deploy.sh, canary included
#   ./campaign.sh staging library|users rollback [times]    a version that is never healthy, given to Swarm without the canary
#                                                           (health), and one that breaks during the canary (canary)
#   ./campaign.sh staging library|users report [text]       the results so far, or only those with that text in the name
# failure, update and rollback send the normal load all the time, and compare the requests before, during and after the event.
# CASES="crash hang" runs only those. The new versions have the same code as the current one: only the event is measured.
# Leaves the service with its initial version and number of instances. The variables of load.sh and scale.sh also apply.
set -eu
cd "$(dirname "$0")"
env=$1
service=$2
campaign=$3
. "./environments/$env.env"
case $service in
    library) min=$LIBRARY_REPLICAS variable=LIBRARY_IMAGE dir=psoft-project-2024-g1 ;;
    users) min=$USERS_REPLICAS variable=USERS_IMAGE dir=lms-authnusers ;;
    *) echo "unknown service: $service" >&2; exit 2 ;;
esac
name="${STACK}_$service"

# Requests, latency, and the average CPU of all the instances of the service and of its database (100 is one CPU)
report() {
    echo "run,result,requests/s,not sent,errors %,p50 ms,p95 ms,p99 ms,cpu,db cpu"
    for run in load/results/*"-$env-$service-"*"$1"*/; do
        [ -f "$run/summary.csv" ] || continue
        cpu=$(awk -F, -v s="$service" 'NR > 1 { split($2, n, "."); if (!($1 in t)) { t[$1]; samples++ } if (n[1] == s) a += $3; if (n[1] == s "-db") b += $3 }
            END { if (samples) printf "%.0f,%.0f", a / samples, b / samples; else printf "," }' "$run/stats.csv" 2>/dev/null || echo ,)
        echo "$(basename "$run"),$(sed -n 's/^result: //p' "$run/conditions.txt"),$(tail -1 "$run/summary.csv" | cut -d, -f2-7),$cpu"
    done
}

# instances <number>: changes them and waits until they are all healthy
instances() {
    docker service scale -d "$name=$1" >/dev/null
    tries=90
    until [ "$(docker service ps --filter desired-state=running --format '{{.CurrentState}}' "$name" | grep -c '^Running')" = "$1" ]; do
        tries=$((tries - 1))
        [ "$tries" -gt 0 ] || { echo "$name did not get to $1 healthy instances" >&2; exit 1; }
        sleep 2
    done
}

# load <profile> <label>: shows the result. Not meeting the criteria (99) is a result, anything else stops the campaign
load() {
    code=0
    LABEL=$2 ./load.sh "$env" "$service" "$1" || code=$?
    [ "$code" = 0 ] || [ "$code" = 99 ] || exit "$code"
    sleep 5 # the requests still waiting finish
}

# event <text>: adds it to the events of the current run
event() {
    echo "$(date +%s),$1" >> "$run_dir/events.csv"
    echo "  $(date -u +%H:%M:%S) $1"
}

# during <label>: starts the normal load and returns after BEFORE seconds of measurements
during() {
    LABEL=$1 ./load.sh "$env" "$service" normal > "$output" 2>&1 &
    loader=$!
    until docker inspect lms-load >/dev/null 2>&1; do
        kill -0 "$loader" 2>/dev/null || { cat "$output" >&2; exit 1; }
        sleep 1
    done
    run_dir=$(ls -d load/results/*-"$1" | tail -1)
    echo "$(basename "$run_dir")"
    sleep $((WARMUP + BEFORE))
}

# finished: waits for the end of the load and compares the requests before "start", until "recovered" and after it.
# A request belongs to the moment it was sent, not to the one it was answered.
finished() {
    code=0
    wait "$loader" || code=$?
    loader=
    [ "$code" = 0 ] || [ "$code" = 99 ] || { cat "$output" >&2; exit "$code"; }
    start=$(sed -n 's/,start$//p' "$run_dir/events.csv")
    end=$(sed -n 's/,recovered$//p' "$run_dir/events.csv")
    gzip -dc "$run_dir/requests.csv.gz" | awk -F, -v start="$start" -v end="$end" '
        /,main,/ { sent = ($2 - $3) / 1000; print (sent < start ? 1 : sent < end ? 2 : 3), $3, /,false,/ ? 1 : 0, int(sent) }' |
        sort -k1,1n -k2,2n | awk '
            function show() {
                if (n) printf "%s,%d,%d,%d,%.2f,%.1f,%.1f,%.1f,%d\n", name[phase], last - first + 1, n, failed, failed * 100 / n,
                    ms[int((n + 1) / 2)], ms[int((n * 95 + 99) / 100)], ms[n], bad
            }
            BEGIN { split("before during after", name, " "); print "phase,seconds,requests,failed,failed_pct,p50_ms,p95_ms,max_ms,seconds_with_failures" }
            $1 != phase { show(); phase = $1; n = failed = bad = 0; first = last = $4 }
            { ms[++n] = $2; if ($4 < first) first = $4; if ($4 > last) last = $4 }
            $3 { failed++; if (!((phase, $4) in seen)) { seen[phase, $4]; bad++ } }
            END { show() }' > "$run_dir/phases.csv"
    # Without enough of the end there is nothing to say about the recovery
    after=$(sed -n 's/^after,\([0-9]*\),.*/\1/p' "$run_dir/phases.csv")
    if [ "${after:-0}" -lt 20 ]; then
        echo "does not count: the load ended too soon after the recovery, use a longer DURATION" | tee -a "$run_dir/conditions.txt"
    fi
}

# The phases of each run, and the seconds from the start to each event
phases() {
    echo "run,phase,seconds,requests,failed,failed %,p50 ms,p95 ms,max ms,seconds with failures"
    for run in load/results/*"-$env-$service-"*"$1"*/; do
        [ -f "$run/phases.csv" ] || continue
        sed "1d; s/^/$(basename "$run"),/" "$run/phases.csv"
    done
}
moments() {
    for run in load/results/*"-$env-$service-"*"$1"*/; do
        [ -f "$run/phases.csv" ] || continue
        basename "$run"
        awk -F, '$2 == "start" { start = $1 } { text = $0; sub(/^[0-9]*,/, "", text); printf "  %4d s  %s\n", $1 - start, text }' "$run/events.csv"
    done
}

# healthy <service> [<container>]: how many healthy instances it has, without counting that one
healthy() {
    docker ps -q --filter "label=com.docker.swarm.service.name=$1" --filter health=healthy | grep -cvx "${2:-none}" || true
}

# until_is <seconds> <expected> <command>...: waits until the command prints that
until_is() {
    limit=$(($(date +%s) + $1))
    expected=$2
    shift 2
    until [ "$("$@")" = "$expected" ]; do
        [ "$(date +%s)" -lt "$limit" ] || { echo "did not happen in time: $* = $expected" >&2; exit 1; }
        sleep 1
    done
}

status_of() {
    curl -s -m 5 -o /dev/null -w '%{http_code}' "$@" || true
}

current_image() {
    docker service inspect --format '{{.Spec.TaskTemplate.ContainerSpec.Image}}' "$name"
}

update_status() {
    docker service inspect --format '{{json .UpdateStatus}}' "$name"
}

# replace <image>: only the update by Swarm, without the canary. Leaves in $outcome how it ended.
replace() {
    status=$(update_status)
    env "$variable=$1" ./env.sh "$env" up "$service" >/dev/null
    going_back=
    tries=600
    while :; do
        now=$(update_status)
        case $now in
            "$status" | *'"State":"updating"'*) ;;
            *'"State":"rollback_started"'*)
                [ -n "$going_back" ] || [ -z "${run_dir:-}" ] || event "Swarm detected it and is going back"
                going_back=yes
                ;;
            *) break ;;
        esac
        tries=$((tries - 1))
        [ "$tries" -gt 0 ] || { echo "the update of $name did not end: $now" >&2; exit 1; }
        sleep 1
    done
    outcome=$(echo "$now" | sed 's/.*"State":"\([a-z_]*\)".*/\1/')
}

# variant <name> <lines of a Dockerfile>: an image with the current version and something different. It stays in this machine.
variant() {
    docker tag "$(docker image inspect --format '{{.Id}}' "$original")" "lms-campaign-$service:base"
    printf 'FROM lms-campaign-%s:base\nLABEL campaign=%s-%s\n%s\n' "$service" "$id" "$1" "$2" |
        docker build -q -t "lms-campaign-$service:$1" - >/dev/null
}

# deploy <image>: deploy.sh, with its output in deploy.log and the steps of the canary as events. Leaves its exit code in $code.
deploy() {
    { code=0; ./deploy.sh "$env" "$service" "$1" "$commit" 2>&1 || code=$?; echo "exit code: $code"; } |
        while IFS= read -r line; do
            echo "$(date -u +%H:%M:%S) $line" >> "$run_dir/deploy.log"
            case $line in "canary"*) event "$line" ;; esac
        done
    code=$(sed -n 's/.* exit code: //p' "$run_dir/deploy.log")
}

# Whatever happened, the environment goes back to how it was
restore() {
    kill ${scaler:-} ${loader:-} ${watcher:-} 2>/dev/null || true
    [ -z "$loader" ] || docker rm -f lms-load >/dev/null 2>&1 || true
    run_dir=
    [ "$(docker service inspect --format '{{.Spec.Mode.Replicated.Replicas}}' "${STACK}_users")" != 0 ] ||
        docker service scale -d "${STACK}_users=$USERS_REPLICAS" >/dev/null
    [ "$(current_image)" = "$original" ] || replace "$original"
    instances "$min"
    docker rmi -f $(docker images --format '{{.Repository}}:{{.Tag}}' "lms-campaign-$service") >/dev/null 2>&1 || true
    rm -f "$output"
    until_is 180 "$USERS_REPLICAS" healthy "${STACK}_users"
}

table() {
    if command -v column >/dev/null; then column -t -s,; else cat; fi
}

if [ "$campaign" = report ]; then
    report "${4:-}" | table
    phases "${4:-}" | table
    moments "${4:-}"
    exit
fi
[ "$env" != prod ] || { echo "no campaigns in prod" >&2; exit 2; }
id=$(date -u +%H%M%S)
scaler=
loader=
watcher=
output=$(mktemp) # not $log, which names a result in elasticity
original=$(current_image)
trap restore EXIT
trap 'exit 1' HUP INT TERM

case $campaign in
    capacity)
        instances 1
        export DURATION="${DURATION:-60}"
        # An instance that has just started is slow: these requests only warm it up
        load "${START:-50}" "c$id-warmup"
        good=0
        rate=${START:-50}
        bad=
        # Doubles until it fails, then halves the interval twice. A failure only counts if it happens again: the first time at a
        # higher rate, Java may still be getting faster.
        steps=3
        while [ "$steps" -gt 0 ]; do
            load "$rate" "c$id"
            [ "$code" = 0 ] || load "$rate" "c$id-again"
            if [ "$code" = 0 ]; then good=$rate; else bad=$rate; fi
            if [ -z "$bad" ]; then
                rate=$((rate * 2))
            else
                steps=$((steps - 1))
                rate=$(((good + bad) / 2))
            fi
        done
        report "c$id" | table
        [ "$good" -gt 0 ] || { echo "one instance does not even handle $bad requests/s: try a lower START" >&2; exit 1; }
        variable=$(echo "$service" | tr '[:lower:]' '[:upper:]')_CAPACITY
        echo "$variable=$good for environments/$env.env (failed at $bad)"
        ;;
    load)
        times=${4:-3}
        run=1
        export WARMUP="${WARMUP:-60}" # the instances just added are slow at first
        while [ "$run" -le "$times" ]; do
            # Every other time in the opposite order, so that something that changes with time does not favour one of them
            order=$(seq "$min" "$MAX_REPLICAS")
            [ $((run % 2)) = 1 ] || order=$(echo "$order" | sort -rn)
            for n in $order; do
                instances "$n"
                load high "l$id-x$n"
            done
            run=$((run + 1))
        done
        report "l$id" | table
        ;;
    elasticity)
        times=${4:-3}
        run=1
        export DURATION="${DURATION:-300}"
        while [ "$run" -le "$times" ]; do
            for mode in auto "$min" "$MAX_REPLICAS"; do
                if [ "$mode" = auto ]; then instances "$min"; else instances "$mode"; fi
                if [ "$mode" = auto ]; then
                    log=$(mktemp)
                    ./scale.sh "$env" "$service" > "$log" &
                    scaler=$!
                fi
                load elastic "e$id-$mode"
                if [ -n "$scaler" ]; then
                    kill "$scaler" 2>/dev/null || true
                    wait "$scaler" 2>/dev/null || true
                    scaler=
                    mv "$log" "$(ls -d load/results/*-"e$id-$mode" | tail -1)/scale.csv"
                    chmod 644 "$(ls -d load/results/*-"e$id-$mode" | tail -1)/scale.csv"
                fi
            done
            run=$((run + 1))
        done
        report "e$id" | table
        # From each decision to grow until the instances were ready, and how many were running on average
        for log in load/results/*-"e$id-auto"/scale.csv; do
            awk -F, 'NR == 1 { next }
                { n++; sum += $4 }
                since && $4 >= goal { printf "  %d instances ready after %d s\n", goal, $2 - since; since = 0 }
                $6 ~ /^up/ { since = $2 ? $2 : 1; goal = $5 }
                $6 ~ /^(up|down)/ { print "  " $1 ", " $3 " requests/s: " $6 }
                END { printf "  on average %.1f instances\n", sum / n }' "$log"
        done
        ;;
    failure | update | rollback)
        times=${4:-3}
        run=1
        export WARMUP="${WARMUP:-60}"
        BEFORE=${BEFORE:-60}
        OUTAGE=${OUTAGE:-60}
        commit=$(docker image inspect --format '{{range .Config.Env}}{{println .}}{{end}}' "$original" | sed -n 's/^APP_COMMIT=//p')
        case $campaign in
            failure)
                export DURATION="${DURATION:-300}"
                cases="crash hang"
                [ "$service" = users ] || cases="$cases dependency"
                ;;
            update)
                export DURATION="${DURATION:-480}"
                cases=same
                variant same ""
                ;;
            rollback)
                export DURATION="${DURATION:-420}"
                cases="health canary"
                # The same intervals as the real one
                variant health "$(sed -n '/^HEALTHCHECK/p' "$dir/Dockerfile")
CMD exit 1"
                # Healthy at first. It stops after 90 s, when the canary already gets requests
                variant canary 'ENTRYPOINT ["timeout", "-s", "KILL", "90", "java", "-jar", "app.jar"]'
                ;;
        esac
        while [ "$run" -le "$times" ]; do
            for kind in ${CASES:-$cases}; do
                instances "$min"
                during "$campaign$id-$kind"
                case $kind in
                    crash | hang)
                        victim=$(docker ps -q --filter "label=com.docker.swarm.service.name=$name" | head -1)
                        event start
                        # STOP freezes the process: the connections are accepted and never answered
                        if [ "$kind" = crash ]; then signal=KILL; else signal=STOP; fi
                        docker kill -s "$signal" "$victim" >/dev/null
                        until_is 180 "$((min - 1))" healthy "$name" "none"
                        event "detected"
                        until_is 240 "$min" healthy "$name" "$victim"
                        ;;
                    dependency)
                        event start
                        docker service scale -d "${STACK}_users=0" >/dev/null
                        until_is 60 0 healthy "${STACK}_users"
                        event "no users instances"
                        sleep $((OUTAGE / 2))
                        # It cannot create anything: the account comes first, and there is nobody to create it
                        event "login answers $(status_of "http://127.0.0.1:$USERS_PORT/api/public/login" -H 'Content-Type: application/json' -d '{}')"
                        event "registration of a reader answers $(status_of "http://127.0.0.1:$LIBRARY_PORT/api/readers" \
                            -d username=campaign@mail.pt -d password=Campaign1 -d fullName=Campaign -d birthDate=2000-01-01 -d phoneNumber=912345678 -d gdpr=true)"
                        sleep $((OUTAGE / 2))
                        docker service scale -d "${STACK}_users=$USERS_REPLICAS" >/dev/null
                        event "users starting"
                        until_is 180 200 status_of "http://127.0.0.1:$USERS_PORT/actuator/health"
                        event "users answers"
                        until_is 180 "$USERS_REPLICAS" healthy "${STACK}_users"
                        ;;
                    same)
                        event start
                        deploy "lms-campaign-$service:same"
                        [ "$code" = 0 ] && [ "$(current_image)" = "lms-campaign-$service:same" ] || { cat "$run_dir/deploy.log" >&2; exit 1; }
                        ;;
                    health)
                        event start
                        replace "lms-campaign-$service:health"
                        [ "$outcome" = rollback_completed ] || { echo "Swarm did not go back: $outcome" >&2; exit 1; }
                        ;;
                    canary)
                        event start
                        # The moment it breaks: from there to its removal is the time deploy.sh takes to react
                        docker events --filter "label=com.docker.swarm.service.name=$name-canary" --filter event=die \
                            --format '{{.Time}},the canary stopped' >> "$run_dir/events.csv" &
                        watcher=$!
                        deploy "lms-campaign-$service:canary"
                        kill "$watcher" 2>/dev/null || true
                        watcher=
                        [ "$code" != 0 ] || { echo "deploy.sh accepted the version that breaks" >&2; exit 1; }
                        ;;
                    *) echo "unknown case: $kind" >&2; exit 2 ;;
                esac
                event recovered
                [ "$campaign" != rollback ] || [ "$(current_image)" = "$original" ] || { echo "$name is not on $original" >&2; exit 1; }
                finished
                # Every repetition starts from the same version. This also shows that the version before the update still runs
                [ "$(current_image)" = "$original" ] || (run_dir=; replace "$original")
            done
            run=$((run + 1))
        done
        phases "$campaign$id" | table
        moments "$campaign$id"
        ;;
    *) echo "unknown campaign: $campaign" >&2; exit 2 ;;
esac
