#!/bin/sh
# Changes who sees the related books of the library (GET /api/books/<isbn>/related) in a running environment, without a deploy:
#   ./feature.sh prod                          shows the state
#   ./feature.sh prod off                      nobody, and it does not run: the kill switch
#   ./feature.sh prod dark                     nobody, but it runs with the real requests, to be measured
#   ./feature.sh prod beta [<username>...]     only these users; without any, those of the last time
#   ./feature.sh prod on                       everybody
#   ./feature.sh prod report [<since>]         its uses, errors and time by state, in all the instances (since: 10m, 2h...)
# After a change, checks that each of two sample readers sees it, or does not, as the new state says. Fails if not.
set -eu
cd "$(dirname "$0")"
env=$1
command=${2:-show}
[ $# -lt 2 ] || shift 2
. "./environments/$env.env"
users="http://127.0.0.1:$USERS_PORT"
library="http://127.0.0.1:$LIBRARY_PORT"
feature="$library/api/features/related-books"

fail() {
    echo "FEATURE FAILED ($env): $1" >&2
    exit 1
}

if [ "$command" = report ]; then
    # One line for each use: feature=related-books state=DARK outcome=ok books=5 us=1234
    # Not docker service logs: it hangs when there are many lines
    for id in $(docker ps -aq --filter "label=com.docker.swarm.service.name=${STACK}_library"); do
        docker logs --since "${1:-24h}" "$id" 2>&1
    done |
        sed -n 's/.*feature=related-books state=\([A-Z]*\) outcome=\([a-z]*\) books=\([0-9]*\) us=\([0-9]*\).*/\1 \2 \3 \4/p' |
        sort -k1,1 -k2,2 -k4,4n | awk '
            function show() { if (n) printf "%-6s %-8s %6d %6d %10.1f %10.1f\n", state, outcome, n, empty, us[int((n + 1) / 2)] / 1000, us[int((n * 95 + 99) / 100)] / 1000 }
            BEGIN { printf "%-6s %-8s %6s %6s %10s %10s\n", "state", "outcome", "uses", "empty", "p50 ms", "p95 ms" }
            $1 != state || $2 != outcome { show(); state = $1; outcome = $2; n = empty = 0 }
            { us[++n] = $4; if ($3 == 0) empty++ }
            END { show() }'
    exit
fi

password=$(sed -n 's/^BOOTSTRAP_PASSWORD=//p' "${SECRETS_FILE:-environments/$env.secrets}")

# The password goes through stdin and the tokens through a file descriptor, so neither shows in the process list
login() {
    token=$(printf '{"username":"%s","password":"%s"}' "$1" "$password" |
        curl -s -m 10 -o /dev/null -D - -H 'Content-Type: application/json' -d @- "$users/api/public/login" |
        tr -d '\r' | sed -n 's/^[Aa]uthorization: //p')
    [ -n "$token" ] || fail "login of $1 refused at $users"
}

# as_user <token> <curl arguments>
as_user() {
    bearer=$1
    shift
    curl -s -m 10 -H @- "$@" <<EOF
Authorization: Bearer $bearer
EOF
}

login maria@gmail.com
librarian=$token

show() {
    as_user "$librarian" -f "$feature" || fail "cannot read the state"
    echo
}

case $command in
    show) show; exit ;;
    off | dark | beta | on) state=$(echo "$command" | tr '[:lower:]' '[:upper:]') ;;
    *) echo "usage: $0 dev|staging|prod [off | dark | beta [<username>...] | on | report [<since>]]" >&2; exit 2 ;;
esac

list=
for user; do
    case $user in
        *[!A-Za-z0-9@._+-]*) fail "invalid username: $user" ;;
    esac
    list="$list,\"$user\""
done
[ -z "$list" ] || list=",\"betaUsers\":[${list#,}]"

show
as_user "$librarian" -f -o /dev/null -X PUT -H 'Content-Type: application/json' -d "{\"state\":\"$state\"$list}" "$feature" ||
    fail "the change was refused"
now=$(show)
echo "$now"

isbn=$(as_user "$librarian" "$library/api/books?title=a" | sed -n 's/.*"isbn":"\([0-9]*\)".*/\1/p')
[ -n "$isbn" ] || fail "there are no books to try it with"
for user in manuel@gmail.com joao@gmail.com; do
    expected=404
    case $state in
        ON) expected=200 ;;
        BETA) case $now in *"\"$user\""*) expected=200 ;; esac ;;
    esac
    login "$user"
    # Several times, to reach all the instances
    for _ in 1 2 3 4 5 6; do
        # Reading a book is what runs it in the dark
        as_user "$token" -f -o /dev/null "$library/api/books/$isbn" || fail "$user cannot read the book $isbn"
        actual=$(as_user "$token" -o /dev/null -w '%{http_code}' "$library/api/books/$isbn/related" || true)
        [ "$actual" = "$expected" ] || fail "$user got $actual instead of $expected"
    done
    echo "ok $user gets $expected"
done
