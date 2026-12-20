#!/usr/bin/env bash
set -euo pipefail

script_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
plist="$HOME/Library/LaunchAgents/com.productivity.focus.plist"
domain="gui/$(id -u)"
service="$domain/com.productivity.focus"

if [[ "$1" == update ]]; then
    export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
    exec /bin/bash "$script_dir/update" --from-source
fi

if [[ ! -f "$plist" ]]; then
    exec "$script_dir/focus" "${1#service-}"
fi

case "$1" in
    stop)
        if /bin/launchctl print "$service" >/dev/null 2>&1; then
            /bin/launchctl bootout "$service"
        fi
        ;;
    service-start|restart)
        if /bin/launchctl print "$service" >/dev/null 2>&1; then
            if [[ "$1" == restart ]]; then
                /bin/launchctl kickstart -k "$service"
            else
                /bin/launchctl kickstart "$service"
            fi
        else
            /bin/launchctl bootstrap "$domain" "$plist"
        fi
        ;;
esac
