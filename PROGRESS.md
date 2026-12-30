# Progress

## Current state

New attempt (plan: `~/.claude/plans/no-we-need-to-glowing-mccarthy-of-2c57be69-c47f-44c0-acfe-ec72cbcbdc97.md`; idea: NoDB, SIGMOD 2012, applied to RDF, first on JSON-LD). **Steps 1 and 2.1 are done** (step 1: a driver (`crates/bench`) measures stock `oxjsonld` + Oxigraph on WatDiv 1 and 10, with a correctness gate and 30-repetition cold-start timings; 2.1: vendored `oxjsonld` plus a store-free single-BGP pushdown, gate passes, about as fast as parsing alone). Steps 2.2 and 3 have not started. Results: [results/step1-summary.txt](results/step1-summary.txt) and the entry below. The earlier attempts are described in [POSTMORTEM.md](POSTMORTEM.md).

## Next steps

- [x] (done) Steps 2.1, 2.2 (skipping, streaming) and 3 (filter-then-Oxigraph baseline); VM timings on WatDiv 1, 10, 100 and LUBM 1, 10, 25, 50 (`results/vm377*`).
- [ ] One shared pass for several queries over one file (the Java `ALL14` idea). Success: LUBM 1 `ALL` (14 queries) below the 945 ms of `baseline-jsonld-store`, same rows as the oracle.
- [ ] Positional map and cache, so repeated queries on one file get cheaper. Success: a measured k-query curve, not the modelled one in the viewer.
- [ ] Real JSON-LD (Common Crawl pages with a local schema.org context) to test the refusals and the late-`@type` rule outside context-free files.
- [ ] Java comparison, by trend only (user, 2026-12-30: absolute numbers across Java and Rust are not comparable): do the ratios between neighbouring variants and their change with scale point the same way in both implementations? Uses the existing Java results; no new Java runs unless needed.
- [ ] Viewer: choose dataset first, per-query speed-up table.

## Blockers and open decisions

- Decided 2026-12-23 (user), skipping policy for `quarser-skip`: (1) well-formedness is still checked, so skipped values are tokenised but not expanded; (2) `@context` is assumed to come before the data it explains, and `@type` before the properties it affects (inputs that break this are refused); (3) full JSON-LD 1.1 freedom is out of scope, so inputs outside the supported subset are refused rather than guessed.
- Nothing is committed: `git init` was run in this folder (local, no remote), no commit was made. Say when to commit; the plan wants an untouched import commit of `oxjsonld` before our changes.
- Bag versus set semantics (Oxigraph is a set) is to be decided in step 2; step 1 found no difference on these files (triple counts of the JSON-LD and N-Triples loads are equal, 103,521 and 1,092,305).

## History

### 2026-12-16 · Baseline and first implementation

- New project; Quarser repository read only (data, queries, docs). Nothing committed; no Git repository here.
- Homebrew Rust 1.85 cannot build the current Oxigraph crates (need 1.87); installed an isolated rustup (1.100.1) in `.toolchain/` with the user's approval. DuckDB 2.0.1 in `.venv/`; hyperfine 2.0.0 installed with Homebrew.
- Implemented `src/` and `scripts/`. Verified: all variants equal the oracle on scales 001 and 010; scale 025 `rs-pushdown` gives 472,750 rows with Q9 = 6,777. No blank nodes in any `.nt` (grep).
- Found: Streaming profile rejects the provided files (`@type` not first); works on `@type`-first copies (peak RSS at scale 25 ALL14 4.9 GB to 1.7 GB). Default profile buffers the document.
- Quick benchmark pass ran with load average 4–12, so timings are indicative only. Full protocol not run; scale 050 not run.

### 2026-12-22 · Rust spike, step 1: the reader

- Decisions with the user: the crate lives here (`rust/quarser-rs/`), not in the Quarser tree; start with the reader. Quarser (`~/_Code/quarser`) was read only; its dirty files were not touched. The Java sources are compiled into `.java-build/` by `scripts/build_java_oracle.sh` (JDK 21, Jena 6.3.0 from the Quarser `target/cp.txt`, `quickstart/` excluded).
- Written (about 1,700 lines of Rust, no dependencies): `json.rs` (validating pull tokenizer, zero-copy strings), `context.rs` (port of `ContextParser`, `JsonLdContext`, `ContextRegistry`), `reader.rs` (port of `JsonLdTripleReader` and `ContextPrescan`), `literal.rs`, `iri.rs`, `node.rs`. Exporters in `tools/java/org/quarser/spike/` (`TriplesDump`, `IriCorpus`) print the Java reader's triples as `Result.render` does.
- Ran (all against the Java reader as oracle, sorted triple multisets and refusal reasons): 9 fixture cases agree; 192 hand-made edge cases (every refusal in SUBSET.md, numbers, escapes, language tags, relative IRIs, ill-formed IRIs, context features), without and with a provided context, agree except two where Java crashes (ClassCastException or NPE on a malformed context) and Rust refuses cleanly; 4,500 Common Crawl documents (150 per dataset, schema.org registry, page IRI as base): 3,393 identical, 1,107 refused by both for the same reason, 0 differ; 22,000 random mutants of those documents (four seeds) plus 12,000 more in the final `difftest_reader.sh` run: all agree or are refused for the same reason, except one where Java crashes on a malformed context and Rust refuses; the IriCheckTest-style corpus of 2,420,021 strings: 0 differ. `cargo test`: 10 tests pass.
- Found while testing, all matched to Java: Jena renders datatypes as `xsd:`, `rdf:`, `rdfs:`, `owl:`, `dc:` shortforms and escapes only `\" \\ \n \t \r \f` and U+FFFD in lexical forms; it canonicalises language tags (`EN-us` gives `en-US`); `Double.toString` writes two digits (`4.9E-324`, Rust's shortest is `5E-324`); Jackson skips a BOM; an empty document is a refusal in Java.
- Known differences, deliberate: a lone UTF-16 surrogate escape (`"\ud800"`) becomes U+FFFD in Rust (Java keeps it; it cannot be an `&str`); JSON syntax errors give different messages (both are errors, not refusals); the input is read whole and checked as UTF-8 first (a streaming reader would bound memory, not done).
- Not run: query side, any timing, LUBM/WatDiv corpora, Common Crawl beyond the 150-per-dataset sample (556,431 manifest rows exist). The Java side was only run as an oracle, never timed.

### 2026-12-22 · Restart: code removed, postmortem written

- At the user's request ("start over"), wrote [POSTMORTEM.md](POSTMORTEM.md) and removed `src/`, `Cargo.toml`, `Cargo.lock`, `target/`, `rust/`, `tools/`, `scripts/` and `.java-build/`. Kept the brief, README, PROGRESS, RESULTS, `results/`, `.github/`, `env.sh`, `.toolchain/` and `.venv/`. No Git history existed, so the deletion cannot be undone.
- Trigger: the user expected `oxrdf` types throughout the pipeline, as RUST_HANDOFF.md says; the reader had been built around an own shared-string `Node` type without asking.
- Nothing was run after the removal.

### 2026-12-30 · WatDiv 50: data, check and VM timings (`results/vm377d/`)

- Data: generated here with the Quarser tree's built WatDiv 0.6 binary (output redirected to `data-extra/`, nothing written into the Quarser tree), converted with the compiled Java `RdfToJsonLd` and `OrderedNTriples` classes. The current converter writes `@type` right after `@id`, unlike the existing WatDiv files (`@type` last), so `scripts/types_last.py` moves it to the end. 5,477,432 triples, 260,985 nodes, flattened file 705 MB.
- Correctness: on the VM and locally, 8 queries, 9 variants, all AGREE with the oracle before any timing.
- Timing (VM, revision `d310364`, run `rust377d`, 10 reps, 400 runs, 0 errors, load about 1.0): speed-up of `quarser-skip-stream` over `baseline-jsonld-store` is 7.4x (L2), 7.3x (S2), 6.0x (F3), 4.0x (C3, 218,905 rows). Peak memory: store 4.5 GB; skip-stream 12 MB (L2), 47 MB (S2), 122 MB (F3), 1.7 GB (C3). `baseline-filter-store-skip-stream` is within noise of skip-stream except on C3 (1.9x only). `quarser-push-stream` 3.1 to 4.0x. Floors: read 0.49 s, tokenise 2.7 s, expand 11.1 s, parse 14.1 s.
- Reading: the trend matches scales 10 and 100 (4 to 8x on selective queries); no new effect at scale 50. Only 4 workloads timed, so no claim about all queries.
- Limits: same as before (context-free `@type`-last files; 10 reps; 8 of about 121 frozen queries checked).

### 2026-12-30 · `quarser-multi-skip-stream`: several queries in one pass (laptop)

- Added the variant in `crates/bench/src/main.rs`: queries are compiled once, the property filter of the vendored streaming parser is the union of their predicates, each parsed quad is routed (hash on the predicate) to the queries that read it, one hash join per query at the end. The first query's time carries the shared pass. Gate: AGREE with the oracle on LUBM 1 and 10 (14 queries each) and WatDiv 1 and 10 (26 and 93 queries); `# triples` is excluded as for the other skip variants.
- Laptop (M4 Max, load 1.3-3, 10 reps; WatDiv 10: 5), workload ALL = every frozen query in one process, median ms (peak MB): LUBM 1 (14 queries): `baseline-jsonld-store` 231 (168), `quarser-skip-stream` (14 passes) 796 (48), multi 199 (144). LUBM 10: 3,236 (1,962), 10,725 (567), 2,905 (1,344). WatDiv 1 (26 queries): 3,868 (122), 1,408 (664), 885 (740). WatDiv 10 (93 queries): 4,045 (1,190), 43,323 (2,948), 21,521 (14,680). Files: `results/laptop-multi-*.csv`.
- Reading: one shared pass removes the "k passes" cost (LUBM 1: 4.0x over 14 passes) and reaches the store variants at 14 queries (1.2x at LUBM 1, 1.1x at LUBM 10, inside the noise we do not claim) because the 14 LUBM queries together read almost every predicate, so there is little left to skip. With 26 queries on WatDiv 1 it is 4.4x faster than the store. With 93 queries on WatDiv 10 it is 5x slower than the store and uses 14.7 GB: the pass alone takes about 12 s and the joins 8.5 s. Cause (not profiled yet): every query keeps its own cloned (subject, object) pairs and dedup sets, so a predicate read by many queries is stored many times, and the join is the naive greedy hash join. The store builds its index once.
- Next: keep each predicate's pairs once, shared by all queries (interned terms, ids in the joins). That structure is also the cache of the NoDB design (parsed fragments reused by later queries). Not run on the VM (the VM was busy with WatDiv 50 and a timed run needs the go-ahead).

### 2026-12-30 · VM timings: LUBM 1/10/25/50 and WatDiv 100 (`results/vm377c/`, tag rust377c)

- Run on the VM (tmux `rust3`, `scripts/vm/run-big.sh`, revision a5012d6 plus the `.reps` trim), 23:00 to 17:00 the next day. Gate: AGREE for 9 variants at LUBM 1, 10, 25, 50 (all 14 queries) and at WatDiv 100 (9 queries, not all 121); 0 DIFFER. 11,050 timed runs, 0 errors, load1 0.9-1.4. LUBM 1 and 10: 30 reps; LUBM 25 and WatDiv 100: 5; LUBM 50: 3 (trimmed from 5 through `step-rust377c-lubm050.csv.reps`). Bulk-loader variants only at LUBM 1 and 10. Data: LUBM materialised ("inferred") files, Q1-Q14 each timed alone. WatDiv 50 does not exist in the data. Tables: `results/vm377c/summary-rust377c.txt` (made by `scripts/compare.py`).
- Single-query speed-up of `quarser-skip-stream` over `baseline-jsonld-store` (median wall): LUBM 1: 2.6-4.0x; LUBM 10: 2.4-4.2x; LUBM 25: Q1 5.1x, Q9 2.4x, Q14 4.8x; LUBM 50: 2.5-6.0x (Q9 and Q4 lowest, Q14 and Q11 highest); WatDiv 100: 4.0x (C3, 424k rows) to 8.1x (S2, L2). Peak memory at LUBM 50: 7.8 GB for the store against 7 MB to 1.9 GB (query dependent); WatDiv 100: 8.9 GB against 20-240 MB (3.3 GB for C3).
- Where LUBM is harder than WatDiv: queries that name many predicates or return many rows (Q4, Q7, Q8, Q9) skip less, so they sit near 2.5x and use 1-2 GB; the one-predicate-heavy ones (Q11, Q12, Q14) reach 6x with under 30 MB. At LUBM 50 `quarser-skip-stream` Q14 takes 9.1 s against the 4.5 s tokenising floor.
- `quarser-push` without skipping or streaming gives only 1.2-1.8x on LUBM and `baseline-filter-store` the same; the gain comes from streaming plus skipping.
- Break-even, measured this time: LUBM 1 workload ALL (14 queries): `baseline-jsonld-store` loads once and takes 945 ms; `quarser-skip-stream` makes 14 passes and takes 2,748 ms (0.3x). One query per file is where pushdown wins; many queries over one file lose without a positional map, a cache, or one shared pass over several queries.
- Limits: LUBM 25, 50 and WatDiv 100 have 3-5 reps (ranges in the CSVs); the WatDiv 100 gate checked 9 queries; WatDiv and LUBM are both context-free, `@type`-last files (best case for the late-`@type` rule); no Common Crawl or other real JSON-LD yet; the Java comparison on the same machine is still open.

### 2026-12-29 · VM timings with stream and filter-store variants (`results/vm377b/`, tag rust377b)

- Run on the VM (tmux `rust2`, started 08:21, finished before 14:01): gate AGREE for all 10 gated variants at both scales; 3,210 timed runs, 0 errors, load1 1.0-1.4; 30 reps; all 15 variants rerun in one session (project revision at launch: the "VM run: include stream and filter-store variants" commit).
- Medians, scale 1 / scale 10, S2 (L2/F3 equal within noise): baseline-jsonld-store 539 ms / 5.09 s (899 MB at scale 10); quarser-push 409 ms / 3.42 s; quarser-skip 207 ms / 2.10 s (301 MB); quarser-push-stream 195 ms / 1.93 s (13 MB); quarser-skip-stream 96 ms / 0.92 s (13 MB); baseline-filter-store 408 ms / 3.40 s; baseline-filter-store-skip-stream 111 ms / 0.94 s. Floors scale 10: read 120, tokenise 630, expand 2622, parse 3322 ms.
- C3 (many matches) scale 10: jsonld-store 9.06 s, filter-store 7.42 s, quarser-push 4.40 s, skip 3.78 s, push-stream 2.97 s, skip-stream 2.48 s, filter-store-skip-stream 4.97 s.
- ALL (26 queries sequentially, scale 1): jsonld-store 10.6 s, filter-store 15.6 s, quarser-push 8.1 s, skip 5.6 s, push-stream 5.7 s, skip-stream 4.4 s.
- Limits: WatDiv only, context-free form; the stream profile relies on the late-@type rule valid only for an empty context.

### 2026-12-23 · Profile, streaming profile, filter baselines (laptop, protocol)

- Profile of `quarser-skip` at scale 10 (macOS `sample`, 10 S2 passes, ~2,250 samples by top of stack): `JsonLdExpansionConverter::convert_event` 27 percent, JSON tokenising (`parse_next`, `apply_new_token`, `from_utf8`) about 26 percent, pushes on the 176-byte `JsonLdExpansionState` stack 12 percent, `to_owned_event` and event-buffer pushes 10 percent, malloc and free about 8 percent. The last two come from the default profile, which buffers every object as owned events to find a late `@context` ("even if it's at the end"), which is also where the memory goes.
- Change: use the streaming profile (it follows from the user's assumption that `@context` and `@type` come first), plus `JsonLdParser::with_late_type()` in the vendored crate: in the streaming profile `@type` may follow other keys when the active context defines no terms at all (then no type-scoped context can exist and a late `@type` expands exactly like an early one). Needed because WatDiv's expanded files put `@type` last, after the properties; the stock streaming profile rejects them. This relaxation is only safe for context-free input (the WatDiv form); anything else keeps the strict rule. New variants `quarser-push-stream`, `quarser-skip-stream`.
- Step 3 variants: `baseline-filter-store` (crate parser, keep only quads matching a pattern, Oxigraph answers) and `baseline-filter-store-skip-stream` (same filter on the parser of `quarser-skip-stream`). Gate: AGREE on both scales for the four new variants (rows only for skipping variants, the parsed count differs by design).
- Run (laptop M4 Max, load1 1.4 to 10 (others' processes), 30 reps, fresh processes, 2,160 runs, 0 errors; `results/laptop-step3-s001.csv`, `-s010.csv`), median ms and peak RSS, scale 10 (scale 1 in brackets for S2):

  | variant | S2 | C3 (47k rows) | memory S2 |
  | --- | --- | --- | --- |
  | `baseline-jsonld-store` | 1635 (140) | 2855 | 1140 MB |
  | `baseline-filter-store` | 987 (100) | 2224 | 879 MB |
  | `control-push-crate` / `quarser-push` | 988 (100) | 1180 | 878 MB |
  | `quarser-skip` | 517 (56) | 902 | 269 MB |
  | `quarser-push-stream` | 559 (60) | 752 | 13 MB |
  | `quarser-skip-stream` | 240 (29) | 571 | 13 MB |
  | `baseline-filter-store-skip-stream` | 245 (30) | 1631 | 13 MB |

- Reading: on selective queries parse is everything, so how the matches are joined does not show (`baseline-filter-store` equals `control-push-crate`, `baseline-filter-store-skip-stream` equals `quarser-skip-stream`); filtering alone saves 1.65 times over loading everything. The Rust hash join matters when many triples match: C3 `quarser-skip-stream` 571 ms against 1631 ms for the same parse into Oxigraph (2.9 times), and the whole scale 1 set (ALL, 26 queries one after the other) 1.42 s against 4.13 s (2.9 times) and 3.81 s for `baseline-jsonld-store` (2.7 times). Streaming alone is 1.8 times faster than the default profile for push (559 against 988 ms) and cuts memory from 880 MB to 13 MB; skipping adds another 2.3 times. `quarser-skip-stream` is 6.8 times faster than `baseline-jsonld-store` at scale 10 (4.8 at scale 1) with 88 times less memory. It is 1.6 times above the tokenising floor (151 ms), down from 3.3.
- Limits: WatDiv only, context-free, and the late-`@type` rule is exactly what this form needs; laptop numbers under load; the VM protocol run with the new variants is not done yet (needs the user's go-ahead). Not done: ASK and LIMIT early exit, WatDiv 100, other data (the refusals and the empty-context rule will matter there), Java comparison, positional map and cache.

### 2026-12-23 · Results viewer for the Rust runs

- The Quarser viewer (`~/quarser/scripts/viz/app.py`) loads against our folder but shows nothing from it: it charts JMH JSON and heap CSVs and only lists logs in its run-status tab. Decision (user, option B): a separate page, `scripts/viz/rust_app.py`, in the same palette idea (Quarser blues, baselines warm, control blue-grey, floors red); Quarser's viewer is not modified. Tabs: Compare (bars with min to max whiskers, speed-up table against a chosen variant), Pipeline floors, Memory, Break-even (a model from medians: store pays load once, pushdown re-reads per query), Numbers (CSV download), Running now.
- Checked with Streamlit's `AppTest` on the VM (no exceptions, tables filled), not looked at in a browser. Served on the VM at 127.0.0.1:8502 in tmux `viz-rust` (`ssh -L 8502:127.0.0.1:8502 ...`).
- Break-even from the VM medians (selective queries, scale 10): the store variants win from 2 queries per file against `quarser-push` and from 3 against `quarser-skip` (2 against `baseline-nt-store`). So single-query use is where pushdown wins; repeated queries need the positional map and cache.

### 2026-12-23 · VM timings, steps 1, 2.1 and 2.2 (`results/vm377/`)

- Run: `scripts/vm/run.sh` on `fama-384-24-512` (AMD EPYC 7443, 4 cores, 377 GB, Linux 6.8, Rust 1.100.1), tag `rust377`, project revision c32477c plus uncommitted skip work (the skip commit is `quarser-skip: property filter...`). Gate AGREE for 6 variants on both scales before any timing. 30 reps, fresh process each, warm cache, wall time from the driver clock, `/usr/bin/time -v` for RSS. 2,130 runs, 0 errors, load1 1.0 to 1.2 (our own run). Spread is wide (VM is virtualised and about 3 times slower than the M4 Max), medians below; ratios above 1.2 only.
- Median wall, selective queries (S2, L2, F3), scale 1 / scale 10, peak RSS in brackets:

  | variant | scale 1 | scale 10 |
  | --- | --- | --- |
  | `baseline-jsonld-store` | 530 ms (90 MB) | 5.1 to 5.5 s (899 MB) |
  | `baseline-nt-store` | 355 ms (38 MB) | 3.8 s (355 MB) |
  | `control-push-crate` | 413 ms (90 MB) | 3.4 s (776 MB) |
  | `quarser-push` | 405 ms (90 MB) | 3.4 s (776 MB) |
  | `quarser-skip` | 210 ms (34 MB) | 2.1 s (301 MB) |
  | floors: read / tokenise / tokenise+expand / full parse | 18 / 70 / 285 / 394 ms | 107 / 607 / 2594 / 3276 ms |

- Reading: `quarser-skip` is about 1.9 times faster than `quarser-push` at scale 1 and 1.6 times at scale 10, about 2.5 times faster than `baseline-jsonld-store` at both scales, and 1.8 times faster than `baseline-nt-store` at scale 10 (1.7 at scale 1), with 3 times less memory than `quarser-push` at scale 10. `quarser-push` equals `control-push-crate` (vendoring costs nothing). Still 3.5 times above the tokenise floor at scale 10, so about 1.5 s is spent on things other than tokenising: the per-node work (`@id` handling, key expansion, `@graph` and object states) that skipping does not yet avoid; that is the next target (star evaluation at node close, 2.3, or a cheaper key path). C3 (a larger join) keeps `quarser-skip` at 3.65 s against 4.3 s for push at scale 10, so the join/collection cost matters there.
- Not yet: Java comparison on the same machine, WatDiv 100, non-WatDiv data, streaming profile.

### 2026-12-23 · Step 2.2: `quarser-skip` (selective parsing in the vendored expansion)

- Policy decided with the user: well-formedness kept (skipped values are still tokenised by `json-event-parser`, so JSON syntax is checked everywhere; JSON-LD-level validity of skipped values, such as invalid IRIs in a skipped `@id`, is not checked: if the intended meaning of "well-formedness" was JSON-LD validity of the whole document, this needs revisiting), `@context` and `@type` before the data they affect, anything outside the supported subset refused.
- Change in `crates/oxjsonld-nodb`: `JsonLdParser::with_property_filter(iris)`; at the point where a property key has been expanded (`expansion.rs`, the final key arm) a property outside the set goes to a new `SkipLeaf` state instead of `Element`. `SkipLeaf` accepts scalars, arrays of scalars and value or reference objects (`@id`, `@value`, `@language`, `@direction`, `@index`, `@type` only next to `@value`) and fails with the new error code `NodbRefused` on anything else (nested nodes, `@list`, `@set`, `@graph`, a node reference carrying `@type`, nested arrays), because such a value could hide triples the query wants. Properties with a container mapping, reverse, or `@json` type are never skipped. Keywords are never skipped. `bench` variant `quarser-skip` builds the filter from the query's predicates.
- Gate: AGREE with the oracle on scale 1 (26 queries) and scale 10 (93 queries); `scripts/agree.sh` compares rows only for skipping variants because the parsed-triple count (25,740 at scale 10 for the S2 query against 1,092,305) differs by design. Also fixed: `agree.sh` fed the JSON-LD file to the N-Triples variants.
- Indicative laptop timing (3 queries per process, not the protocol, load about 4): S2 at scale 10 about 500 ms per query and 315 MB peak against about 960 ms and 850 MB for `quarser-push` and 1.75 s and 1.19 GB for `baseline-jsonld-store`. The protocol numbers (30 fresh processes, VM) are running, see the entry above; this entry is to be completed with them.
- Not done: ASK and LIMIT early exit; star evaluation at node close (2.3); the streaming profile (memory); data other than WatDiv, where the refusals will matter more.

### 2026-12-23 · Pipeline floors, driver clock, VM setup

- Vendored `oxjsonld-nodb` got one instrumentation method, `JsonLdParser::count_stage(reader, stage)` (stage 1 = tokenise only, 2 = tokenise + expand, no quads). New baseline variants `baseline-read-only`, `baseline-tokenise-only`, `baseline-expand-only` (stage costs are cumulative). `scripts/coldrun.py` now also writes `wall_pc_s` (its own clock, sub-ms), runs on Linux (GNU `time -v`), and prints `rep k/N done`.
- Run (laptop, M4 Max, load1 4 to 5.5, 30 reps, 0 errors, `results/floors-s001.csv`, `floors-s010.csv`), median ms, scale 1 / scale 10: read 4.8 / 9.7; tokenise 17.5 / 151 (cumulative); tokenise + expand 71 / 715 (peak RSS 61 MB / 582 MB, tokenising alone streams in 3 MB); full parse (`baseline-parse-only`) 93 / 947; `quarser-push` 94 / 962.
- Reading: at scale 10 tokenising is 16 percent of the parse, expansion about 60 percent, quads and the rest about 25 percent. With well-formedness kept (decided), the floor for any skipping variant is the tokenise line (151 ms) plus whatever expansion the query needs, so `quarser-skip` can in principle approach 5 to 6 times below the 947 ms parse and about 10 times below `baseline-jsonld-store` (1.75 s); this is an upper bound, not a result. The expansion layer is also where the memory goes (default profile buffers the document).
- VM `fama-384-24-512` (4 cores, 377 GB, AMD EPYC 7443): reachable at 192.168.112.202, load 0 when checked. Rust 1.100.1 installed in `~/qruster-vm/.toolchain` by `scripts/vm/setup.sh` (isolated, nothing system-wide), project synced with rsync (no `.git` there), release build OK. With the user's go-ahead, `scripts/vm/run.sh` was started in tmux session `rust1`: correctness gate on both scales, then 30-rep timings of all variants (scale 1: S2, L2, F3, C3, ALL; scale 10: S2, L2, F3, C3). Output goes to `~/qruster-vm/bench-results/` in the layout of the Quarser viewer (manifest, `log-rust377-*.txt` with rep lines, `.done-*` markers, `coldstart-rust377-*.csv` in the coldstart column layout). Not mixed into `~/quarser/bench-results`: a new tag there would become the viewer's "newest" series and hide the Java VM series. The viewer reads JMH JSON and heap CSVs for its charts, so only its run-status panel shows these runs until a loader for the coldstart CSV is added (not done).

### 2026-12-23 · Variant naming

- Decision (user): our solutions are *quarser variants* (`quarser-*`), systems that exist to study one aspect are *baseline variants* (`baseline-*`). Renamed in code, scripts, results and docs: `push-jsonld` to `quarser-push`, `push-stock` to `control-push-crate`, the five step 1 variants got the `baseline-` prefix. A later correction the same day: a baseline is something to beat, a control something to match, so `baseline-push-crate` became `control-push-crate`; the oracle `baseline-nt-store` is both a baseline for time and the reference for rows. Variants table in [README.md](README.md). Re-checked: gate AGREE on scale 1 for `quarser-push`, `control-push-crate`, `baseline-jsonld-store`, `baseline-jsonld-bulk`; no timings re-run.

### 2026-12-23 · Step 2.1: vendored parser, store-free pushdown

- Vendored `oxjsonld 0.2.8` unchanged as `crates/oxjsonld-nodb` (commit 227d4a2, `src/` diff-identical to the crates.io source). New `crates/bench/src/pushdown.rs`: `spargebra` compiles one-BGP SELECTs, quads are routed by predicate, matched (s,o) pairs kept (deduplicated), hash join at the end. Variants `quarser-push` (vendored) and `control-push-crate`. Refuses everything but plain single-BGP SELECT (ASK/LIMIT early exit not done).
- Decisions: graph is a set, solutions a bag (as Oxigraph); default graph only; query blank nodes are non-projected variables.
- Run: gate `scripts/agree.sh` AGREE with the N-Triples oracle on scale 1 (26 queries, `quarser-push` and `control-push-crate`) and scale 10 (93 queries, `quarser-push` only). Timings: 480 runs, 0 errors, laptop, load1 about 2, 30 reps (`results/step2-1-s00*.csv`, S2/L2/F3/C3).
- Result, median wall: scale 1 90 ms (C3 100) vs `baseline-jsonld-store` 140 ms and `baseline-nt-store` 100; scale 10 about 960 ms (C3 1145) vs 1.75 s and 1.36 s; peak RSS 94 MB / 0.85 GB vs 123 MB / 1.19 GB. Vendored and stock parser are indistinguishable. The pushdown costs the same as `baseline-parse-only` (93 ms, 988 ms): the join is negligible, so only parsing is left to cut. Gain over `baseline-jsonld-store` is 1.55x (scale 1) and 1.8x (scale 10), the ceiling predicted from step 1.
- Limits: wall time has 10 ms resolution; WatDiv only; each query is its own pass over the file. Next: step 2.2 (skip values of predicates not in the query).

### 2026-12-22 · Step 1: off-the-shelf Rust libraries on WatDiv 1 and 10

- Built `crates/bench` (oxjsonld 0.2.8, oxigraph 0.5.14 without RocksDB, oxttl 0.2.6, oxrdf 0.3.6; isolated Rust 1.100.1 from `env.sh`, because all of them need 1.87). Variants: `baseline-parse-only` (oxjsonld into a counter), `baseline-jsonld-store` and `baseline-nt-store` (sequential inserts into the in-memory store), `baseline-jsonld-bulk` and `baseline-nt-bulk` (Oxigraph's bulk loader, committed). `bench select` freezes queries; `scripts/agree.sh` is the correctness gate; `scripts/coldrun.py` is the timing driver; `scripts/summarise.py` the summary.
- Queries: first 3 non-empty candidates per template at each scale from `data/watdiv/candidates` (read only), after the oracle (Oxigraph over `dataset_docorder.nt`) ran them; skipped duplicates (the `IL-3-*` templates have no constants, so all 100 candidates are the same text) and queries with more than 100,000 rows. Frozen in `queries/watdiv/s001` (26 queries) and `s010` (93), with `manifest.tsv`. A first version without the caps froze queries of up to 18 million rows and was thrown away before anything was timed. Java's selection kept 9 templates at scale 1 by a different rule; not compared further.
- **Gate (run before any timing):** on both scales every frozen query gives the same sorted rows from the JSON-LD path as from the N-Triples oracle (26 and 93 queries), and the triple counts agree (103,521 and 1,092,305). Both loaders (sequential and bulk) pass.
- **Timings:** 30 repetitions as the outer loop, a fresh process per measurement (`/usr/bin/time -l`), release build with LTO, Apple M4 Max laptop, file cache warm, 1,140 runs, 0 errors. Single-query workloads: `S2`, `L2`, `F3`, `C3` (the first frozen query of each template); scale 1 also `ALL` (all 26). Scale 10 has no `ALL` (93 queries per run would take hours, and it is not the cold-start regime). Medians (ranges in `results/step1-s0*.csv` and the summary file), selective query:

  | scale | variant | wall | peak RSS | load (parse and insert) | parse only |
  |---|---|---|---|---|---|
  | 1 (13 MB, 103,521 triples) | `baseline-jsonld-store` | 140 ms | 123 MB | 129 ms | 93 ms (`baseline-parse-only`, 94 MB) |
  | 1 | `baseline-nt-store` | 100 ms | 49 MB | 89 ms | |
  | 10 (140 MB, 1.09M triples) | `baseline-jsonld-store` | 1.75 s | 1.19 GB | 1.55 s | 0.99 s (`baseline-parse-only`, 0.81 GB) |
  | 10 | `baseline-nt-store` | 1.36 s | 0.44 GB | 1.17 s | |

  `baseline-jsonld-bulk` and `baseline-nt-bulk` are within noise of the sequential loaders in time (the in-memory store gains little) and use more memory (1.40 GB and 0.78 GB at scale 10). For a selective query the query itself takes 0.1 to 0.4 ms; `C3` adds about 110 ms at scale 1 and 1.2 s at scale 10 of engine time; at scale 1 the heavy `IL-*` queries (up to 1.5 s each) dominate `ALL` (3.9 s) in every variant.
- Reading: the cost is the load, and in the load the JSON-LD parse is about 60 to 70 percent (93 of 129 ms; 0.99 of 1.55 s), insertion the rest. JSON-LD costs 1.3 times the N-Triples load in time and 2.7 times in peak memory (the default profile buffers the whole document: `baseline-parse-only` alone peaks at about 6 times the file size). So a pushdown that builds no store can at most remove the insertion share and the memory, about 1.8 times faster than `baseline-jsonld-store` at scale 10, unless the parse itself is also cut by skipping (step 2.2). That is the number to beat.
- Limits: the load average during the runs was 3 to 17 (median 2.9 at scale 1, 4.4 at scale 10), so absolute times are indicative; the ranges are wide for that reason. Wall time from `/usr/bin/time` has 10 ms resolution, so the in-process times (`load_ms`, `inproc_ms` in the CSVs) are the exact ones. WatDiv's JSON-LD here is pretty-printed expanded form without a context, which is a best case for skipping; it does not represent real pages. No comparison with the Java numbers was made. Only the default JSON-LD profile was used (the Streaming profile needs `@type` first and was not tried).
