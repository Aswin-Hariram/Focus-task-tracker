#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
if [[ "${1:-run}" == run && $# -gt 0 ]]; then
    shift
fi
cd "$root"
exec java -Dfocus.portable=true -jar "$root/lib/focus.jar" "$@"
