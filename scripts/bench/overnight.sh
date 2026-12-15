#!/bin/bash
# Full benchmark chain: JMH at scales 1,10,25 and 50, then the minimum-heap probes.
# Usage: scripts/bench/overnight.sh [HH:MM]   (wait until that local time first; default: start now)
# Keeps the machine awake while it runs. Do not run other heavy work meanwhile: it would disturb the timings.
set -u
cd "$(dirname "$0")/../.."
export JAVA_HOME=${JAVA_HOME:-$(/usr/libexec/java_home -v 21)}
TAG=${TAG:-star}
if [ $# -ge 1 ]; then
  now=$(date +%s); target=$(date -j -f "%Y-%m-%d %H:%M:%S" "$(date +%Y-%m-%d) $1:00" +%s)
  [ "$target" -le "$now" ] && target=$((target + 86400))
  echo "waiting until $(date -r "$target")"; sleep $((target - now))
fi
exec caffeinate -i bash -c '
  date; echo "### JMH scales 1,10,25 (3 warm-up, 5 measurements)"
  scripts/bench/run.sh 1,10,25 Q1,Q9,Q14,ALL14 > bench-results/log-jmh-1-10-25-'"$TAG"'.txt 2>&1; echo "exit $?"
  date; echo "### JMH scale 50 (1 warm-up, 3 measurements; reference = streamGraph)"
  QUARSER_REFERENCE=streamGraph JMH_ARGS="-wi 1 -i 3 -jvmArgsAppend -Xmx54g" scripts/bench/run.sh 50 Q1,Q9,Q14,ALL14 > bench-results/log-jmh-50-'"$TAG"'.txt 2>&1; echo "exit $?"
  date; echo "### minimum heap, scale 25"
  for w in ALL14 Q9; do scripts/bench/min-heap.sh 25 $w; done
  date; echo ALL DONE'
