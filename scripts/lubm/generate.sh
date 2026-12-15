#!/bin/bash
# usage: generate.sh <universities> [seed]   -> data/lubm/scale_<NNN>/owl/*.owl (RDF/XML)
set -euo pipefail
N="${1:?usage: $0 <universities> [seed]}"; SEED="${2:-0}"
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
CP="$ROOT/data/tools/uba/classes"
ONTO="http://swat.cse.lehigh.edu/onto/univ-bench.owl"   # stock univ-bench namespace
DIR="$ROOT/data/lubm/scale_$(printf '%03d' "$N")/owl"
mkdir -p "$DIR"; cd "$DIR"
java -Xmx${QUARSER_XMX:-4g} -cp "$CP" edu.lehigh.swat.bench.uba.Generator -univ "$N" -seed "$SEED" -onto "$ONTO"
echo "generated $(ls *.owl | wc -l | tr -d ' ') files in $DIR (seed $SEED)"
