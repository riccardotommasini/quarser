#!/bin/bash
# JMH comparison of the contenders. usage: scripts/bench/run.sh [scales] [workloads]
#   e.g. scripts/bench/run.sh 1,10,25 Q1,Q9,Q14,ALL14
# Results (JSON) go to bench-results/. Needs the LUBM data (scripts/lubm/*.sh) for each scale.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"; cd "$ROOT"
if [ -z "${JAVA_HOME:-}" ] && [ -x /usr/libexec/java_home ]; then export JAVA_HOME="$(/usr/libexec/java_home -v 21)"; fi
SCALES="${1:-1,10}"; WORKLOADS="${2:-Q1,Q9,Q14,ALL14}"
./mvnw -q -B test-compile dependency:build-classpath -Dmdep.outputFile=target/cp.txt >/dev/null
mkdir -p bench-results
OUT="bench-results/jmh-$(date +%Y%m%d-%H%M%S).json"
"$JAVA_HOME/bin/java" ${JVM_OPTS:-} -cp "target/test-classes:target/classes:$(cat target/cp.txt)" org.openjdk.jmh.Main \
  org.quarser.bench.PushdownBenchmark -p scale="$SCALES" -p workload="$WORKLOADS" -rf json -rff "$OUT" ${JMH_ARGS:-}
echo "results: $OUT"
