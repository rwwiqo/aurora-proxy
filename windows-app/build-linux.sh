#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
APP_DIR="$ROOT_DIR/windows-app"
NATIVE_DIR="$APP_DIR/src/main/resources/native"

mkdir -p "$NATIVE_DIR"

echo "==> 1. Building Rust JNI library (libaurora_jni.so)..."
(cd "$ROOT_DIR/rust-jni" && cargo build --release)
cp "$ROOT_DIR/rust-jni/target/release/libaurora_jni.so" "$NATIVE_DIR/libaurora_jni.so"

if [ ! -f "$NATIVE_DIR/sing-box" ]; then
    if command -v sing-box >/dev/null 2>&1; then
        echo "==> 2. Copying system sing-box into resources/native/..."
        cp "$(command -v sing-box)" "$NATIVE_DIR/sing-box"
        chmod +x "$NATIVE_DIR/sing-box"
    else
        echo "==> 2. WARNING: sing-box not found in PATH or $NATIVE_DIR/sing-box"
        echo "       Install via 'sudo pacman -S sing-box' or place Linux sing-box binary in $NATIVE_DIR/sing-box"
    fi
fi

echo "==> 3. Building Compose Desktop app for Linux..."
cd "$APP_DIR"
chmod +x ./gradlew
./gradlew createDistributable

if command -v dpkg-deb >/dev/null 2>&1; then
    echo "==> 4. Building .deb package..."
    ./gradlew packageDeb
else
    echo "==> 4. Skipping .deb (dpkg-deb not installed). Portable bundle ready at:"
    if [ -d "$APP_DIR/build/compose/binaries/main/app/aurora-proxy" ]; then
        echo "       $APP_DIR/build/compose/binaries/main/app/aurora-proxy/"
    else
        echo "       $APP_DIR/build/compose/binaries/main/app/Aurora Proxy/"
    fi
fi

echo "==> Done!"
