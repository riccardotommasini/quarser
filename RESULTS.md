# Results (quick pass, 2026-12-16)

**Not the full protocol.** `results/results-quick.csv` has 3 fresh-process runs per configuration (wall and peak RSS from `/usr/bin/time -l`), at scales 001, 010 and 025. The machine was busy (load average 4–12 at the start of configurations, a video call running; see `results/manifest-quick.txt`), so the protocol's "load below 2" condition was not met. Wall times are indicative only; peak RSS is much less sensitive to load. The hyperfine pass (`scripts/bench.py full`) was not run, and scale 050 was not run. All 72 configurations ran without failure.

## Correctness
`scripts/test_all.sh` passes on scales 001 and 010: `rs-store`, `rs-pushdown`, `rs-filter`, `duck-load` and `duck-direct` all equal the oracle (Oxigraph over the `.nt`) on Q1–Q14 as multisets of rows. Not re-run through the test at scale 025, but row counts of every variant in the benchmark equal the oracle's, and the oracle matches the Java anchors (Q9 = 6,777; Q1–Q14 sum = 472,750).

## Scale 25 (median of 3; MB = peak RSS)
| Workload | rs-pushdown | rs-pushdown-stream* | rs-store | rs-filter | duck-load | duck-direct |
| --- | --- | --- | --- | --- | --- | --- |
| Q1 | 5.0 s / 3303 | 2.9 s / 32 | 8.4 s / 5247 | 5.0 s / 3356 | 1.1 s / 1886 | 10.2 s / 2907 |
| Q9 | 6.6 s / 3632 | 4.4 s / 675 | 8.8 s / 5619 | 6.2 s / 3848 | 1.1 s / 1987 | 10.7 s / 3343 |
| Q14 | 5.0 s / 3313 | 3.0 s / 70 | 8.5 s / 5604 | 5.2 s / 3416 | 1.1 s / 1936 | 10.3 s / 2743 |
| ALL14 | 11.3 s / 4996 | 9.5 s / 1746 | 9.8 s / 5538 | 8.4 s / 5002 | 1.3 s / 1990 | 83.6 s / 4004 |

\* Input rewritten with `@type` first (`scripts/typefirst.py`, not counted in the time) because the Streaming profile rejects the original files. Times are for the Rust process only. DuckDB `duck-load` times include a Python start-up; `duck-direct` re-reads the file for each of the 14 queries in ALL14 (no multi-query pass).

## What this says, and does not say
- With `oxjsonld`'s default profile, pushdown saves little memory: the parser buffers the document (about 3.3 GB for a 725 MB file on a single query), and `rs-filter` is no better. Only the Streaming profile on `@type`-first input delivers the memory claim (32–675 MB for single queries, 1.7 GB for ALL14, where Q6/Q14 produce about 460k rows held as owned `Term`s).
- `rs-pushdown` is faster than `rs-store` on single queries (5.0 vs 8.4 s at scale 25) but not on ALL14 (11.3 vs 9.8 s). Timings are noisy.
- DuckDB `duck-load` was the fastest in every row (1.1–1.3 s at scale 25). The Rust variants parse JSON-LD on one thread, whereas `duck-load` reads N-Triples with DuckDB's parallel CSV reader, so the inputs are not equivalent. That is a caveat on the comparison, not evidence that the idea fails. A fair comparison needs `duck-load` fed from JSON-LD, which was not done.
- `duck-direct` works for all 14 queries but is the slowest (83.6 s ALL14).
- Compared with the Java figures: not comparable (different harness, noisy machine); not attempted.

## Open questions (section 6 of the brief)
1. Streaming: yes, but only if `@type` is the first key (or right after `@context`). All provided flattened and dept files fail with "@type must be the first key of an object". Default profile buffers everything.
2. Remote contexts: via `ReaderJsonLdParser::with_load_document_callback(url, options)`, which returns document bytes, so a URL-to-local-context registry plugs in. Not tested.
3. Per-node boundary event: none in the public API (an iterator of quads), so star evaluation is not feasible without forking `oxjsonld`.
4. `duck-direct`: all 14 queries expressible, as one CTE per pattern over `read_json` + `UNNEST`; a user would probably write it with a triple view instead. Variable predicates would not fit this layout.

## Other caveats
- Oxigraph's bulk loader is multi-threaded; `rs-store` and `rs-filter` benefit.
- `rs-pushdown` keeps owned `Term` rows (no interning), which inflates memory for large relations.
- Versions: see `results/manifest-quick.txt` (rustc 1.100.1, oxjsonld 0.2.8, oxigraph 0.5.14, spargebra 0.4.9, DuckDB 2.0.1).
