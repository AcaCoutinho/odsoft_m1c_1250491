#!/bin/sh
# Can the version of this checkout be deployed next to the version of the other service that is running there?
#   ./contracts.sh dev|staging|prod library|users
# Verifies the contracts of the library's commit against the code of the users service's commit: one of them is
# HEAD, the other is the deployed one. Fails if they are incompatible, or if it cannot tell.
set -eu
cd "$(dirname "$0")"
env=$1
service=$2
. "./environments/$env.env"

# The commit is in the image of the service, so this also works while the other service is unhealthy
deployed() {
    services=$(docker service ls --format '{{.Name}}')
    echo "$services" | grep -qx "${STACK}_$1" || return 0
    image=$(docker service inspect --format '{{.Spec.TaskTemplate.ContainerSpec.Image}}' "${STACK}_$1")
    variables=$(docker image inspect --format '{{range .Config.Env}}{{println .}}{{end}}' "$image")
    echo "$variables" | sed -n 's/^APP_COMMIT=//p' | grep . # fails if the image has no commit
}

head=$(git rev-parse HEAD)
case $service in
    library) other=users ;;
    users) other=library ;;
    *) echo "unknown service: $service" >&2; exit 2 ;;
esac
commit=$(deployed "$other")
if [ -z "$commit" ]; then
    echo "contracts: $other is not deployed in $env yet, nothing to check"
    exit
fi
# The branch being built may not contain the deployed commit
git cat-file -e "$commit^{commit}" 2>/dev/null || git fetch -q origin "$commit"
case $service in
    library) library=$head users=$commit ;;
    users) library=$commit users=$head ;;
esac

root=$(git rev-parse --show-toplevel)
has() {
    git -C "$root" cat-file -e "$1:project-2-source/$2" 2>/dev/null
}
if ! has "$users" lms-authnusers/src/test/java/pt/psoft/g1/psoftg1/contract; then
    echo "contracts: users $users in $env is older than the contract tests: deploy the users service first" >&2
    exit 1
fi
if ! has "$library" contracts; then
    echo "contracts: library $library in $env is older than the contracts: using those of $head"
    library=$head
fi

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
git -C "$root" archive -o "$work/users.tar" "$users" project-2-source/lms-authnusers
git -C "$root" archive -o "$work/contracts.tar" "$library" project-2-source/contracts
tar -xf "$work/users.tar" -C "$work"
tar -xf "$work/contracts.tar" -C "$work"

echo "contracts: library $library with users $users, for $env"
if mvn -B -ntp -f "$work/project-2-source/lms-authnusers" test -Dtest='*ContractIntegrationTest' > "$work/log" 2>&1; then
    grep 'Tests run' "$work/log" | tail -1
    echo "contracts: compatible"
else
    grep -vE '^\s+at |DEBUG' "$work/log" | tail -150 >&2
    echo "contracts: INCOMPATIBLE or not verifiable (log above), $service $head cannot be deployed to $env" >&2
    exit 1
fi
