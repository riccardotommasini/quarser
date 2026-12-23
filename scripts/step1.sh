#!/bin/sh
# Step 1 timing, sequential (never two timed runs at once). Scale 1: all workloads; scale 10: single-query workloads only.
HERE="$(cd "$(dirname "$0")/.." && pwd)"; cd "$HERE"
python3 scripts/coldrun.py 001 "${REPS:-30}" results/step1-s001.csv
python3 scripts/coldrun.py 010 "${REPS:-30}" results/step1-s010.csv --workloads S2,L2,F3,C3
