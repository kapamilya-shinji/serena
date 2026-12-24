#!/usr/bin/env bash
# Fetches ONNX Runtime for Android (MIT) from Maven Central for Style-Bert-VITS2, and gives its
# Java API its own copy of the runtime, renamed to libonnxrtjava4.so.
# Why: sherpa-onnx (Kokoro, MMS, Piper) ships its own libonnxruntime.so (1.28.2, symbol version
# VERS_1.28.2). ONNX Runtime's Java library needs VERS_1.28.0 from a file of the same name, so only one
# of them could be packaged and the Java API failed to load (5.15.0 to 5.15.2). Renamed, both coexist.
set -euo pipefail
cd "$(dirname "$0")/.."
VERSION=1.28.0
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
curl -fsSL --retry 4 -o "$tmp/ort.aar" \
  "https://repo1.maven.org/maven2/com/microsoft/onnxruntime/onnxruntime-android/${VERSION}/onnxruntime-android-${VERSION}.aar"
echo "onnxruntime-android ${VERSION} sha256: $(sha256sum "$tmp/ort.aar" | cut -d' ' -f1)"
unzip -q "$tmp/ort.aar" -d "$tmp/aar"
rm -rf third_party/ort-java third_party/ort-java-jni
mkdir -p third_party/ort-java
cp "$tmp/aar/classes.jar" "third_party/ort-java/onnxruntime-android-${VERSION}-classes.jar"
for abi in arm64-v8a armeabi-v7a; do
  [ -f "$tmp/aar/jni/$abi/libonnxruntime.so" ] || continue
  mkdir -p "third_party/ort-java-jni/$abi"
  cp "$tmp/aar/jni/$abi/libonnxruntime.so" "third_party/ort-java-jni/$abi/libonnxrtjava4.so"
  cp "$tmp/aar/jni/$abi/libonnxruntime4j_jni.so" "third_party/ort-java-jni/$abi/libonnxruntime4j_jni.so"
  python3 scripts/patch_elf_dynstr.py "third_party/ort-java-jni/$abi/libonnxrtjava4.so" libonnxruntime.so libonnxrtjava4.so
  python3 scripts/patch_elf_dynstr.py "third_party/ort-java-jni/$abi/libonnxruntime4j_jni.so" libonnxruntime.so libonnxrtjava4.so
done
ls -la third_party/ort-java third_party/ort-java-jni/*
