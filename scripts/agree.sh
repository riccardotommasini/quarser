#!/bin/sh
# Correctness gate: for a WatDiv scale, every frozen query must give the same sorted rows (and the same triple count)
# from the JSON-LD path as from the N-Triples oracle. usage: scripts/agree.sh 001|010 [VARIANT ...]  (default: baseline-jsonld-store baseline-jsonld-bulk)
HERE="$(cd "$(dirname "$0")/.." && pwd)"
Q="${QUARSER:-$HOME/_Code/quarser}"; S="$1"; shift
[ $# -eq 0 ] && set -- baseline-jsonld-store baseline-jsonld-bulk
DS="${DATASET:-watdiv}"   # watdiv | lubm (lubm: the materialised "inferred" files, one fixed query set for all scales)
if [ "$DS" = lubm ]; then D="$Q/data/lubm/scale_$S/inferred"; QD="$HERE/queries/lubm"; else D="$Q/data/watdiv/scale_$S/jsonld"; [ -d "$D" ] || D="$HERE/data-extra/watdiv/scale_$S/jsonld"; QD="$HERE/queries/watdiv/s$S"; fi
B="$HERE/target/release/bench"
if [ -n "${GATEQ:-}" ]; then QS=$(for q in $GATEQ; do echo "$QD/$q.sparql"; done); else QS=$(ls "$QD"/*.sparql); fi   # GATEQ="S2-001 ...": a subset (for the big scales, where one pass per query is long)
T="$(mktemp -d)"
"$B" baseline-nt-store "$D/dataset_docorder.nt" --rows $QS > "$T/oracle" || exit 1
echo "$DS scale $S: oracle $(grep -c '^# /' "$T/oracle") queries, $(head -1 "$T/oracle")"
for v in "$@"; do
  # the positional-map build is setup, not a variant to compare: it writes the sidecar the posmap variant reads
  if [ "$v" = quarser-posmap-build ]; then "$B" "$v" "$D/dataset_flattened.jsonld" 2> "$T/posmap.err" | tail -1 > /dev/null; echo "built   posmap sidecar ($(head -1 "$T/posmap.err"))"; continue; fi
  case "$v" in baseline-nt*) F="$D/dataset_docorder.nt";; *) F="$D/dataset_flattened.jsonld";; esac   # N-Triples variants read the .nt file
  "$B" "$v" "$F" --rows $QS > "$T/$v" 2> "$T/$v.err"
  # a skipping variant never builds the skipped triples, so its "# triples" count differs by design: compare the rows only
  case "$v" in *skip*) tail -n +2 "$T/oracle" > "$T/o.cmp"; tail -n +2 "$T/$v" > "$T/v.cmp";; *) cp "$T/oracle" "$T/o.cmp"; cp "$T/$v" "$T/v.cmp";; esac
  if cmp -s "$T/o.cmp" "$T/v.cmp"; then echo "AGREE  $v"; else echo "DIFFER $v"; diff "$T/o.cmp" "$T/v.cmp" | head -${DIFFS:-8}; head -3 "$T/$v.err"; fi
done
rm -rf "$T"
