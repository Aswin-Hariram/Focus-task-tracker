# Release only Focus's default TCP port during an install or update.
focus_port_listeners() {
    if command -v lsof >/dev/null 2>&1; then
        local listeners result=0
        listeners=$(lsof -nP -t -iTCP:8484 -sTCP:LISTEN) || result=$?
        [[ "$result" -le 1 ]] || return "$result"
        printf '%s' "$listeners"
    elif command -v ss >/dev/null 2>&1; then
        local listeners
        listeners=$(ss -H -ltnp 'sport = :8484') || return
        printf '%s\n' "$listeners" | awk '
            NF {
                if ($0 !~ /pid=[0-9]+/) { unknown = 1; next }
                while (match($0, /pid=[0-9]+/)) {
                    print substr($0, RSTART + 4, RLENGTH - 4)
                    $0 = substr($0, RSTART + RLENGTH)
                }
            }
            END { if (unknown) exit 1 }
        '
    else
        echo "Cannot check port 8484. Install lsof or ss." >&2
        return 1
    fi
}

free_focus_port() {
    [[ "${1:-8484}" == 8484 ]] || return 0
    local listeners pid attempt signal
    for signal in TERM KILL; do
        if ! listeners=$(focus_port_listeners); then
            echo "Could not identify the listener on port 8484." >&2
            return 1
        fi
        [[ -n "$listeners" ]] || return 0
        for pid in $listeners; do
            [[ "$pid" =~ ^[0-9]+$ && "$pid" -gt 1 && "$pid" != "$$" && "$pid" != "$PPID" ]] || continue
            echo "Stopping process $pid listening on TCP port 8484 ($signal)."
            kill -s "$signal" "$pid" 2>/dev/null || true
        done
        for ((attempt=0; attempt<15; attempt++)); do
            sleep .2
            listeners=$(focus_port_listeners) || return 1
            [[ -n "$listeners" ]] || return 0
        done
    done
    echo "Port 8484 is still occupied. Check the listener and your permissions." >&2
    return 1
}
