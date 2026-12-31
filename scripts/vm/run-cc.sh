#!/bin/sh
# Run ON the VM inside tmux, from ~/qruster-vm. Real JSON-LD (Common Crawl pages): differential test of the skipping parser against the stock
# parser into Oxigraph, per (document, query) pair, then CC_REPS timing repetitions on the pairs both accepted (stock + store, whole-document vendored
# parse with the shared context cache + store, skipping + pushdown without and with the cache). Data: ./data-extra/ccsub (the 5 datasets' documents,
# trimmed manifest, schema.org context, queries; copied from the Quarser tree, read only there). Waits for the multi-query run to finish first,
# so that two timed runs never overlap. usage: [TAG=rust377f] [WAIT_FOR=.done-watdiv100-rust377e] [CC_REPS=10] scripts/vm/run-cc.sh
set -u
HERE="$(cd "$(dirname "$0")/../.." && pwd)"; cd "$HERE"
. ./env.sh
TAG="${TAG:-rust377f}"; R="$HERE/bench-results"; mkdir -p "$R"; W="${WAIT_FOR:-.done-watdiv100-rust377e}"
while [ ! -f "$R/$W" ]; do sleep 60; done
cargo build --release > "$R/log-$TAG-build.txt" 2>&1 || exit 1   # built only now: the earlier run must keep its binary
{ date; uptime; echo "cpus: $(nproc)"; rustc --version; echo "project revision: ${GITREV:-unknown}"; echo "data: ./data-extra/ccsub; CC_REPS=${CC_REPS:-10}"; } > "$R/manifest-$TAG.txt"
D="$HERE/data-extra/ccsub"; C="$D/cc/CC-MAIN-2026-47"
for d in schema.org-registered.S.flat schema.org-registered.M.flat schema.org-registered.S.mid schema.org-registered.L.mid schema.org-registered.M.d6; do
  CC_SHARED_CTX=1 CC_REPS="${CC_REPS:-10}" ./target/release/bench cc "$C/datasets/$d.sha" "$C" "$D/ctx/schemaorg-raw.jsonld" "$D/cc/queries/$d" > "$R/cc-$TAG-$d.txt" 2>&1
done
touch "$R/.done-cc-$TAG"
