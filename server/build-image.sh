#!/usr/bin/env bash
# Builds and pushes the multi-arch server image without a Docker engine (CI runners on tiny-ci
# have none). Same image as server/Dockerfile: distroless static nonroot, /mimmi-server, and an
# empty /data owned by nonroot. Needs Go, crane (go-containerregistry) logged in to the registry,
# and the web app already built into server/webdist (`pnpm build` in web/).
#
#   server/build-image.sh ghcr.io/ashiknesin/mimmi-server sha-abc1234 latest
set -euo pipefail

image=${1:?usage: build-image.sh IMAGE TAG [MORE_TAGS...]}
shift
tags=("$@")
[ ${#tags[@]} -gt 0 ] || { echo "at least one tag is required" >&2; exit 2; }

base=${BASE_IMAGE:-gcr.io/distroless/static-debian12:nonroot}
platforms=${PLATFORMS:-linux/amd64 linux/arm64}
source_url=${SOURCE_URL:-https://github.com/ashiknesin/mimmi}
server=$(cd "$(dirname "$0")" && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

[ -f "$server/webdist/index.html" ] || { echo "server/webdist is empty: run pnpm build in web/ first" >&2; exit 1; }

# /data as its own layer, owned by nonroot (65532), so a fresh named volume is writable.
mkdir -p "$work/data-root/data"
tar -C "$work/data-root" --numeric-owner --owner=65532 --group=65532 --mode=0755 -cf "$work/data.tar" data

manifests=()
for platform in $platforms; do
  arch=${platform#linux/}
  mkdir -p "$work/$arch"
  (cd "$server" && CGO_ENABLED=0 GOOS=linux GOARCH=$arch \
    go build -trimpath -ldflags="-s -w" -o "$work/$arch/mimmi-server" .)
  tar -C "$work/$arch" --numeric-owner --owner=0 --group=0 --mode=0755 -cf "$work/bin-$arch.tar" mimmi-server

  base_ref="${base%%:*}@$(crane digest --platform "$platform" "$base")"
  # Pushed by digest only; the index below is what gets the tags.
  ref=$(crane mutate "$base_ref" \
    --append "$work/bin-$arch.tar" --append "$work/data.tar" \
    --entrypoint /mimmi-server \
    -e MIMMI_DATA_DIR=/data -e MIMMI_ADDR=127.0.0.1:8484 \
    -l org.opencontainers.image.source="$source_url" \
    --repo "$image")
  echo "$platform: $ref"
  manifests+=(-m "$ref")
done

crane index append "${manifests[@]}" -t "$image:${tags[0]}"
for tag in "${tags[@]:1}"; do crane tag "$image:${tags[0]}" "$tag"; done
echo "pushed $image: ${tags[*]}"
