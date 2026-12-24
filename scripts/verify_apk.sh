#!/usr/bin/env bash
# Checks a built Serena APK for the native-code mistakes that crashed or broke voices in 5.15.x,
# so they are caught by the build instead of on a phone. Usage: scripts/verify_apk.sh <apk>
set -euo pipefail
apk="$1"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
fail=0
dexdump=$(ls "$ANDROID_HOME"/build-tools/*/dexdump 2>/dev/null | sort -V | tail -1)
[ -n "$dexdump" ] || { echo "dexdump not found"; exit 1; }
unzip -q -o "$apk" 'classes*.dex' 'lib/arm64-v8a/*' -d "$tmp"

# 1. sherpa-onnx's native code calls invoke([F)Ljava/lang/Integer; on the audio callback.
for d in "$tmp"/classes*.dex; do "$dexdump" -d "$d"; done > "$tmp/dump.txt" 2>/dev/null || true
if grep -q "Class descriptor.*SherpaSamplesCallback;" "$tmp/dump.txt"; then
  if grep -Eq "SherpaSamplesCallback[.;]+invoke:\(\[F\)Ljava/lang/Integer;" "$tmp/dump.txt"; then
    echo "OK: SherpaSamplesCallback.invoke([F)Ljava/lang/Integer; is in the dex"
  else
    echo "FAIL: SherpaSamplesCallback has no invoke([F)Ljava/lang/Integer;"; fail=1
    grep -A40 "Class descriptor.*SherpaSamplesCallback;" "$tmp/dump.txt" | grep -E "name|type" | head -20
  fi
else
  echo "FAIL: SherpaSamplesCallback not found in the dex"; fail=1
fi

# 2. ONNX Runtime's Java API uses its own renamed runtime, not sherpa-onnx's libonnxruntime.so.
lib="$tmp/lib/arm64-v8a"
for f in libonnxruntime.so libonnxrtjava4.so libonnxruntime4j_jni.so libsherpa-onnx-jni.so; do
  [ -f "$lib/$f" ] && echo "OK: $f packaged" || { echo "FAIL: $f missing"; fail=1; }
done
if readelf -d "$lib/libonnxruntime4j_jni.so" | grep -q "NEEDED.*\[libonnxrtjava4.so\]"; then
  echo "OK: libonnxruntime4j_jni.so needs libonnxrtjava4.so"
else
  echo "FAIL: libonnxruntime4j_jni.so does not need libonnxrtjava4.so"; fail=1
fi
need=$(readelf -V "$lib/libonnxruntime4j_jni.so" | grep -o "VERS_[0-9.]*" | sort -u | tr '\n' ' ')
have=$(readelf -V "$lib/libonnxrtjava4.so" | grep -o "VERS_[0-9.]*" | sort -u | tr '\n' ' ')
for v in $need; do
  echo "$have" | grep -qw "$v" && echo "OK: libonnxrtjava4.so defines $v" || { echo "FAIL: $v needed but not defined"; fail=1; }
done
need2=$(readelf -V "$lib/libsherpa-onnx-c-api.so" 2>/dev/null | grep -o "VERS_[0-9.]*" | sort -u | tr '\n' ' ' || true)
have2=$(readelf -V "$lib/libonnxruntime.so" | grep -o "VERS_[0-9.]*" | sort -u | tr '\n' ' ')
for v in $need2; do
  echo "$have2" | grep -qw "$v" && echo "OK: libonnxruntime.so (sherpa-onnx) defines $v" || { echo "FAIL: sherpa needs $v from libonnxruntime.so"; fail=1; }
done
exit $fail
