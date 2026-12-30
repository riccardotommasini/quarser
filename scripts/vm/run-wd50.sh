#!/bin/sh
# Run ON the VM inside tmux, from ~/qruster-vm. WatDiv 50: generated here with WatDiv 0.6 (not in the Quarser tree), converted with the Quarser
# RdfToJsonLd tool, "@type" moved last (scripts/types_last.py) to match the other WatDiv files; data in ./data-extra/watdiv/scale_050/jsonld.
# Same layout as run-big.sh. usage: [TAG=rust377d] [REPS=10] [GITREV=...] scripts/vm/run-wd50.sh
set -u
HERE="$(cd "$(dirname "$0")/../.." && pwd)"; cd "$HERE"
. ./env.sh; export QUARSER="${QUARSER:-$HOME/quarser}"
TAG="${TAG:-rust377d}"; REPS="${REPS:-10}"; R="$HERE/bench-results"; mkdir -p "$R"
{ date; uptime; echo "cpus: $(nproc)"; free -g | head -2; rustc --version; echo "project revision: ${GITREV:-unknown}"; echo "data: $QUARSER (read only); WatDiv 50 from ./data-extra"; echo "reps: $REPS"; } > "$R/manifest-$TAG.txt"
GATE="baseline-jsonld-store baseline-nt-bulk control-push-crate quarser-push quarser-skip quarser-push-stream quarser-skip-stream baseline-filter-store baseline-filter-store-skip-stream"
FLOORS="baseline-read-only baseline-tokenise-only baseline-expand-only baseline-parse-only"
BIGV="$FLOORS baseline-jsonld-store baseline-nt-store control-push-crate quarser-push quarser-skip quarser-push-stream quarser-skip-stream baseline-filter-store baseline-filter-store-skip-stream"
GATEQ="S2-001 L2-001 F3-001 C3-001 S1-001 L5-001 F5-001 S6-003" DATASET=watdiv scripts/agree.sh 050 $GATE > "$R/log-$TAG-gate.txt" 2>&1
touch "$R/.done-gate-$TAG"
if grep -q DIFFER "$R/log-$TAG-gate.txt"; then echo "gate failed, no timings" >> "$R/log-$TAG-gate.txt"; exit 1; fi
DATASET=watdiv python3 scripts/coldrun.py 050 "$REPS" "$R/step-$TAG-watdiv050.csv" $BIGV --workloads S2,L2,F3,C3 > "$R/log-$TAG-watdiv050.txt" 2>&1
python3 scripts/to_coldstart.py "$R/step-$TAG-watdiv050.csv" "$R/coldstart-$TAG-watdiv050.csv" "$QUARSER"; touch "$R/.done-watdiv050-$TAG"
