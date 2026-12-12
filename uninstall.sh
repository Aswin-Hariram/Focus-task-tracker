#!/usr/bin/env bash
set -euo pipefail
project_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
case "$(uname -s)" in
    Darwin) exec "${project_dir}/bin/mac/uninstall" "$@" ;;
    Linux) exec "${project_dir}/bin/linux/uninstall" "$@" ;;
    *) printf 'Focus uninstall is supported on macOS and Linux.\n' >&2; exit 1 ;;
esac
