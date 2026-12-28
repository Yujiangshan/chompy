#!/bin/bash
# Build the app's own Tailscale node: tailnet/, a thin layer over tsnet, Tailscale's own library.
# Chompy and Flock carry the same source and library: change both.
#
# It writes the phone's library, app/src/main/jniLibs/arm64-v8a/libtailnet.so, and the licenses of all that is in it,
# app/src/main/assets/licenses/TAILNET-LICENSES.txt. Both are checked in, so building the app needs neither Go nor the
# NDK; run this again after changing tailnet/ or its version of Tailscale.
#
# Needs: Go (any recent one fetches the version tailnet/go.mod names) and the Android NDK.
#
#     scripts/build-tailnet.sh
#
# For a newer Tailscale, first: cd tailnet && go get tailscale.com@latest && go mod tidy
# tailnet/go.sum pins every module's contents: the build fails if one isn't what it was.
set -euo pipefail

ROOT=$(cd "$(dirname "$0")/.." && pwd)
SDK=$(sed -n 's/^sdk.dir=//p' "$ROOT/local.properties" 2>/dev/null || true)
NDK=${ANDROID_NDK_HOME:-$(ls -d "$SDK"/ndk/* | sort -V | tail -1)}
BIN=$(echo "$NDK"/toolchains/llvm/prebuilt/*/bin)
API=29
SO="$ROOT/app/src/main/jniLibs/arm64-v8a/libtailnet.so"
LICENSES="$ROOT/app/src/main/assets/licenses/TAILNET-LICENSES.txt"

export GOOS=android GOARCH=arm64 CGO_ENABLED=1 CC="$BIN/aarch64-linux-android$API-clang"
cd "$ROOT/tailnet"
mkdir -p "$(dirname "$SO")" "$(dirname "$LICENSES")"

VERSION=$(go list -mod=readonly -m -f '{{.Version}}' tailscale.com)
echo "libtailnet.so, Tailscale $VERSION"
go build -mod=readonly -trimpath -buildvcs=false -buildmode=c-shared \
  -ldflags "-s -w -buildid= -X tailscale.com/version.shortStamp=${VERSION#v} -X tailscale.com/version.longStamp=${VERSION#v}-tsnet -extldflags '-Wl,-z,max-page-size=16384 -Wl,-soname,libtailnet.so'" -o "$SO" .
rm -f "${SO%.so}.h"

# A rule between each: Settings shows them one at a time.
RULE=$(printf '=%.0s' {1..80})
{
  echo "Go"
  echo
  cat "$(go env GOROOT)/LICENSE"
  go list -mod=readonly -deps -f '{{with .Module}}{{if not .Main}}{{.Path}} {{.Version}} {{.Dir}}{{end}}{{end}}' . | sort -u |
    while read -r path version dir; do
      found=$(find "$dir" -maxdepth 1 -type f \( -iname 'licen[sc]e*' -o -iname 'copying*' -o -iname 'notice*' -o -iname 'patents*' \) | sort)
      [ -n "$found" ] || { echo "no license found for $path" >&2; exit 1; }
      printf '\n%s\n%s %s\n\n' "$RULE" "$path" "$version"
      echo "$found" | while read -r f; do cat "$f"; echo; done
    done
} > "$LICENSES"

ls -l "$SO" "$LICENSES"
