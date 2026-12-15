#!/bin/bash
# usage: convert.sh <universities>   -> data/lubm/scale_<NNN>/jsonld/{dataset.nt,dataset_flattened.jsonld}
set -euo pipefail
N="${1:?usage: $0 <universities>}"
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"; cd "$ROOT"
S="data/lubm/scale_$(printf '%03d' "$N")"
./mvnw -q -B compile dependency:build-classpath -Dmdep.outputFile=target/cp.txt >/dev/null
java -Xmx${QUARSER_XMX:-8g} -cp "target/classes:$(cat target/cp.txt)" org.quarser.tools.RdfToJsonLd "$S/owl" "$S/jsonld"
