#!/bin/bash
# usage: materialise.sh <universities>  [ontology]
# -> data/lubm/scale_<NNN>/inferred/{dataset.nt, dataset_flattened.jsonld}
# The ontology is fetched once from the canonical Lehigh URL if absent (sha256 in docs/DATASETS.md).
set -euo pipefail
N="${1:?usage: $0 <universities> [ontology]}"
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"; cd "$ROOT"
ONTO="${2:-data/tools/univ-bench.owl}"
if [ ! -f "$ONTO" ]; then mkdir -p "$(dirname "$ONTO")"; curl -fsSL -o "$ONTO" http://swat.cse.lehigh.edu/onto/univ-bench.owl; fi
S="data/lubm/scale_$(printf '%03d' "$N")"
./mvnw -q -B compile dependency:build-classpath -Dmdep.outputFile=target/cp.txt >/dev/null
java -Xmx${QUARSER_XMX:-16g} -cp "target/classes:$(cat target/cp.txt)" org.quarser.tools.Materialise "$ONTO" "$S/jsonld/dataset.nt" "$S/inferred"
