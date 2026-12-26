#!/bin/sh
# Publishes the image of one service, built from the current commit, and prints its reference, digest included:
#   ./publish.sh library|users
# The tag is the commit and is never overwritten: if the registry already has it, that image is the one used.
# Needs the jar (mvn verify) and a docker login. REGISTRY=<host/path> uses another registry.
set -eu
cd "$(dirname "$0")"
service=$1
registry=${REGISTRY:-ghcr.io/acacoutinho}
case $service in
    library) dir=psoft-project-2024-g1 ;;
    users) dir=lms-authnusers ;;
    *) echo "unknown service: $service" >&2; exit 2 ;;
esac
commit=$(git rev-parse HEAD)
repository="$registry/lms-$service"
image="$repository:$(echo "$commit" | cut -c1-12)"

# Only the reference goes to stdout. If the registry is down, the pull fails and so does the push below.
if docker pull -q "$image" >&2; then
    echo "$image was already published: not built again" >&2
else
    # The source label links the package to the repository on GitHub
    docker build --build-arg "GIT_COMMIT=$commit" \
        --label "org.opencontainers.image.revision=$commit" \
        --label org.opencontainers.image.source=https://github.com/AcaCoutinho/odsoft_m1c_1250491 \
        -t "$image" "$dir" >&2
    docker push "$image" >&2
fi

digest=$(docker image inspect --format '{{range .RepoDigests}}{{println .}}{{end}}' "$image" | grep -F "$repository@" | head -1)
[ -n "$digest" ] || { echo "$image has no digest" >&2; exit 1; }
echo "$image@${digest#*@}"
