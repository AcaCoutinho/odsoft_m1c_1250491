#!/bin/sh
# Runs docker compose on one environment, or creates its secrets:
#   ./env.sh dev secrets
#   ./env.sh dev up -d
# SECRETS_FILE=<absolute path> uses another secrets file, such as a Jenkins credential.
set -eu
cd "$(dirname "$0")"

env=${1:-}
if [ $# -lt 2 ] || [ ! -f "environments/$env.env" ]; then
    echo "usage: $0 dev|staging|prod secrets|<docker compose arguments>" >&2
    exit 2
fi
shift
secrets=${SECRETS_FILE:-environments/$env.secrets}

if [ "$1" = secrets ]; then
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
    exit
fi

if [ ! -f "$secrets" ]; then
    echo "$secrets not found: create it with $0 $env secrets" >&2
    exit 1
fi
exec docker compose --env-file "environments/$env.env" --env-file "$secrets" "$@"
