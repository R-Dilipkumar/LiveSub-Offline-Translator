#!/usr/bin/env bash
# Builds app/src/main/jniLibs/<abi>/libsherpa-onnx-mt.so, which runs the VoxNexus translator.
# Needs git, curl, unzip, the Android NDK (ANDROID_NDK) and cmake with ninja (CMAKE_BIN).
set -euo pipefail
cd "$(dirname "$0")"

SHERPA_COMMIT=372085d35
# The version of the libonnxruntime.so in the app's sherpa-onnx package
ONNXRUNTIME_VERSION=1.24.3
WORK=${WORK:-$PWD/../../build/translator-library}
JNI_LIBS=$PWD/../../app/src/main/jniLibs
SOURCE_DIR=$PWD

fetch() { # <url> <sha256> <folder>
  [ -d "$3" ] && return
  curl -fsSL -o archive.tmp "$1"
  echo "$2  archive.tmp" | sha256sum -c --quiet
  mkdir "$3.tmp"
  tar xzf archive.tmp -C "$3.tmp" --strip-components=1
  mv "$3.tmp" "$3" && rm archive.tmp
}

mkdir -p "$WORK" && cd "$WORK"
[ -d sherpa ] || git clone -q -c core.autocrlf=false --filter=blob:none https://github.com/k2-fsa/sherpa-onnx sherpa
git -C sherpa checkout -q -f "$SHERPA_COMMIT"
# Adds the option "target_prefix": the translation goes on from words that are already on screen
git -C sherpa apply "$SOURCE_DIR/target-prefix.patch"
fetch https://gitlab.com/libeigen/eigen/-/archive/5.0.1/eigen-5.0.1.tar.gz e9c326dc8c05cd1e044c71f30f1b2e34a6161a3b6ecf445d56b53ff1669e3dec eigen
fetch https://github.com/nlohmann/json/archive/refs/tags/v3.12.0.tar.gz 4b92eb0c06d10683f7447ce9406cb97cd4b453be18d7279320f7b2f025c10187 json
fetch https://github.com/JuliaStrings/utf8proc/archive/refs/tags/v2.12.0.tar.gz f564011d38b2888d583d510b08e69ffa15aa117155db1b9b49ef1dfe1fa25111 utf8proc
if [ ! -d onnxruntime ]; then
  curl -fsSL -o onnxruntime.zip "https://github.com/csukuangfj/onnxruntime-libs/releases/download/v$ONNXRUNTIME_VERSION/onnxruntime-android-$ONNXRUNTIME_VERSION.zip"
  unzip -q onnxruntime.zip -d onnxruntime.tmp
  headers=$(find onnxruntime.tmp -type d -name headers | head -1)
  mv "$(dirname "$headers")" onnxruntime && rm -rf onnxruntime.tmp onnxruntime.zip
fi

here() { cygpath -m "$PWD/$1" 2>/dev/null || echo "$PWD/$1"; }
for abi in ${ABIS:-arm64-v8a armeabi-v7a x86_64}; do
  "$CMAKE_BIN/cmake" -S "$(cygpath -m "$SOURCE_DIR" 2>/dev/null || echo "$SOURCE_DIR")" -B "build-$abi" -G Ninja \
    -DCMAKE_MAKE_PROGRAM="$(ls "$CMAKE_BIN"/ninja*)" \
    -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$abi" -DANDROID_PLATFORM=android-24 -DCMAKE_BUILD_TYPE=Release \
    -DSHERPA="$(here sherpa)" -DEIGEN="$(here eigen)" -DJSON="$(here json)" \
    -DUTF8PROC="$(here utf8proc)" -DONNXRUNTIME="$(here onnxruntime)" > "build-$abi.log"
  "$CMAKE_BIN/cmake" --build "build-$abi"
  mkdir -p "$JNI_LIBS/$abi"
  cp "build-$abi/libsherpa-onnx-mt.so" "$JNI_LIBS/$abi/"
done
