#!/usr/bin/env bash
set -euo pipefail

script_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
plist="$HOME/Library/LaunchAgents/com.productivity.focus.plist"
domain="gui/$(id -u)"
service="$domain/com.productivity.focus"

ensure_tray() {
    local tray_plist="$HOME/Library/LaunchAgents/com.productivity.focus.tray.plist"
    local tray_service="$domain/com.productivity.focus.tray"
    if [[ -f "$tray_plist" ]]; then
        /bin/launchctl kickstart "$tray_service" || /bin/launchctl bootstrap "$domain" "$tray_plist"
    fi
}

if [[ "$1" == run ]]; then
    shift
    ensure_tray || echo "Could not start the Focus menu bar item." >&2
    exec "$@"
fi

if [[ "$1" == update ]]; then
    export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
    exec /bin/bash "$script_dir/update" --from-source
fi

if [[ "$1" == uninstall ]]; then
    tray_service="$domain/com.productivity.focus.tray"
    app="/Applications/Focus.app"
    if [[ -d "$app" ]]; then
        identifier=$(/usr/libexec/PlistBuddy -c 'Print :CFBundleIdentifier' "$app/Contents/Info.plist")
        if [[ "$identifier" != com.productivity.focus ]]; then
            echo "The application in /Applications/Focus.app is not the Focus bundle." >&2
            exit 1
        fi
    fi

    if /bin/launchctl print "$service" >/dev/null 2>&1; then
        /bin/launchctl bootout "$service"
    elif [[ ! -f "$plist" && -f "$script_dir/focus" ]]; then
        /bin/bash "$script_dir/focus" stop
    fi

    if [[ -d "$app" && -x /usr/bin/trash ]]; then
        /usr/bin/trash "$app"
    elif [[ -d "$app" ]]; then
        mkdir -p "$HOME/.Trash"
        destination=$(mktemp -d "$HOME/.Trash/Focus.XXXXXX")
        if ! mv "$app" "$destination/Focus.app"; then
            rmdir "$destination" || true
            exit 1
        fi
    fi

    rm -f "$plist" "$HOME/Library/LaunchAgents/com.productivity.focus.tray.plist"
    # Stop the tray last because launchd can terminate this command with its parent.
    if /bin/launchctl print "$tray_service" >/dev/null 2>&1; then
        /bin/launchctl bootout "$tray_service"
    fi
    exit 0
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
        ensure_tray || echo "Could not start the Focus menu bar item." >&2
        ;;
esac
