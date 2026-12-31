#!/bin/sh
# Run ON the VM inside tmux, from ~/qruster-vm. The multi-query variants and the positional map, on LUBM and WatDiv.
#   quarser-multi-skip-stream        all queries in one pass, private per-query copies
#   quarser-multi-store-skip-stream  all queries in one pass into a shared per-property store (interned terms)
#   quarser-posmap-build             one byte scan: node ranges and property -> nodes (sidecar file in ./posmap-cache)
#   quarser-posmap-skip-stream       read only the nodes that hold a query predicate, parse them, shared store
# Workloads: single queries (S2,L2,F3,C3 or Q1,Q9,Q14) and ALL (every frozen query of the scale, one run, one answer per query).
# Deviations on purpose: scales 25, 50, 100 use REPS_BIG repetitions and leave out the variants that make one pass per query
# (quarser-skip-stream, quarser-multi-skip-stream), which would take hours on ALL.
# usage: [TAG=rust377e] [REPS=10] [REPS_BIG=3] [GITREV=...] scripts/vm/run-multi.sh
set -u
HERE="$(cd "$(dirname "$0")/../.." && pwd)"; cd "$HERE"
. ./env.sh; export QUARSER="${QUARSER:-$HOME/quarser}"
TAG="${TAG:-rust377e}"; REPS="${REPS:-10}"; REPS_BIG="${REPS_BIG:-3}"; R="$HERE/bench-results"; mkdir -p "$R"
{ date; uptime; echo "cpus: $(nproc)"; free -g | head -2; rustc --version; echo "project revision: ${GITREV:-unknown}"; echo "data: $QUARSER (read only); WatDiv 50 from ./data-extra"; echo "reps: $REPS (scales 1, 10), $REPS_BIG (25, 50, 100)"; } > "$R/manifest-$TAG.txt"
NEW="quarser-multi-skip-stream quarser-multi-store-skip-stream quarser-posmap-skip-stream"
# stage 1: correctness check against the N-Triples oracle, before any timing (the posmap sidecar is built first)
{ for ds in "lubm 001" "lubm 010" "lubm 025" "lubm 050" "watdiv 001" "watdiv 010" "watdiv 050" "watdiv 100"; do set -- $ds
    case "$1$2" in watdiv050|watdiv100) q="S2-001 L2-001 F3-001 C3-001 S1-001 L5-001 F5-001";; *) q="";; esac
    GATEQ="$q" DATASET=$1 scripts/agree.sh $2 quarser-posmap-build $NEW
  done; } > "$R/log-$TAG-gate.txt" 2>&1
touch "$R/.done-gate-$TAG"
if grep -q DIFFER "$R/log-$TAG-gate.txt"; then echo "check failed, no timings" >> "$R/log-$TAG-gate.txt"; exit 1; fi
SMALL="baseline-jsonld-store quarser-skip-stream quarser-multi-skip-stream quarser-multi-store-skip-stream quarser-posmap-build quarser-posmap-skip-stream"
BIG="baseline-jsonld-store quarser-multi-store-skip-stream quarser-posmap-build quarser-posmap-skip-stream"
stage() { # name dataset scale reps variants workloads
  n="$1"; ds="$2"; sc="$3"; rp="$4"; vs="$5"; wl="$6"
  DATASET=$ds python3 scripts/coldrun.py $sc "$rp" "$R/step-$TAG-$n.csv" $vs --workloads $wl > "$R/log-$TAG-$n.txt" 2>&1
  python3 scripts/to_coldstart.py "$R/step-$TAG-$n.csv" "$R/coldstart-$TAG-$n.csv" "$QUARSER"; touch "$R/.done-$n-$TAG"
}
stage lubm001 lubm 001 "$REPS" "$SMALL" Q1,Q9,Q14,ALL
stage lubm010 lubm 010 "$REPS" "$SMALL" Q1,Q9,Q14,ALL
stage watdiv001 watdiv 001 "$REPS" "$SMALL" S2,L2,F3,C3,ALL
stage watdiv010 watdiv 010 "$REPS" "$SMALL" S2,L2,F3,C3,ALL
stage lubm025 lubm 025 "$REPS_BIG" "$BIG" Q1,Q9,Q14,ALL
stage lubm050 lubm 050 "$REPS_BIG" "$BIG" Q1,Q9,Q14,ALL
stage watdiv050 watdiv 050 "$REPS_BIG" "$BIG" S2,L2,F3,C3,ALL
stage watdiv100 watdiv 100 "$REPS_BIG" "$BIG" S2,L2,F3,C3,ALL
