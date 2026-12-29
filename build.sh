#!/usr/bin/env bash
# LaraDroid build script.
# Installs JDK 17, Android SDK, NDK and CMake. Sets the environment
# (persistently in ~/.bashrc and ~/.profile). Downloads Gradle and all
# project dependencies. Builds the debug APK.
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
TOOLS_DIR="${LARADROID_TOOLS_DIR:-$HOME/.laradroid}"
ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
JAVA_VERSION="17"

log() { printf '\n==> %s\n' "$*"; }

# ---------------------------------------------------------------- arch --------
case "$(uname -m)" in
  x86_64|amd64)  ADOPTIUM_ARCH="x64" ;;
  aarch64|arm64) ADOPTIUM_ARCH="aarch64" ;;
  *) echo "Unsupported architecture: $(uname -m)" >&2; exit 1 ;;
esac

# ---------------------------------------------------------------- JDK --------
if ! command -v java >/dev/null 2>&1; then
  log "Installing Temurin JDK $JAVA_VERSION (local, no root)"
  mkdir -p "$TOOLS_DIR"
  JDK_DIR="$TOOLS_DIR/jdk-$JAVA_VERSION"
  if [ ! -x "$JDK_DIR/bin/java" ]; then
    JDK_URL="https://api.adoptium.net/v3/binary/latest/$JAVA_VERSION/ga/linux/$ADOPTIUM_ARCH/jdk/hotspot/normal/eclipse"
    tmp="$(mktemp -d)"
    curl -fsSL "$JDK_URL" -o "$tmp/jdk.tar.gz"
    mkdir -p "$JDK_DIR"
    tar -xzf "$tmp/jdk.tar.gz" -C "$JDK_DIR" --strip-components=1
    rm -rf "$tmp"
  fi
  export JAVA_HOME="$JDK_DIR"
  export PATH="$JAVA_HOME/bin:$PATH"
else
  export JAVA_HOME="${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(command -v java)")")")}"
fi
java -version

# ------------------------------------------------------- Android SDK --------
log "Installing Android command-line tools"
CMDLINE_TOOLS="$ANDROID_HOME/cmdline-tools/latest"
if [ ! -x "$CMDLINE_TOOLS/bin/sdkmanager" ]; then
  mkdir -p "$ANDROID_HOME/cmdline-tools"
  tmp="$(mktemp -d)"
  curl -fsSL "https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip" -o "$tmp/tools.zip"
  unzip -q "$tmp/tools.zip" -d "$tmp"
  rm -rf "$CMDLINE_TOOLS"
  mv "$tmp/cmdline-tools" "$CMDLINE_TOOLS"
  rm -rf "$tmp"
fi
export ANDROID_HOME
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export PATH="$CMDLINE_TOOLS/bin:$ANDROID_HOME/platform-tools:$PATH"

# sdkmanager stops reading stdin when done, so `yes` gets SIGPIPE (141).
# Ignore only that exit code from `yes` and keep the sdkmanager exit code.
run_sdkmanager() {
  local out rc
  out="$(mktemp)"
  set +o pipefail
  yes | sdkmanager --sdk_root="$ANDROID_HOME" "$@" >"$out" 2>&1
  rc=${PIPESTATUS[1]}
  set -o pipefail
  if [ "$rc" -ne 0 ]; then
    cat "$out" >&2
    rm -f "$out"
    echo "sdkmanager failed with exit code $rc" >&2
    exit "$rc"
  fi
  rm -f "$out"
}

log "Accepting Android SDK licenses"
run_sdkmanager --licenses || true

log "Installing Android SDK packages (platform 34, build-tools 34, NDK, CMake)"
run_sdkmanager \
  "platform-tools" \
  "platforms;android-34" \
  "build-tools;34.0.0" \
  "ndk;26.1.10909125" \
  "cmake;3.22.1"

# --------------------------------------------- persistent environment -------
log "Saving environment to ~/.bashrc and ~/.profile"
ENV_BLOCK="# >>> laradroid build environment >>>
export JAVA_HOME=\"$JAVA_HOME\"
export ANDROID_HOME=\"$ANDROID_HOME\"
export ANDROID_SDK_ROOT=\"$ANDROID_HOME\"
export PATH=\"\$JAVA_HOME/bin:\$ANDROID_HOME/cmdline-tools/latest/bin:\$ANDROID_HOME/platform-tools:\$PATH\"
# <<< laradroid build environment <<<"

for rc in "$HOME/.bashrc" "$HOME/.profile"; do
  touch "$rc"
  if ! grep -q ">>> laradroid build environment >>>" "$rc"; then
    printf '\n%s\n' "$ENV_BLOCK" >> "$rc"
  fi
done

printf 'sdk.dir=%s\n' "$ANDROID_HOME" > "$PROJECT_DIR/local.properties"

# ---------------------------------------------------------------- build ------
log "Building debug APK (downloads Gradle and all dependencies)"
cd "$PROJECT_DIR"
chmod +x gradlew
./gradlew --console=plain assembleDebug

log "Done. APK: $PROJECT_DIR/app/build/outputs/apk/debug/app-debug.apk"
