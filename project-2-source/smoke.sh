#!/bin/sh
# Smoke tests of one service in a running environment, through its gateway:
#   ./smoke.sh dev library|users
# Both services log in, so the users service must be running.
set -eu
cd "$(dirname "$0")"
env=$1
service=$2
. "./environments/$env.env"
password=$(sed -n 's/^BOOTSTRAP_PASSWORD=//p' "${SECRETS_FILE:-environments/$env.secrets}")
# Not localhost: it may mean IPv6, where Swarm accepts the connection and never answers
users="http://127.0.0.1:$USERS_PORT"
library="http://127.0.0.1:$LIBRARY_PORT"

fail() {
    echo "SMOKE FAILED ($env, $service): $1" >&2
    exit 1
}

# expect <status> <url> [curl arguments]
expect() {
    status=$1
    url=$2
    shift 2
    actual=$(curl -s -m 10 -o /dev/null -w '%{http_code}' "$@" "$url" || true)
    [ "$actual" = "$status" ] || fail "$url answered $actual instead of $status"
    echo "ok $status $url"
}

case $service in
    library) base=$library private="$library/api/books?title=a" ;;
    users) base=$users private="$users/api/users/me" ;;
    *) fail "unknown service" ;;
esac

# The gateway may need a moment to find the new instances
curl -fsS -m 10 --retry 15 --retry-delay 2 --retry-all-errors -o /dev/null "$base/actuator/health" || fail "not healthy"
expect 200 "$base/api-docs"
expect 401 "$private"

# The password goes through stdin and the token through a file descriptor, so neither shows in the process list
token=$(printf '{"username":"maria@gmail.com","password":"%s"}' "$password" |
    curl -s -m 10 -o /dev/null -D - -H 'Content-Type: application/json' -d @- "$users/api/public/login" |
    tr -d '\r' | sed -n 's/^[Aa]uthorization: //p')
[ -n "$token" ] || fail "login refused at $users"
echo "ok login"
expect 200 "$private" -H @- <<EOF
Authorization: Bearer $token
EOF

# The library must accept the tokens the users service issues (skipped when the library is not deployed yet)
if [ "$service" = users ] && curl -fs -m 10 -o /dev/null "$library/actuator/health"; then
    expect 200 "$library/api/books?title=a" -H @- <<EOF
Authorization: Bearer $token
EOF
fi
