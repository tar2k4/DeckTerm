#!/usr/bin/env bash
# Fetches the files that are not committed to git:
#   - xterm.js + fit addon (from npm)     -> app/src/main/assets/
#   - a static aarch64 proot (as libproot.so) -> app/src/main/jniLibs/arm64-v8a/
#
# proot source (first match wins):
#   PROOT_URL=https://...   download this file
#   PROOT_BIN=/path/proot   copy this file
set -euo pipefail
cd "$(dirname "$0")/.."

ASSETS=app/src/main/assets
JNI=app/src/main/jniLibs/arm64-v8a
mkdir -p "$ASSETS" "$JNI"

npm_pkg() {  # npm_pkg <package> -> prints the extracted package dir
  local d
  d=$(mktemp -d)
  (cd "$d" && npm pack "$1" --silent >/dev/null && tar xzf ./*.tgz)
  echo "$d/package"
}

X=$(npm_pkg @xterm/xterm)
F=$(npm_pkg @xterm/addon-fit)
cp "$X/lib/xterm.js" "$X/css/xterm.css" "$F/lib/addon-fit.js" "$ASSETS/"
echo "xterm assets ok"

if [[ -n "${PROOT_URL:-}" ]]; then
  curl -fsSL "$PROOT_URL" -o "$JNI/libproot.so"
elif [[ -n "${PROOT_BIN:-}" ]]; then
  cp "$PROOT_BIN" "$JNI/libproot.so"
else
  echo "WARNING: no PROOT_URL / PROOT_BIN given - the APK will build but cannot start a shell" >&2
  exit 0
fi
chmod 755 "$JNI/libproot.so"
echo "proot ok ($(wc -c <"$JNI/libproot.so") bytes)"
