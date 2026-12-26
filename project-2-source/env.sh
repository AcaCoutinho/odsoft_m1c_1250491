#!/bin/sh
# Manages one environment, which is a Docker Swarm stack:
#   ./env.sh dev secrets              creates its passwords and keys
#   ./env.sh dev up gateway users     applies stack/gateway.yml and stack/users.yml (../deploy.sh does this and checks the result)
#   ./env.sh prod canary users        starts one instance of USERS_IMAGE next to the current version (only for ../deploy.sh)
#   ./env.sh dev down                 stops it and keeps the data
# SECRETS_FILE=<absolute path> uses another secrets file, such as a Jenkins credential.
set -eu
cd "$(dirname "$0")"

usage() {
    echo "usage: $0 dev|staging|prod secrets | up <file of stack/, without .yml>... | canary library|users | down" >&2
    exit 2
}

env=${1:-}
command=${2:-}
[ -n "$command" ] && [ -f "environments/$env.env" ] || usage
shift 2
secrets=${SECRETS_FILE:-environments/$env.secrets}
set -a
. "./environments/$env.env"
set +a

create_secrets() {
    # The databases keep the password they were created with, so never replace the file
    if [ -e "$secrets" ]; then
        echo "$secrets already exists" >&2
        exit 1
    fi
    umask 077
    key=$(openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 2>/dev/null)
    cat > "$secrets" <<EOF
USERS_DB_PASSWORD=$(openssl rand -hex 24)
LIBRARY_DB_PASSWORD=$(openssl rand -hex 24)
BOOTSTRAP_PASSWORD=Aa1!$(openssl rand -hex 12)
JWT_PRIVATE_KEY="$key"
JWT_PUBLIC_KEY="$(echo "$key" | openssl pkey -pubout)"
EOF
    echo "created $secrets"
}

# secret <name> <value>: Swarm secrets cannot change, so a new value gets a new name
secret() {
    name="${STACK}_$1_$SECRETS_VERSION"
    docker secret inspect "$name" >/dev/null 2>&1 || printf '%s' "$2" | docker secret create "$name" - >/dev/null
}

# canary_stack <service>: stack/<service>.yml as a second service, <service>-canary, so both versions always have the same
# configuration. It has one instance that is not replaced if it fails, and only gets the requests with the header X-Canary.
canary_stack() {
    sed -E -e "s/^  $1:\$/  $1-canary:/" \
        -e "s/(routers|services|middlewares)\.$1([.-])/\1.$1-canary\2/" \
        -e "s/(middlewares: )$1-retry/\1$1-canary-retry/" \
        -e 's/(\.rule: ).*/\1Header(`X-Canary`, `true`)/' \
        -e 's/^( *)replicas: .*/\1replicas: 1\
\1restart_policy: { condition: none }/' "stack/$1.yml"
}

case $command in
    secrets)
        create_secrets
        ;;
    up | canary)
        [ $# -gt 0 ] || usage
        if [ ! -f "$secrets" ]; then
            echo "$secrets not found: create it with $0 $env secrets" >&2
            exit 1
        fi
        . "$(cd "$(dirname "$secrets")" && pwd)/$(basename "$secrets")"
        SECRETS_VERSION=$(printf '%s\n' "$USERS_DB_PASSWORD" "$LIBRARY_DB_PASSWORD" "$BOOTSTRAP_PASSWORD" \
            "$JWT_PRIVATE_KEY" "$JWT_PUBLIC_KEY" | openssl dgst -sha256 -r | cut -c1-12)
        export SECRETS_VERSION
        secret users_db_password "$USERS_DB_PASSWORD"
        secret library_db_password "$LIBRARY_DB_PASSWORD"
        secret bootstrap_password "$BOOTSTRAP_PASSWORD"
        secret jwt_private_key "$JWT_PRIVATE_KEY"
        secret jwt_public_key "$JWT_PUBLIC_KEY"
        if [ "$command" = canary ]; then
            canary_stack "$1" | docker stack deploy --detach=true --resolve-image never -c - "$STACK"
            exit
        fi
        for file; do
            set -- "$@" -c "stack/$file.yml"
            shift
        done
        # The pipelines already give the digest, and an image built by hand is in no registry to ask for it
        docker stack deploy --detach=true --resolve-image never "$@" "$STACK"
        ;;
    down)
        docker stack rm "$STACK"
        # The next deploy fails while the old containers and network are still there
        tries=60
        while [ -n "$(docker ps -q --filter "label=com.docker.stack.namespace=$STACK")$(docker network ls -q --filter "label=com.docker.stack.namespace=$STACK")" ]; do
            tries=$((tries - 1))
            [ "$tries" -gt 0 ] || { echo "$STACK is still stopping" >&2; exit 1; }
            sleep 1
        done
        ;;
    *)
        usage
        ;;
esac
