#!/usr/bin/env bash
set -euo pipefail
dir=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
state="$dir/focus-modules.env"
names=(board starred overdue history analytics)
action=${1:-list}
selected=${2:-}
case "$action" in
    list) ;;
    hide|show)
        case "$selected" in
            board|starred|overdue|history|analytics|all) ;;
            *) echo 'Choose board, starred, overdue, history, analytics, or all.' >&2; exit 2 ;;
        esac
        exec 9>"$state.lock"
        flock -x 9
        tmp=$(mktemp "$state.XXXXXX")
        trap 'rm -f "$tmp"' EXIT
        ;;
    *) echo 'Usage: modules.sh list | hide <module|all> | show <module|all>' >&2; exit 2 ;;
esac
for name in "${names[@]}"; do
    key="FOCUS_MODULES_$(printf %s "$name" | tr '[:lower:]' '[:upper:]')"
    value=true
    if [[ -f "$state" ]] && grep -Fxq "$key=false" "$state"; then value=false; fi
    if [[ "$action" == list ]]; then
        printf '%s=%s\n' "$name" "$value"
    else
        if [[ "$selected" == all || "$selected" == "$name" ]]; then
            if [[ "$action" == hide ]]; then value=false; else value=true; fi
        fi
        printf '%s=%s\n' "$key" "$value" >> "$tmp"
    fi
done
if [[ "$action" != list ]]; then
    mv "$tmp" "$state"
    echo 'Run ./focus.sh refresh to apply the settings.'
fi
