#!/bin/bash
# Smallest heap each contender needs. usage: scripts/bench/min-heap.sh <scale> <workload>
# Prints a table and writes bench-results/minheap-s<scale>-<workload>.csv.
set -uo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"; cd "$ROOT"
if [ -z "${JAVA_HOME:-}" ] && [ -x /usr/libexec/java_home ]; then export JAVA_HOME="$(/usr/libexec/java_home -v 21)"; fi
SCALE="${1:?scale}"; WORKLOAD="${2:?workload}"
CP="target/test-classes:target/classes:$(cat target/cp.txt)"
mkdir -p bench-results
CSV="bench-results/minheap-s${SCALE}-${WORKLOAD}.csv"
echo "scale,workload,contender,xmx_mb,ms" > "$CSV"
printf "%-12s %s\n" contender "smallest -Xmx that succeeds (time of that run)"
for c in jena streamGraph pushNone pushStar pushMatched pushAll; do
  found="none up to 48g"
  for h in 64m 128m 256m 512m 1g 2g 3g 4g 6g 8g 12g 16g 24g 32g 48g; do
    # a run that thrashes near its limit is cut off after 15 minutes and counts as a failure
    if out=$(perl -e 'alarm shift; exec @ARGV' 900 "$JAVA_HOME/bin/java" -Xmx$h -XX:+ExitOnOutOfMemoryError -cp "$CP" org.quarser.bench.MemoryProbe "$c" "$SCALE" "$WORKLOAD" 2>/dev/null); then
      found="$h  ($out)"
      case "$h" in *g) mb=$(( ${h%g} * 1024 ));; *m) mb=${h%m};; esac
      echo "$SCALE,$WORKLOAD,$c,$mb,$(echo "$out" | sed -E 's/ok ([0-9]+) ms.*/\1/')" >> "$CSV"
      break
    fi
  done
  printf "%-12s %s\n" "$c" "$found"
done
echo "csv: $CSV"
