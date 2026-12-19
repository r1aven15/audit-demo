#!/usr/bin/env bash
# Собирает debug APK для audit-client и/или audit-remote без Android Studio.
# Нужны: Linux/macOS, curl, python3, JDK 17+.
#   ./scripts/build-apk.sh            # оба приложения
#   ./scripts/build-apk.sh audit-client
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TOOLS="$ROOT/.tools"
SDK="$TOOLS/android-sdk"
GRADLE_VERSION="8.5"
TARGETS=("$@")
[ ${#TARGETS[@]} -eq 0 ] && TARGETS=(audit-client audit-remote)

log() { printf '\n==> %s\n' "$*"; }

if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then
  JAVA="$JAVA_HOME/bin/java"
elif command -v java >/dev/null 2>&1; then
  JAVA="$(command -v java)"
else
  echo "JDK 17+ не найден. Установите Temurin 17 и задайте JAVA_HOME." >&2
  exit 1
fi
JAVA_MAJOR="$("$JAVA" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
if [ "${JAVA_MAJOR:-0}" -lt 17 ]; then
  echo "Нужен JDK 17+, найден ${JAVA_MAJOR}." >&2
  exit 1
fi
export JAVA_HOME="$(dirname "$(dirname "$(readlink -f "$JAVA")")")"
log "JDK: $JAVA_HOME"

if [ ! -x "$SDK/cmdline-tools/latest/bin/sdkmanager" ]; then
  log "Скачиваю Android command-line tools"
  mkdir -p "$TOOLS"
  curl -fsSL -o "$TOOLS/cmdtools.zip" \
    https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip
  python3 -m zipfile -e "$TOOLS/cmdtools.zip" "$TOOLS/cmdtools-tmp"
  mkdir -p "$SDK/cmdline-tools"
  rm -rf "$SDK/cmdline-tools/latest"
  mv "$TOOLS/cmdtools-tmp/cmdline-tools" "$SDK/cmdline-tools/latest"
  chmod +x "$SDK/cmdline-tools/latest/bin/"*
fi

log "Принимаю лицензии и ставлю SDK 34"
yes | "$SDK/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$SDK" --licenses >/dev/null
"$SDK/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$SDK" \
  "platform-tools" "platforms;android-34" "build-tools;34.0.0" >/dev/null

GRADLE_BIN="$TOOLS/gradle-$GRADLE_VERSION/bin/gradle"
if [ ! -x "$GRADLE_BIN" ]; then
  log "Скачиваю Gradle $GRADLE_VERSION"
  curl -fsSL -o "$TOOLS/gradle.zip" "https://services.gradle.org/distributions/gradle-$GRADLE_VERSION-bin.zip"
  python3 -m zipfile -e "$TOOLS/gradle.zip" "$TOOLS"
  chmod +x "$GRADLE_BIN"
fi

mkdir -p "$ROOT/dist"
for project in "${TARGETS[@]}"; do
  log "Сборка $project"
  printf 'sdk.dir=%s\n' "$SDK" > "$ROOT/$project/local.properties"
  ( cd "$ROOT/$project" && "$GRADLE_BIN" assembleDebug --no-daemon -q )
  cp "$ROOT/$project/app/build/outputs/apk/debug/"*.apk "$ROOT/dist/"
done

log "Готово. APK:"
ls -lh "$ROOT/dist/"*.apk
