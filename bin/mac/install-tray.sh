#!/usr/bin/env bash
set -euo pipefail

java_path="$1"
tray_path="$2"
service_script="$3"
port="$4"
label=com.productivity.focus.tray
domain="gui/$(id -u)"
directory="$HOME/Library/LaunchAgents"
plist="$directory/$label.plist"
logs="$HOME/Library/Logs/Focus"

mkdir -p "$directory" "$logs"
temporary=$(mktemp "$directory/.$label.XXXXXX")
trap 'rm -f "$temporary"' EXIT

xml_string() {
    printf '    <string>'
    printf '%s' "$1" | sed -e 's/\&/\&amp;/g' -e 's/</\&lt;/g' -e 's/>/\&gt;/g'
    printf '</string>\n'
}

{
    printf '%s\n' '<?xml version="1.0" encoding="UTF-8"?>' '<plist version="1.0"><dict>'
    printf '%s\n' '<key>Label</key><string>com.productivity.focus.tray</string>' '<key>RunAtLoad</key><true/>' '<key>ProgramArguments</key><array>'
    xml_string "$java_path"
    if [[ -n "$tray_path" ]]; then
        xml_string "-Dapple.awt.UIElement=true"
        if [[ "$tray_path" == *.jar ]]; then
            xml_string "-jar"
        else
            project_dir="$(cd "$(dirname "$tray_path")/../.." && pwd)"
            xml_string "-Dfocus.tray.icon=$project_dir/productivity-framework/src/main/resources/static/favicon-32x32.png"
        fi
        xml_string "$tray_path"
    fi
    xml_string "http://localhost:$port"
    xml_string "/bin/bash"
    xml_string "$service_script"
    printf '%s\n' '</array>' '<key>StandardErrorPath</key>'
    xml_string "$logs/focus-tray.log"
    printf '%s\n' '</dict></plist>'
} > "$temporary"

/usr/bin/plutil -lint "$temporary" >/dev/null
/bin/launchctl bootout "$domain/$label" 2>/dev/null || true
mv "$temporary" "$plist"
/bin/launchctl bootstrap "$domain" "$plist"
