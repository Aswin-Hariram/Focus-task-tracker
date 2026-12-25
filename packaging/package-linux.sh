#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$root"
mvn -B -Plinux-x64 -DskipTests "$@" package

stage="$(mktemp -d)"
trap 'rm -rf "$stage"' EXIT
mkdir -p "$stage/Focus/bin" "$stage/Focus/lib" download-site/public/downloads
cp productivity-app/target/productivity-app-1.0.0-SNAPSHOT.jar "$stage/Focus/lib/focus.jar"
install -m 755 packaging/focus-linux-launcher.sh "$stage/Focus/bin/focus"
(
    cd "$stage"
    zip -q -r Focus-1.0.0-linux-x64.zip Focus
)
mv "$stage/Focus-1.0.0-linux-x64.zip" download-site/public/downloads/
