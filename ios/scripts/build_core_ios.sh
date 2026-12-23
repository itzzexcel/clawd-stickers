#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
IOS_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
CORE_DIR="$(cd "$IOS_DIR/../core" && pwd)"
BUILD_DIR="$IOS_DIR/build/core-ios-arm64"
OUT_LIB_DIR="$IOS_DIR/build/libs"

echo "==> Cross-compiling clawd-core (C++20 + libwebp) for iOS arm64..."
mkdir -p "$BUILD_DIR" "$OUT_LIB_DIR"

cmake -S "$CORE_DIR" -B "$BUILD_DIR" -G Ninja \
  -DCMAKE_SYSTEM_NAME=iOS \
  -DCMAKE_OSX_ARCHITECTURES=arm64 \
  -DCMAKE_OSX_DEPLOYMENT_TARGET=16.0 \
  -DCMAKE_BUILD_TYPE=Release \
  -DCLAWD_BUILD_TESTS=OFF \
  -DCMAKE_POLICY_VERSION_MINIMUM=3.5

cmake --build "$BUILD_DIR" -j "$(sysctl -n hw.ncpu 2>/dev/null || echo 4)"

echo "==> Collecting static libraries..."
find "$BUILD_DIR" \( \
  -name "libclawd_core.a" -o \
  -name "libwebp.a" -o \
  -name "libwebpmux.a" -o \
  -name "libsharpyuv.a" \
\) -exec cp -f {} "$OUT_LIB_DIR/" \;

ls -lh "$OUT_LIB_DIR"
