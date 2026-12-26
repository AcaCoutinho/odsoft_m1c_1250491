#!/bin/sh
# Deploys one service to an environment and checks it; the other service is not restarted:
#   ./deploy.sh dev library|users <image> <commit the image was built from>
# If a check fails, the image that was running before is started again and the script fails.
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

instances() {
    ./env.sh "$env" ps -q "$service"
}

start() {
    env "$variable=$1" ./env.sh "$env" up -d --no-build "$service" gateway
}

# Every instance must be healthy within 2 minutes
healthy() {
    tries=60
    while [ "$tries" -gt 0 ]; do
        states=$(instances | xargs docker inspect --format '{{.State.Health.Status}}' | sort -u)
        [ "$states" = healthy ] && return 0
        tries=$((tries - 1))
        sleep 2
    done
    echo "$service is not healthy: $states" >&2
    return 1
}

# Every instance must run the requested commit
right_commit() {
    for id in $(instances); do
        docker exec "$id" wget -q -O - http://127.0.0.1:8080/api/public/environment | grep -qF "\"commit\":\"$commit\"" || {
            echo "instance $id does not run commit $commit" >&2
            return 1
        }
    done
}

previous=$(instances | head -1)
[ -z "$previous" ] || previous=$(docker inspect --format '{{.Config.Image}}' "$previous")

if start "$image" && healthy && right_commit && ./smoke.sh "$env" "$service"; then
    echo "$service in $env now runs $image"
    exit
fi

./env.sh "$env" logs --tail 50 "$service-init" "$service" >&2 || true
if [ -z "$previous" ]; then
    echo "Deploy failed and there is no previous version to go back to" >&2
elif start "$previous" && healthy; then
    echo "Deploy failed: $service in $env is back on $previous" >&2
else
    echo "Deploy failed and so did going back to $previous" >&2
fi
exit 1
