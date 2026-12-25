#!/usr/bin/env bash
# Focus Productivity Tracker - macOS DMG Packager
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
BIN_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
PROJECT_DIR="$(cd "${BIN_DIR}/.." && pwd)"

if [[ "$(uname -s)" != "Darwin" ]]; then
    echo "Error: The macOS installer must be built on macOS." >&2
    exit 1
fi

command -v jpackage >/dev/null 2>&1 || { echo "Error: JDK 17+ with jpackage is required." >&2; exit 1; }

# Always package the current sources, even when a release JAR already exists.
MAVEN_ARGS=(-f "${PROJECT_DIR}/pom.xml" package -DskipTests)
if [[ -n "${FOCUS_MAVEN_REPO:-}" ]]; then
    MAVEN_ARGS+=("-Dmaven.repo.local=${FOCUS_MAVEN_REPO}")
elif [[ -d "${PROJECT_DIR}/.m2repo" ]]; then
    MAVEN_ARGS+=("-Dmaven.repo.local=${PROJECT_DIR}/.m2repo")
fi
mvn "${MAVEN_ARGS[@]}" "$@"
JAR_FILE="${PROJECT_DIR}/productivity-app/target/productivity-app-1.0.0-SNAPSHOT.jar"

RESOURCE_DIR="${PROJECT_DIR}/packaging/resources"
BUILD_DIR="$(mktemp -d "${PROJECT_DIR}/productivity-app/target/mac-package.XXXXXX")"
trap 'rm -rf "${BUILD_DIR}"' EXIT
INPUT_DIR="${BUILD_DIR}/input"
OUTPUT_DIR="${BUILD_DIR}/output"
mkdir -p "${INPUT_DIR}" "${OUTPUT_DIR}"
/bin/bash "${PROJECT_DIR}/packaging/macos-icon.sh" "${BUILD_DIR}/Focus.icns"
cat > "${BUILD_DIR}/tray.properties" <<'PROPERTIES'
main-jar=focus-tray.jar
main-class=FocusTray
java-options=-Dapple.awt.UIElement=true
PROPERTIES
cp "${JAR_FILE}" "${INPUT_DIR}/focus.jar"
mkdir -p "${BUILD_DIR}/tray"
javac --release 17 -d "${BUILD_DIR}/tray" "${BIN_DIR}/desktop/FocusTray.java"
cp "${PROJECT_DIR}/productivity-framework/src/main/resources/static/favicon-32x32.png" "${BUILD_DIR}/tray/focus-tray.png"
git -C "${PROJECT_DIR}" rev-parse HEAD > "${BUILD_DIR}/tray/focus-revision.txt" 2>/dev/null || true
jar --create --file "${INPUT_DIR}/focus-tray.jar" --main-class FocusTray -C "${BUILD_DIR}/tray" .
cp "${SCRIPT_DIR}/install-tray.sh" "${SCRIPT_DIR}/tray-service.sh" "${INPUT_DIR}/"
# Keep previous installers out of the app inside the new disk image.
if unzip -Z1 "${INPUT_DIR}/focus.jar" "BOOT-INF/classes/installers/*.dmg" >/dev/null 2>&1; then
    zip -qd "${INPUT_DIR}/focus.jar" "BOOT-INF/classes/installers/*.dmg"
fi

# Generate high-resolution visual artwork if missing
if [[ ! -f "${PROJECT_DIR}/packaging/dmg-background.png" ]]; then
    echo "Generating DMG background artwork..."
    python3 "${PROJECT_DIR}/packaging/generate_dmg_background.py"
fi
if [[ ! -f "${RESOURCE_DIR}/Focus-background.tiff" ]]; then
    sips -s format tiff "${PROJECT_DIR}/packaging/dmg-background.png" --out "${RESOURCE_DIR}/Focus-background.tiff" >/dev/null 2>&1 || true
fi

# 1. Build Focus.app image bundle
echo "Building native Focus.app bundle..."
jpackage \
  --type app-image \
  --name Focus \
  --app-version 1.0.0 \
  --vendor "Focus Productivity" \
  --description "Personal productivity tracker" \
  --mac-package-identifier com.productivity.focus \
  --mac-package-name Focus \
  --mac-app-category public.app-category.productivity \
  --input "${INPUT_DIR}" \
  --main-jar focus.jar \
  --main-class org.springframework.boot.loader.launch.JarLauncher \
  --java-options "-Dfocus.packaged=true" \
  --jlink-options "--strip-debug --no-man-pages --no-header-files" \
  --add-launcher "FocusTray=${BUILD_DIR}/tray.properties" \
  --icon "${BUILD_DIR}/Focus.icns" \
  --resource-dir "${RESOURCE_DIR}" \
  --dest "${OUTPUT_DIR}"

# Build 1-Click GUI Installer Application
echo "Building automated 1-Click Install Focus.app..."
"${PROJECT_DIR}/packaging/build_mac_installer_app.sh" "${OUTPUT_DIR}/Install Focus.app"

if [[ "${FOCUS_DMG_ONLY:-0}" != 1 ]]; then
    echo "Creating Focus-1.0.0-macOS.zip..."
    (cd "${OUTPUT_DIR}" && zip -q -r -y "${BUILD_DIR}/Focus-1.0.0-macOS.zip" Focus.app)
    cp "${JAR_FILE}" "${BUILD_DIR}/focus.jar"
    mv -f "${BUILD_DIR}/focus.jar" "${BIN_DIR}/focus.jar"
    mv -f "${BUILD_DIR}/Focus-1.0.0-macOS.zip" "${BIN_DIR}/mac/Focus-1.0.0-macOS.zip"
fi

# Only the installer is visible when Finder opens the disk image.
mv "${OUTPUT_DIR}/Focus.app" "${OUTPUT_DIR}/Install Focus.app/Contents/Resources/Focus.app"
hdiutil create -fs HFS+ -volname "Install Focus" -srcfolder "${OUTPUT_DIR}" \
  -format UDZO "${BUILD_DIR}/Focus-1.0.0.dmg"
hdiutil verify "${BUILD_DIR}/Focus-1.0.0.dmg"
mv -f "${BUILD_DIR}/Focus-1.0.0.dmg" "${BIN_DIR}/mac/Focus-1.0.0.dmg"
