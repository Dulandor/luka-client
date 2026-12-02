#!/bin/sh
# Starts the luka launcher on macOS (Apple Silicon ARM64).
#   Game files, settings and logins: ~/Library/Application Support/luka (override with LUKA_HOME)
#   Java for the launcher: bundled runtime/, $DATA/launcher-runtime, system/Homebrew ARM64 Java 21+,
#   or auto-downloaded Eclipse Temurin 25 aarch64 JRE (SHA-256 verified).
set -eu

SELF_DIR=$(cd "$(dirname "$0")" && pwd)
APP="$SELF_DIR"
DATA=${LUKA_HOME:-"$HOME/Library/Application Support/luka"}
mkdir -p "$DATA"

major() {
  "$1" -version 2>&1 | sed -n 's/.*version "\([0-9][0-9]*\)\(\.[^"]*\)\{0,1\}".*/\1/p' | head -n 1 | grep . || echo 0
}

is_arm64_java() {
  file -b "$1" 2>/dev/null | grep -qi "arm64"
}

find_java_in() {
  base="$1"
  for bin in "$base/Contents/Home/bin/java" "$base/bin/java"; do
    if [ -x "$bin" ] && is_arm64_java "$bin" && [ "$(major "$bin")" -ge 21 ]; then
      printf '%s\n' "$bin"
      return 0
    fi
  done
  return 1
}

JAVA=""
for candidate in \
  "$APP/runtime" \
  "$DATA/launcher-runtime" \
  "/opt/homebrew/opt/openjdk@25/libexec/openjdk.jdk" \
  "/opt/homebrew/opt/openjdk/libexec/openjdk.jdk" \
  "/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk"
do
  if found=$(find_java_in "$candidate"); then
    JAVA="$found"
    break
  fi
done

if [ -z "$JAVA" ] && [ -d "/Library/Java/JavaVirtualMachines" ]; then
  for jvm in /Library/Java/JavaVirtualMachines/*.jdk; do
    [ -d "$jvm" ] || continue
    if found=$(find_java_in "$jvm"); then
      JAVA="$found"
      break
    fi
  done
fi

if [ -z "$JAVA" ] && command -v java >/dev/null 2>&1; then
  sys_java=$(command -v java)
  if [ "$(major "$sys_java")" -ge 21 ]; then
    JAVA="$sys_java"
  fi
fi

if [ -z "$JAVA" ]; then
  echo "luka: no ARM64 Java 21+ found, downloading Eclipse Temurin 25 aarch64 JRE (first start only)"
  API='https://api.adoptium.net/v3/assets/latest/25/hotspot?architecture=aarch64&image_type=jre&os=mac&vendor=eclipse'
  INFO=$(curl -fsSL "$API")
  LINK=$(printf '%s' "$INFO" | grep -o '"link" *: *"https://[^"]*\.tar\.gz"' | head -n 1 | sed 's/.*"\(https[^"]*\)"/\1/')
  SUM=$(printf '%s' "$INFO" | grep -o '"checksum" *: *"[0-9a-f]\{64\}"' | head -n 1 | sed 's/.*"\([0-9a-f]\{64\}\)"/\1/')
  if [ -z "$LINK" ] || [ -z "$SUM" ]; then
    echo "luka: Adoptium returned no macOS aarch64 Java download; install Java 21+ and try again" >&2
    exit 1
  fi
  PART="$DATA/launcher-runtime.download.tar.gz"
  curl -fsSL "$LINK" -o "$PART"
  ACTUAL=$(shasum -a 256 "$PART" | awk '{print $1}')
  if [ "$ACTUAL" != "$SUM" ]; then
    rm -f "$PART"
    echo "luka: downloaded Java failed SHA-256 verification" >&2
    exit 1
  fi
  rm -rf "$DATA/launcher-runtime.installing"
  mkdir -p "$DATA/launcher-runtime.installing"
  tar -xzf "$PART" -C "$DATA/launcher-runtime.installing" --strip-components=1
  rm -f "$PART"
  rm -rf "$DATA/launcher-runtime"
  mv "$DATA/launcher-runtime.installing" "$DATA/launcher-runtime"
  JAVA=$(find_java_in "$DATA/launcher-runtime")
fi

# Configure bundled MoltenVK + Vulkan loader if present
if [ -d "$APP/vulkan" ]; then
  if [ -f "$APP/vulkan/libvulkan.1.dylib" ]; then
    export LUKA_VULKAN_LIBRARY="${LUKA_VULKAN_LIBRARY:-$APP/vulkan/libvulkan.1.dylib}"
    export SDL_VULKAN_LIBRARY="${SDL_VULKAN_LIBRARY:-$APP/vulkan/libvulkan.1.dylib}"
  fi
  if [ -f "$APP/vulkan/MoltenVK_icd.json" ]; then
    export VK_ICD_FILENAMES="${VK_ICD_FILENAMES:-$APP/vulkan/MoltenVK_icd.json}"
    export VK_DRIVER_FILES="${VK_DRIVER_FILES:-$APP/vulkan/MoltenVK_icd.json}"
  fi
fi

# Apple Silicon MoltenVK high-FPS & smooth frame-pacing defaults (respects user env overrides)
export MVK_CONFIG_USE_METAL_ARGUMENT_BUFFERS="${MVK_CONFIG_USE_METAL_ARGUMENT_BUFFERS:-1}"
export MVK_CONFIG_SYNCHRONOUS_QUEUE_SUBMITS="${MVK_CONFIG_SYNCHRONOUS_QUEUE_SUBMITS:-0}"
export MVK_CONFIG_VK_SEMAPHORE_SUPPORT_STYLE="${MVK_CONFIG_VK_SEMAPHORE_SUPPORT_STYLE:-1}"
export MVK_CONFIG_USE_COMMAND_POOLING="${MVK_CONFIG_USE_COMMAND_POOLING:-1}"
export MVK_CONFIG_FAST_MATH_ENABLED="${MVK_CONFIG_FAST_MATH_ENABLED:-2}"
export ASTATINE_FRAMES="${ASTATINE_FRAMES:-3}"
export ASTATINE_DIRECT_KEEP_MS="${ASTATINE_DIRECT_KEEP_MS:-1000}"

# Ensure Homebrew tools (e.g. ffmpeg for SubFrame) are reachable when launched from Finder
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"

cd "$APP"
ICON_ARG=""
if [ -f "$APP/app-icon.png" ]; then
  ICON_ARG="-Xdock:icon=$APP/app-icon.png"
elif [ -f "$APP/logo.png" ]; then
  ICON_ARG="-Xdock:icon=$APP/logo.png"
fi
exec "$JAVA" \
  -Xshare:auto \
  -Xdock:name=luka \
  ${ICON_ARG:+"$ICON_ARG"} \
  "-Dluka.home=$DATA" \
  "-Dluka.app=$APP" \
  "-Dluka.vulkan.dir=$APP/vulkan" \
  "-Dluka.overrides=$APP/macos-overrides" \
  ${LUKA_MANIFEST:+"-Dluka.manifest=$LUKA_MANIFEST"} \
  -cp "$APP/luka-boot.jar" \
  dev.luka.launcher.Boot "$@"
