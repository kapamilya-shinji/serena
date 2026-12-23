#!/usr/bin/env bash
# Fetches VOICEVOX CORE for Android (MIT) and the VOICEVOX ONNX Runtime for Android arm64
# from VOICEVOX's official GitHub releases into third_party/. The build includes the
# VOICEVOX engine mode only when these files are present; without them Serena still builds.
# Voice models (n0.vvm, the "VOICEVOX Nemo" voices) are NOT bundled: the app downloads them
# from VOICEVOX's release page when the user chooses the VOICEVOX mode.
set -euo pipefail
cd "$(dirname "$0")/.."
CORE_VERSION=0.17.1
ORT_VERSION=1.23.2
mkdir -p third_party
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

curl -fsSL --retry 4 -o "$tmp/java_packages.zip" \
  "https://github.com/VOICEVOX/voicevox_core/releases/download/${CORE_VERSION}/java_packages.zip"
echo "java_packages.zip sha256: $(sha256sum "$tmp/java_packages.zip" | cut -d' ' -f1)"
rm -rf third_party/voicevox-maven
mkdir -p third_party/voicevox-maven
unzip -q "$tmp/java_packages.zip" -d "$tmp/jp"
# The zip holds a Maven repository (jp/hiroshiba/voicevoxcore/...), sometimes under one top folder.
src=$(dirname "$(find "$tmp/jp" -type d -path '*/jp/hiroshiba/voicevoxcore' | head -1)")
src=$(dirname "$(dirname "$src")")
cp -r "$src/jp" third_party/voicevox-maven/
find third_party/voicevox-maven -name '*.aar' | head

curl -fsSL --retry 4 -o "$tmp/ort.tgz" \
  "https://github.com/VOICEVOX/onnxruntime-builder/releases/download/voicevox_onnxruntime-${ORT_VERSION}/voicevox_onnxruntime-android-arm64-${ORT_VERSION}.tgz"
echo "onnxruntime sha256: $(sha256sum "$tmp/ort.tgz" | cut -d' ' -f1)"
mkdir -p "$tmp/ort"
tar -xzf "$tmp/ort.tgz" -C "$tmp/ort"
rm -rf third_party/voicevox-jni
mkdir -p third_party/voicevox-jni/arm64-v8a
so=$(find "$tmp/ort" -name 'libvoicevox_onnxruntime*.so*' -type f | head -1)
cp "$so" third_party/voicevox-jni/arm64-v8a/libvoicevox_onnxruntime.so
terms=$(find "$tmp/ort" -iname 'TERMS*' | head -1 || true)
[ -n "$terms" ] && cp "$terms" third_party/voicevox-jni/VOICEVOX_ONNXRUNTIME_TERMS.txt
ls -la third_party/voicevox-jni/arm64-v8a
