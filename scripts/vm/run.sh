#!/bin/sh
# Run ON the VM inside tmux, from ~/qruster-vm (needs setup.sh done and a release build). Writes into ./bench-results in the layout the
# Quarser Streamlit viewer's run-status panel reads: manifest-<TAG>.txt, log-<TAG>-<stage>.txt ("rep k/N done" lines), .done-<stage>-<TAG> markers,
# plus coldstart-<TAG>-<stage>.csv in the coldstart column layout. Point the viewer at it with QUARSER_RESULTS=$PWD/bench-results.
# usage: [TAG=rust377b] [REPS=30] [GITREV=...] scripts/vm/run.sh
set -u
HERE="$(cd "$(dirname "$0")/../.." && pwd)"; cd "$HERE"
. ./env.sh; export QUARSER="${QUARSER:-$HOME/quarser}"
TAG="${TAG:-rust377b}"; REPS="${REPS:-30}"; R="$HERE/bench-results"; mkdir -p "$R"
{ date; uptime; echo "cpus: $(nproc)"; free -g | head -2; rustc --version; echo "project revision: ${GITREV:-unknown}"; echo "data: $QUARSER (read only)"; } > "$R/manifest-$TAG.txt"
GATE="baseline-jsonld-store baseline-jsonld-bulk baseline-nt-bulk control-push-crate quarser-push quarser-skip quarser-push-stream quarser-skip-stream baseline-filter-store baseline-filter-store-skip-stream"
FLOORS="baseline-read-only baseline-tokenise-only baseline-expand-only baseline-parse-only"
ALLV="$FLOORS baseline-jsonld-store baseline-jsonld-bulk baseline-nt-store baseline-nt-bulk control-push-crate quarser-push quarser-skip quarser-push-stream quarser-skip-stream baseline-filter-store baseline-filter-store-skip-stream"
# stage 1: correctness gate (rows equal to the N-Triples oracle) before any timing
for s in 001 010; do scripts/agree.sh $s $GATE; done > "$R/log-$TAG-gate.txt" 2>&1
touch "$R/.done-gate-$TAG"
if grep -q DIFFER "$R/log-$TAG-gate.txt"; then echo "gate failed, no timings" >> "$R/log-$TAG-gate.txt"; exit 1; fi
# stage 2: timings, repetitions as the outer loop inside coldrun.py
python3 scripts/coldrun.py 001 "$REPS" "$R/step-$TAG-s001.csv" $ALLV --workloads S2,L2,F3,C3,ALL > "$R/log-$TAG-s001.txt" 2>&1
python3 scripts/to_coldstart.py "$R/step-$TAG-s001.csv" "$R/coldstart-$TAG-s001.csv" "$QUARSER"; touch "$R/.done-s001-$TAG"
python3 scripts/coldrun.py 010 "$REPS" "$R/step-$TAG-s010.csv" $ALLV --workloads S2,L2,F3,C3 > "$R/log-$TAG-s010.txt" 2>&1
python3 scripts/to_coldstart.py "$R/step-$TAG-s010.csv" "$R/coldstart-$TAG-s010.csv" "$QUARSER"; touch "$R/.done-s010-$TAG"
