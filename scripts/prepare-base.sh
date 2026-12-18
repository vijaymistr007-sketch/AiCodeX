#!/usr/bin/env bash
set -euo pipefail
platform=$1
source_image=$2
output=$3
mkdir -p "$(dirname "$output")"
work=$(mktemp -d)
trap 'rm -f "$work/base.tar.gz" "$work/rootfs.gz"; rmdir "$work"' EXIT
cp "$source_image" "$work/base.tar.gz"
docker buildx build --platform "linux/$platform" --output type=tar,dest=- -f - "$work" <<'DOCKER' | gzip -n > "$work/rootfs.gz"
FROM scratch
ADD base.tar.gz /
ENV PATH=/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin
RUN apk add --no-cache bash coreutils findutils grep sed diffutils patch tar gzip unzip git openssh-client curl ca-certificates ripgrep jq python3 nodejs npm bubblewrap && \
    bash -ec 'for cmd in bash find grep sed diff patch tar gzip unzip git ssh curl rg jq python3 node npm bwrap; do command -v "$cmd"; done' && \
    git --version && rg --version && bwrap --version && python3 -c 'import ssl,json' && node --version && npm --version
DOCKER
tar -tzf "$work/rootfs.gz" >/dev/null
mv "$work/rootfs.gz" "$output"
