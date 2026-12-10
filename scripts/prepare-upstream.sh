#!/bin/sh
# Fetches Mister Download Manager at the pinned revision into third_party/mdm and applies any
# patches in patches/. Run it before any cargo or gradle command.
set -eu
REV=92010fae31c0bfb23159387deb708c90a7f05b11
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DIR="$ROOT/third_party/mdm"

if [ ! -d "$DIR/.git" ]; then
  mkdir -p "$DIR"
  git init -q "$DIR"
  git -C "$DIR" remote add origin https://github.com/anefzaoui/misterdownloadmanager
fi
git -C "$DIR" fetch -q --depth 1 origin "$REV"
git -C "$DIR" checkout -q -f "$REV"
# Upstream builds for Android itself now; if a change is ever needed again, put a .patch in patches/.
for p in "$ROOT"/patches/*.patch; do
  [ -e "$p" ] || continue
  git -C "$DIR" apply "$p"
done
echo "upstream $REV ready in third_party/mdm"
