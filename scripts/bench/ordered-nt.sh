#!/bin/bash
# Writes dataset_docorder.nt (N-Triples in the JSON-LD document's triple order) next to each flattened file.
# usage: scripts/bench/ordered-nt.sh [scales]   e.g. 1,10,25   (needs scripts/lubm materialised data)
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"; cd "$ROOT"
if [ -z "${JAVA_HOME:-}" ] && [ -x /usr/libexec/java_home ]; then export JAVA_HOME="$(/usr/libexec/java_home -v 21)"; fi
./mvnw -q -B compile dependency:build-classpath -Dmdep.outputFile=target/cp.txt >/dev/null
for s in $(echo "${1:-1,10}" | tr ',' ' '); do
  d=$(printf 'data/lubm/scale_%03d/inferred' "$s")
  "$JAVA_HOME/bin/java" -Xmx${QUARSER_XMX:-4g} -cp "target/classes:$(cat target/cp.txt)" org.quarser.tools.OrderedNTriples "$d/dataset_flattened.jsonld" "$d/dataset_docorder.nt"
done
