#!/bin/bash
# Compile the LUBM Univ-Bench Artificial Data Generator (UBA 1.7, GPL-2+, Lehigh SWAT Lab)
# from a source directory. The generator is NOT vendored in this repository; see docs/DATASETS.md.
# usage: build-generator.sh <dir containing edu/lehigh/swat/bench/uba/*.java>
set -euo pipefail
SRC="${1:?usage: $0 <uba-source-dir>}"
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
OUT="$ROOT/data/tools/uba/classes"
mkdir -p "$OUT"
javac --release 8 -nowarn -d "$OUT" "$SRC"/edu/lehigh/swat/bench/uba/*.java 2>&1 | grep -v "^Note:\|warning: \[options\]" || true
test -f "$OUT/edu/lehigh/swat/bench/uba/Generator.class" && echo "built: $OUT"
