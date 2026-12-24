#!/usr/bin/env bash
# Puts the recognition models of Serena Guide on the branch models/serena-guide (kept out of main, so clones stay
# small) and pins the app to that commit. Usage: tools/serena-guide/publish_models.sh <folder with the files>
# Do not delete or rewrite that branch: installed apps download from its commits.
set -euo pipefail
from=$(realpath "$1"); cd "$(dirname "$0")/../.."; root=$PWD
wt=$(mktemp -d)/m
if git fetch -q origin models/serena-guide 2>/dev/null; then git worktree add -q -B models/serena-guide "$wt" FETCH_HEAD
else git worktree add -q --orphan -b models/serena-guide "$wt"; fi
for f in guide-detector.onnx guide-scene.onnx guide-text-find.onnx guide-text-read.onnx guide-letters.csv guide-palm.onnx guide-hand.onnx README.md; do cp "$from/$f" "$wt/$f"; done
cd "$wt"; git add -A; git diff --cached --quiet || git commit -q -m "${2:-Serena Guide recognition models}"
git push -q origin models/serena-guide; sha=$(git rev-parse HEAD); cd "$root"
v() { echo "    const val $1_BYTES = $(stat -c %s "$wt/$2")L; const val $1_SHA = \"$(sha256sum "$wt/$2" | cut -d' ' -f1)\""; }
{ cat <<K
package com.kapamilya.serena.guide.device

/**
 * Where the recognition models are, pinned to one commit of the branch models/serena-guide in this repository, and what
 * they must be. Written by tools/serena-guide/publish_models.sh.
 */
internal object ModelFiles {
    const val BASE = "https://raw.githubusercontent.com/kapamilya-shinji/serena/$sha/"
K
v DETECTOR guide-detector.onnx; v SCENE guide-scene.onnx; v TEXT_FIND guide-text-find.onnx; v TEXT_READ guide-text-read.onnx; v LETTERS guide-letters.csv; v PALM guide-palm.onnx; v HAND guide-hand.onnx
echo "}"; } > guide-core/src/main/java/com/kapamilya/serena/guide/device/ModelFiles.kt
git worktree remove --force "$wt"; echo "pinned to $sha"
