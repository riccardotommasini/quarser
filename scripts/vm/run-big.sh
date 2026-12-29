#!/bin/sh
# Run ON the VM inside tmux, from ~/qruster-vm. LUBM (materialised "inferred" files, scales 1, 10, 25, 50) and WatDiv 100.
# Same layout as run.sh (manifest, log-*, .done-* markers, step-*.csv, coldstart-*.csv in ./bench-results). WatDiv 50 does not exist in the data.
# Deviations from the 30-repetition protocol, on purpose: scales 25, 50 (LUBM) and 100 (WatDiv) use REPS_BIG repetitions (default 5) and
# leave out the two bulk-loader variants (they never beat the plain store variants at the scales already measured); WatDiv 100 has no ALL workload and its gate checks 9 queries, not all 121 (one pass per query is long). C3 at scale 100 has 423,916 rows (above the 100,000 cap used elsewhere; kept on purpose as the bulk query).
# usage: [TAG=rust377c] [REPS=30] [REPS_BIG=5] [GITREV=...] scripts/vm/run-big.sh
set -u
HERE="$(cd "$(dirname "$0")/../.." && pwd)"; cd "$HERE"
. ./env.sh; export QUARSER="${QUARSER:-$HOME/quarser}"
TAG="${TAG:-rust377c}"; REPS="${REPS:-30}"; REPS_BIG="${REPS_BIG:-5}"; R="$HERE/bench-results"; mkdir -p "$R"
{ date; uptime; echo "cpus: $(nproc)"; free -g | head -2; rustc --version; echo "project revision: ${GITREV:-unknown}"; echo "data: $QUARSER (read only)"; echo "reps: $REPS (small scales), $REPS_BIG (lubm 25, 50; watdiv 100)"; } > "$R/manifest-$TAG.txt"
GATE="baseline-jsonld-store baseline-nt-bulk control-push-crate quarser-push quarser-skip quarser-push-stream quarser-skip-stream baseline-filter-store baseline-filter-store-skip-stream"
FLOORS="baseline-read-only baseline-tokenise-only baseline-expand-only baseline-parse-only"
MAIN="baseline-jsonld-store baseline-nt-store control-push-crate quarser-push quarser-skip quarser-push-stream quarser-skip-stream baseline-filter-store baseline-filter-store-skip-stream"
ALLV="$FLOORS baseline-jsonld-bulk baseline-nt-bulk $MAIN"
BIGV="$FLOORS $MAIN"
# stage 1: correctness gate against the N-Triples oracle, before any timing
GATES="${GATES:-lubm001 lubm010 lubm025 lubm050 watdiv100}"   # which scales to gate (a restart can skip the ones already checked)
{ for g in $GATES; do case "$g" in
    lubm*) DATASET=lubm scripts/agree.sh "${g#lubm}" $GATE;;
    watdiv100) GATEQ="S2-001 L2-001 F3-001 C3-001 C1-001 S1-001 L5-001 F5-001 S6-001" DATASET=watdiv scripts/agree.sh 100 $GATE;;
  esac; done; } > "$R/log-$TAG-gate${GATELOG:-}.txt" 2>&1
touch "$R/.done-gate-$TAG"
if grep -q DIFFER "$R"/log-$TAG-gate*.txt; then echo "gate failed, no timings" >> "$R/log-$TAG-gate${GATELOG:-}.txt"; exit 1; fi
# stage 2: timings (repetitions are the outer loop inside coldrun.py)
stage() { # name dataset scale reps variants workloads
  n="$1"; ds="$2"; sc="$3"; rp="$4"; vs="$5"; wl="$6"
  DATASET=$ds python3 scripts/coldrun.py $sc "$rp" "$R/step-$TAG-$n.csv" $vs --workloads $wl > "$R/log-$TAG-$n.txt" 2>&1
  python3 scripts/to_coldstart.py "$R/step-$TAG-$n.csv" "$R/coldstart-$TAG-$n.csv" "$QUARSER"; touch "$R/.done-$n-$TAG"
}
stage lubm001 lubm 001 "$REPS" "$ALLV" Q1,Q2,Q3,Q4,Q5,Q6,Q7,Q8,Q9,Q10,Q11,Q12,Q13,Q14,ALL
stage lubm010 lubm 010 "$REPS" "$ALLV" Q1,Q2,Q3,Q4,Q5,Q6,Q7,Q8,Q9,Q10,Q11,Q12,Q13,Q14
stage lubm025 lubm 025 "$REPS_BIG" "$BIGV" Q1,Q2,Q3,Q4,Q5,Q6,Q7,Q8,Q9,Q10,Q11,Q12,Q13,Q14
stage lubm050 lubm 050 "$REPS_BIG" "$BIGV" Q1,Q2,Q3,Q4,Q5,Q6,Q7,Q8,Q9,Q10,Q11,Q12,Q13,Q14
stage watdiv100 watdiv 100 "$REPS_BIG" "$BIGV" S2,L2,F3,C3
