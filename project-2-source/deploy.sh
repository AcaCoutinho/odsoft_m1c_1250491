#!/bin/sh
# Deploys one service to an environment and checks it; the other service is not touched:
#   ./deploy.sh dev library|users <image> <commit the image was built from>
# The image is the reference printed by publish.sh, or a local one.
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

current_image() {
    docker service inspect --format '{{.Spec.TaskTemplate.ContainerSpec.Image}}' "$name" 2>/dev/null || true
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

# Waits until Swarm finishes: every instance is healthy and runs the version of the service, which is the previous
# one if Swarm went back
settled() {
    sleep 3 # Swarm needs a moment to start the update
    tries=300
    while [ "$tries" -gt 0 ]; do
        state=$(docker service inspect --format '{{with .UpdateStatus}}{{.State}}{{end}}' "$name")
        case $state in
            *paused) break ;;
            updating | rollback_started) ;;
            *)
                wanted=$(docker service inspect --format '{{.Spec.Mode.Replicated.Replicas}}' "$name")
                tasks=$(docker service ps --no-trunc --filter desired-state=running --format '{{.Image}} {{.CurrentState}}' "$name")
                running=$(echo "$tasks" | grep -cF "$(current_image) Running" || true)
                [ "$running" = "$wanted" ] && [ "$(echo "$tasks" | wc -l)" -eq "$wanted" ] && return 0
                ;;
        esac
        tries=$((tries - 1))
        sleep 2
    done
    echo "$service did not become healthy (update: ${state:-none})" >&2
    return 1
}

# Every instance must run the requested commit
right_commit() {
    for id in $(docker ps -q --filter "label=com.docker.swarm.service.name=$name"); do
        docker exec "$id" wget -q -O - http://127.0.0.1:8080/api/public/environment | grep -qF "\"commit\":\"$commit\"" || {
            echo "instance $id does not run commit $commit" >&2
            return 1
        }
    done
}

failed() {
    docker service ps --no-trunc --format '{{.Name}} {{.Image}} {{.CurrentState}} {{.Error}}' "$job" "$name" >&2 2>/dev/null || true
    docker service logs --raw --tail 50 "$1" >&2 || true
    echo "Deploy failed: $2" >&2
    exit 1
}

# A published image comes from the registry by its digest: nothing changes in the environment if it is not there.
# Swarm then uses this local copy, so it does not need the registry credentials (with more machines: --with-registry-auth).
case $image in
    *@sha256:*) docker pull -q "$image" ;;
esac

previous=$(current_image)
export "$variable=$image"

./env.sh "$env" up gateway "$service-init"
initialized || failed "$job" "$service in $env was not changed, it runs ${previous:-nothing}"

./env.sh "$env" up "$service"
settled || failed "$name" "$service in $env needs attention"
if [ "$(current_image)" != "$image" ]; then
    failed "$name" "the new version was not healthy, Swarm put $service in $env back on $(current_image)"
fi
if right_commit && ./smoke.sh "$env" "$service"; then
    echo "$service in $env now runs $image"
    exit
fi
[ -n "$previous" ] || failed "$name" "there is no previous version to go back to"
docker service rollback --detach=true "$name" >/dev/null
settled || failed "$name" "and so did going back to $previous"
failed "$name" "$service in $env is back on $(current_image)"
