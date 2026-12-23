#!/bin/sh
# Correctness gate: for a WatDiv scale, every frozen query must give the same sorted rows (and the same triple count)
# from the JSON-LD path as from the N-Triples oracle. usage: scripts/agree.sh 001|010 [VARIANT ...]  (default: baseline-jsonld-store baseline-jsonld-bulk)
HERE="$(cd "$(dirname "$0")/.." && pwd)"
Q="${QUARSER:-$HOME/_Code/quarser}"; S="$1"; shift
[ $# -eq 0 ] && set -- baseline-jsonld-store baseline-jsonld-bulk
D="$Q/data/watdiv/scale_$S/jsonld"; B="$HERE/target/release/bench"
QS=$(ls "$HERE/queries/watdiv/s$S"/*.sparql)
T="$(mktemp -d)"
"$B" baseline-nt-store "$D/dataset_docorder.nt" --rows $QS > "$T/oracle" || exit 1
echo "scale $S: oracle $(grep -c '^# /' "$T/oracle") queries, $(head -1 "$T/oracle")"
for v in "$@"; do
  "$B" "$v" "$D/dataset_flattened.jsonld" --rows $QS > "$T/$v" 2> "$T/$v.err"
  if cmp -s "$T/oracle" "$T/$v"; then echo "AGREE  $v"; else echo "DIFFER $v"; diff "$T/oracle" "$T/$v" | head -${DIFFS:-8}; head -3 "$T/$v.err"; fi
done
rm -rf "$T"
