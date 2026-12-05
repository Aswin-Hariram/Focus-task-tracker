#!/usr/bin/env bash
# Manage the Focus systemd service for the current Linux user.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
project=$(pwd -P)
scripts="$project/bin/linux"
jar="$project/bin/linux/focus-service.jar"
unit="$HOME/.config/systemd/user/focus.service"

build() {
    mvn package -DskipTests
    local staged
    staged=$(mktemp "$jar.XXXXXX")
    trap 'rm -f "$staged"' RETURN
    cp "$project/productivity-app/target/productivity-app-1.0.0-SNAPSHOT.jar" "$staged"
    mv -f "$staged" "$jar"
    trap - RETURN
}

case "${1:-status}" in
    install)
        build
        FOCUS_SERVICE_JAR="$jar" "$scripts/install-service.sh" --user
        ;;
    start)
        if [[ -f "$unit" ]]; then
            systemctl --user start focus
        else
            exec "$project/focus.sh" install
        fi
        ;;
    status|stop) exec systemctl --user "${1:-status}" focus ;;
    refresh|restart) exec systemctl --user restart focus ;;
    logs) exec journalctl --user -u focus -f ;;
    update)
        git pull --ff-only
        build
        FOCUS_SERVICE_JAR="$jar" "$scripts/install-service.sh" --user
        systemctl --user restart focus
        ;;
    modules) shift; exec "$scripts/modules.sh" "$@" ;;
    uninstall) exec "$scripts/uninstall-service.sh" --user ;;
    help|-h|--help) echo 'Usage: ./focus.sh {install|start|stop|refresh|restart|status|logs|update|modules|uninstall}' ;;
    *) echo 'Unknown command. Run ./focus.sh help.' >&2; exit 2 ;;
esac
