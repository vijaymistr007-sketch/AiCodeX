#!/usr/bin/env bash
set -euo pipefail
# 只把 Alpine minirootfs 重打包为空壳容器。基础工具由首次进入终端的 provision.sh 初始化菜单安装；
# Codex CLI 不走这里，仍由 scripts/prepare-codex.py 单独随 APK 按 ABI 内置。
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
DOCKER
tar -tzf "$work/rootfs.gz" >/dev/null
mv "$work/rootfs.gz" "$output"
