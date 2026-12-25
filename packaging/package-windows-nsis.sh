#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
runtime="$(cd "${1:?Pass the path to an extracted Windows x64 Java 17 runtime}" && pwd)"
shift
[[ -f "$runtime/bin/javaw.exe" ]] || { echo 'The runtime must contain bin/javaw.exe.' >&2; exit 1; }
cd "$root"
mvn -B -Pwindows-x64 -DskipTests "$@" clean package
downloads="$root/download-site/public/downloads"
mkdir -p "$downloads"
stage="$(mktemp -d)"
trap 'rm -rf "$stage"' EXIT
installer=Focus-1.0.0-windows-x64.exe
makensis -V2 \
    "-DOUTPUT_EXE=$stage/$installer" \
    "-DFOCUS_JAR=$root/productivity-app/target/productivity-app-1.0.0-SNAPSHOT.jar" \
    "-DFOCUS_LICENSE=$root/LICENSE" \
    "-DFOCUS_ICON=$root/packaging/icon.ico" \
    "-DJAVA_RUNTIME=$runtime" \
    packaging/focus-windows.nsi
mv "$stage/$installer" "$downloads/"
