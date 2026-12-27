#!/bin/sh
# Deploys one service to an environment and checks it; the other service is not touched:
#   ./deploy.sh dev library|users <image> <commit the image was built from>
# The image is the reference printed by publish.sh, or a local one.
# Where the environment has CANARY_STEPS, one instance of the new version first gets a share of the requests (see canary).
# If it fails, all the requests go back to the current version, which was not touched. Only then:
# Swarm replaces one instance at a time and goes back to the previous version if one of them is not healthy.
# This script does the same if the commit is wrong or the smoke tests fail. In both cases it fails.
set -eu
cd "$(dirname "$0")"
env=$1
service=$2
image=$3
commit=$4
case $service in
    library) variable=LIBRARY_IMAGE ;;
    users) variable=USERS_IMAGE ;;
    *) echo "unknown service: $service" >&2; exit 2 ;;
esac
. "./environments/$env.env"
name="${STACK}_$service"
job="$name-init"
canary="$name-canary"
gateway="${STACK}_gateway"
CANARY_REQUESTS=${CANARY_REQUESTS:-300} # sent in each step, 5 per second; real requests also count
tests= # the process that sends them
broken=
CANARY_MAX_ERRORS=1 # % of the requests to the canary answered with 5xx

current_image() {
    docker service inspect --format '{{.Spec.TaskTemplate.ContainerSpec.Image}}' "$1" 2>/dev/null || true
}

# The schema and the sample data are ready when the job completes
initialized() {
    tries=90
    idle=0
    while [ "$tries" -gt 0 ]; do
        case $(docker service ls --filter "name=$job" --format '{{.Replicas}}') in
            *"(1/1 completed)") return 0 ;;
        esac
        # Between two attempts there is always a task waiting; without any, Swarm gave up
        if docker service ps --format '{{.CurrentState}}' "$job" | grep -qvE '^(Failed|Rejected|Shutdown|Complete)'; then
            idle=0
        else
            idle=$((idle + 1))
            [ "$idle" -lt 3 ] || break
        fi
        tries=$((tries - 1))
        sleep 2
    done
    echo "$job did not complete" >&2
    return 1
}

# settled <service>: waits until Swarm finishes: every instance is healthy and runs the version of the service, which is the previous
# one if Swarm went back
settled() {
    sleep 3 # Swarm needs a moment to start the update
    tries=300
    while [ "$tries" -gt 0 ]; do
        state=$(docker service inspect --format '{{with .UpdateStatus}}{{.State}}{{end}}' "$1")
        case $state in
            *paused) break ;;
            updating | rollback_started) ;;
            *)
                wanted=$(docker service inspect --format '{{.Spec.Mode.Replicated.Replicas}}' "$1")
                tasks=$(docker service ps --no-trunc --filter desired-state=running --format '{{.Image}} {{.CurrentState}}' "$1")
                running=$(echo "$tasks" | grep -cF "$(current_image "$1") Running" || true)
                [ "$running" = "$wanted" ] && [ "$(echo "$tasks" | wc -l)" -eq "$wanted" ] && return 0
                ;;
        esac
        tries=$((tries - 1))
        sleep 2
    done
    echo "$1 did not become healthy (update: ${state:-none})" >&2
    return 1
}

# right_commit <service>: every instance must run the requested commit
right_commit() {
    for id in $(docker ps -q --filter "label=com.docker.swarm.service.name=$1"); do
        docker exec "$id" wget -q -O - http://127.0.0.1:8080/api/public/environment | grep -qF "\"commit\":\"$commit\"" || {
            echo "instance $id does not run commit $commit" >&2
            return 1
        }
    done
}

gateway_update() {
    docker service inspect --format '{{json .UpdateStatus}}' "$gateway" 2>/dev/null || true
}

# Runs a command inside the gateway
in_gateway() {
    docker exec -i "$(docker ps -q --filter "label=com.docker.swarm.service.name=$gateway" | head -1)" "$@"
}

# split <weight>: the canary gets that % of the requests, the current version the others
split() {
    # Traefik reads the .yml files as soon as they change: mv never lets it see half a file
    in_gateway sh -c "cat > /routes/$service.new && mv /routes/$service.new /routes/$service.yml" <<EOF
http:
  routers:
    $service-split:
      rule: PathPrefix(\`/\`)
      # Above the router of the current version, whose priority is the length of its rule, and below the X-Canary one
      priority: 20
      entryPoints: [$service]
      middlewares: [$service-retry@swarm]
      service: $service-split
  services:
    $service-split:
      weighted:
        services:
          - name: $service@swarm
            weight: $((100 - $1))
          - name: $service-canary@swarm
            weight: $1
EOF
}

# Ends the requests of the current step, if there are any
stop_tests() {
    [ -n "$tests" ] || return 0
    pkill -P "$tests" 2>/dev/null || true # the curl it waits for, which would go on alone
    kill "$tests" 2>/dev/null || true
    wait "$tests" 2>/dev/null || true
    tests=
}

# Sends all the requests to the current version and only then removes the canary. Does nothing without a canary.
withdraw() {
    stop_tests
    docker service inspect "$canary" >/dev/null 2>&1 || return 0
    in_gateway rm -f "/routes/$service.yml" || true # without the canary the gateway ignores the file
    sleep 5 # the gateway applies it and the requests in progress finish
    docker service rm "$canary" >/dev/null
    # A process that hangs takes 40 s to end. Until then the next canary would be mistaken for this one.
    tries=60
    while [ "$tries" -gt 0 ] && [ -n "$(docker ps -q --filter "label=com.docker.swarm.service.name=$canary")" ]; do
        tries=$((tries - 1))
        sleep 1
    done
    echo "canary: removed"
}

# measured <service>: its requests, 5xx answers and total milliseconds, counted by the gateway
measured() {
    in_gateway wget -q -O - http://127.0.0.1:8082/metrics | awk -v service="service=\"$1@swarm\"" '
        !index($0, service) { next }
        /^traefik_service_requests_total/ { requests += $NF; if (/code="5/) errors += $NF }
        /^traefik_service_request_duration_seconds_sum/ { seconds += $NF }
        END { printf "%d %d %d\n", requests, errors, seconds * 1000 }'
}

# since <service> <what measured showed before>: the same three numbers, only for what happened after that
since() {
    echo "$2 $(measured "$1")" | awk '{ print $4 - $1, $5 - $2, $6 - $3 }'
}

# The canary is healthy. Swarm does not replace it, so once it fails it stays failed.
canary_healthy() {
    tries=90
    while [ "$tries" -gt 0 ]; do
        case $(docker service ps --format '{{.CurrentState}}' "$canary") in
            Running*) return 0 ;;
            Failed* | Rejected* | Shutdown* | Complete*) break ;;
        esac
        tries=$((tries - 1))
        sleep 2
    done
    echo "canary: not healthy" >&2
    return 1
}

# few_errors <requests> <errors>
few_errors() {
    [ $(($2 * 100)) -le $(($1 * CANARY_MAX_ERRORS)) ] || { echo "canary: too many errors, $2 in $1 requests" >&2; return 1; }
}

# watched <what measured showed before>: waits for the tests of the step, and fails if they fail. Looks at the canary every second:
# if it breaks, the requests go back to the current version at once, because the tests would take minutes to end.
watched() {
    while kill -0 "$tests" 2>/dev/null; do
        # Not the state of the task: Swarm only changes it when an instance that hangs has ended
        if [ -z "$(docker ps -q --filter "label=com.docker.swarm.service.name=$canary" --filter health=healthy)" ]; then
            echo "canary: it is not healthy any more" >&2
            broken=yes
        else
            # shellcheck disable=SC2046 # three numbers
            set -- "$1" $(since "$service-canary" "$1")
            # With fewer, a single error would be too many
            [ "$2" -lt 100 ] || few_errors "$2" "$3" || broken=yes
        fi
        if [ -n "$broken" ]; then
            in_gateway rm -f "/routes/$service.yml" || true
            echo "canary: no more requests" >&2
            stop_tests
            return 1
        fi
        sleep 1
    done
    code=0
    wait "$tests" || code=$?
    tests=
    return "$code"
}

# Starts the new version next to the current one, tests it before it gets any request, and then gives it a growing share.
# In each step it must pass the smoke tests, stay healthy and answer without errors (see watched).
canary() {
    ./env.sh "$env" canary "$service" || return 1
    canary_healthy && right_commit "$canary" || return 1
    sleep 5 # until the gateway knows it, the header X-Canary has no effect
    CANARY=true ./smoke.sh "$env" "$service" || return 1
    [ "$(measured "$service-canary")" != "0 0 0" ] || { echo "canary: the gateway did not send it the tests" >&2; return 1; }
    for weight in $CANARY_STEPS; do
        echo "canary: $weight% of the requests"
        split "$weight" || return 1
        sleep 3
        old=$(measured "$service")
        new=$(measured "$service-canary")
        CANARY=true ./smoke.sh "$env" "$service" "$CANARY_REQUESTS" &
        tests=$!
        watched "$new" || return 1
        # shellcheck disable=SC2046 # three numbers each
        set -- $(since "$service" "$old") $(since "$service-canary" "$new")
        echo "canary at $weight%: $4 requests, $5 errors, $6 ms in total; current version: $1 requests, $2 errors, $3 ms"
        canary_healthy || return 1
        # The smoke tests alone are fewer than 10: with no more than that, the split is not working
        [ "$4" -ge 10 ] || { echo "canary: too few requests to decide" >&2; return 1; }
        few_errors "$4" "$5" || return 1
    done
}

failed() {
    docker service ps --no-trunc --format '{{.Name}} {{.Image}} {{.CurrentState}} {{.Error}}' "$gateway" "$job" "$name" "$canary" >&2 2>/dev/null || true
    docker service logs --raw --tail 50 "$1" >&2 || true
    echo "Deploy failed: $2" >&2
    exit 1
}

# A published image comes from the registry by its digest: nothing changes in the environment if it is not there.
# Swarm then uses this local copy, so it does not need the registry credentials (with more machines: --with-registry-auth).
case $image in
    *@sha256:*) docker pull -q "$image" ;;
esac

# Whatever happens, this script leaves no canary behind. One may be left by a run that was killed.
withdraw
trap withdraw EXIT
trap 'exit 1' HUP INT TERM

previous=$(current_image "$name")
export "$variable=$image"

last_update=$(gateway_update)
./env.sh "$env" up gateway "$service-init"
initialized || failed "$job" "$service in $env was not changed, it runs ${previous:-nothing}"
settled "$gateway" || failed "$gateway" "$service in $env was not changed, it runs ${previous:-nothing}"
case $(gateway_update) in
    "$last_update") ;; # the gateway did not change
    *rollback*) failed "$gateway" "the new gateway was not healthy, Swarm put the previous one back; $service in $env was not changed" ;;
esac

# The first version, or the same one again, has nothing to be compared with
if [ -n "$CANARY_STEPS" ] && [ -n "$previous" ] && [ "$previous" != "$image" ]; then
    canary || failed "$canary" "the canary was not accepted, $service in $env stays on $previous"
fi

# The canary keeps its share during the replacement
./env.sh "$env" up "$service"
settled "$name" || failed "$name" "$service in $env needs attention"
if [ "$(current_image "$name")" != "$image" ]; then
    failed "$name" "the new version was not healthy, Swarm put $service in $env back on $(current_image "$name")"
fi
withdraw
if right_commit "$name" && ./smoke.sh "$env" "$service"; then
    echo "$service in $env now runs $image"
    exit
fi
[ -n "$previous" ] || failed "$name" "there is no previous version to go back to"
docker service rollback --detach=true "$name" >/dev/null
settled "$name" || failed "$name" "and so did going back to $previous"
failed "$name" "$service in $env is back on $(current_image "$name")"
