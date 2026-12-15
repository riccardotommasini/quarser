#!/bin/bash
# Run the guided tour of the library: scripts/quickstart.sh
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"; cd "$ROOT"
if [ -z "${JAVA_HOME:-}" ] && [ -x /usr/libexec/java_home ]; then export JAVA_HOME="$(/usr/libexec/java_home -v 21)"; fi
./mvnw -q -B compile dependency:build-classpath -Dmdep.outputFile=target/cp.txt >/dev/null
"${JAVA_HOME:+$JAVA_HOME/bin/}java" -cp "target/classes:$(cat target/cp.txt)" org.quarser.quickstart.Quickstart
