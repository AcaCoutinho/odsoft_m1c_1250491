#!/bin/sh
# Repeats load tests in the way docs/project-2/protocolo-medicao.md describes. Nothing else may be deployed meanwhile.
#   ./campaign.sh staging library|users capacity            the most requests per second that one instance handles
#   ./campaign.sh staging library|users load [times]        the peak, with each number of instances from the initial to the maximum
#   ./campaign.sh staging library|users elasticity [times]  a peak that comes and goes: scale.sh against a fixed number of instances
#   ./campaign.sh staging library|users report [text]       the results so far, or only those with that text in the name
# Leaves the service with the initial number of instances. The variables of load.sh and scale.sh also apply.
set -eu
cd "$(dirname "$0")"
env=$1
service=$2
campaign=$3
. "./environments/$env.env"
case $service in
    library) min=$LIBRARY_REPLICAS ;;
    users) min=$USERS_REPLICAS ;;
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

table() {
    if command -v column >/dev/null; then column -t -s,; else cat; fi
}

[ "$campaign" != report ] || { report "${4:-}" | table; exit; }
[ "$env" != prod ] || { echo "no campaigns in prod" >&2; exit 2; }
id=$(date -u +%H%M%S)
scaler=
trap 'kill $scaler 2>/dev/null || true; instances "$min"' EXIT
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
    *) echo "unknown campaign: $campaign" >&2; exit 2 ;;
esac
