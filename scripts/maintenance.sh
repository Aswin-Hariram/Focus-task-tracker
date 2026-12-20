# Shared by the Unix updaters. The caller owns service shutdown and recovery.
source "$(dirname "${BASH_SOURCE[0]}")/free-focus-port.sh"
maintenance_pid=
maintenance_stage_file=
start_maintenance() {
    local project="$1" port="$2"
    free_focus_port "$port" || return
    maintenance_stage_file=$(mktemp) || return
    python3 "$project/scripts/maintenance.py" "$port" "$project/productivity-app/src/main/resources/static" "$maintenance_stage_file" &
    maintenance_pid=$!
    for ((attempt=0; attempt<50; attempt++)); do
        kill -0 "$maintenance_pid" 2>/dev/null || return 1
        if curl -sI --max-time 1 "http://127.0.0.1:$port/maintenance" | grep -qi '^X-Focus-Maintenance: 1'; then
            return 0
        fi
        sleep .1
    done
    return 1
}

maintenance_stage() {
    if [[ -n "$maintenance_stage_file" ]]; then
        printf '%s\n' "$1" > "$maintenance_stage_file" || true
    fi
}

stop_maintenance() {
    if [[ -n "$maintenance_pid" ]]; then
        kill "$maintenance_pid" 2>/dev/null || true
        wait "$maintenance_pid" 2>/dev/null || true
        maintenance_pid=
    fi
    if [[ -n "$maintenance_stage_file" ]]; then
        rm -f "$maintenance_stage_file"
        maintenance_stage_file=
    fi
}
