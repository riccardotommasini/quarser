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
  case "$v" in baseline-nt*) F="$D/dataset_docorder.nt";; *) F="$D/dataset_flattened.jsonld";; esac   # N-Triples variants read the .nt file
  "$B" "$v" "$F" --rows $QS > "$T/$v" 2> "$T/$v.err"
  # a skipping variant never builds the skipped triples, so its "# triples" count differs by design: compare the rows only
  case "$v" in quarser-skip*) tail -n +2 "$T/oracle" > "$T/o.cmp"; tail -n +2 "$T/$v" > "$T/v.cmp";; *) cp "$T/oracle" "$T/o.cmp"; cp "$T/$v" "$T/v.cmp";; esac
  if cmp -s "$T/o.cmp" "$T/v.cmp"; then echo "AGREE  $v"; else echo "DIFFER $v"; diff "$T/o.cmp" "$T/v.cmp" | head -${DIFFS:-8}; head -3 "$T/$v.err"; fi
done
rm -rf "$T"
