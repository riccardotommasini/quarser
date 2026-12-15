# Progress

## Current state

A Maven project (JDK 21, Jena 6.3.0, JUnit 5) with the `Engine` contract, a canonical `Result`, and `JenaBaseline` (load-then-query). `BaselineTest` verifies that the 99-triple flattened fixture loads as 99 triples and that all eight pattern-shape queries (`vvv`, `vvo`, `vpv`, `vpo`, `svv`, `svo`, `spv`, `spo`) run. No parser-pushdown engine exists.

## Next steps

- [ ] Baselines for VLDB/ISWC, in the order listed in [docs/BENCHMARKS.md](docs/BENCHMARKS.md#baselines-still-to-add-venue-review-2026-12-15): `StreamRDF` with early stop, a hand-coded matcher, `rdflib` cold start, then DuckDB (VLDB) or SPARQL Anything (ISWC). Success: each contender returns Jena's rows on LUBM(1) before it is timed.
- [ ] Run `rdf4j` in JMH (scales 1/10/25, then the heap probe); it is not in `scripts/bench/min-heap.sh` yet.
- [ ] Agentic regime, remaining after ASK/LIMIT (see [docs/MOTIVATION.md](docs/MOTIVATION.md)): cold-start single-shot benchmark on 1 KB-1 MB documents with 1-3 queries; query-count axis N = 1..14 for the break-even. Success: a measured latency and memory table in that regime, with early-exit bytes avoided.
- [ ] Joins, narrowed by the 2026-12-15 profile: (1) done, see the star entry below: JMH `pushStar` runs still to do (scales 1/10/25/50, plus the heap probe); (2) an incremental join only for bounded queries (exact early exit). A general symmetric hash join is not planned: it saves no memory and no asymptotic time. Success: a measured gain over the batch join on Q9 and the 14-query pass, with identical results.
- [ ] Turn the informal three-way timing into a real benchmark: JMH, LUBM scales above 1, memory measured, recorded manifest, the workload axis (N = 1, 5, 14 queries) and the break-even N against load-once. This is the stop-or-continue gate; the first informal signal is positive.
- [ ] Compact LUBM (and WatDiv) with a context so the controlled case has a compact form; check the reader against it.
- [ ] LUBM: generate larger scales (10, 25, 50...) and measure the memory limits of the in-memory converter and materialiser. Then WatDiv.
- [ ] Add a nested (framed) JSON-LD serialisation; flat and expanded are identical for LUBM. This is the first step of the query-friendly profile idea ([docs/PROFILE-IDEA.md](docs/PROFILE-IDEA.md)). Success: LUBM emitted with `@id` first, one description per subject, and Jena-isomorphic.
- [ ] Profile idea, later: draft the numbered shape rules and an ablation of each guarantee (and of header or node skipping) against the best streaming reader on plain JSON-LD. Success: a measured per-guarantee gain, deciding profile versus new syntax.
- [ ] Real JSON-LD, both routes (Common Crawl extraction and a natively published collection); write the query generator (profile, templates, selectivity strata, oracle validation, frozen manifest).
- [ ] Decide blank-node comparison (currently every blank node renders as `_:b`, which can hide errors).

## Blockers and open decisions

- Generator source: UBA 1.7 is GPL-2+ and kept out of this repo; its canonical source location is unverified (the copy used came from the earlier prototype).
- Which natively published collection to use for the second real route; no candidate is verified yet (docs/DATASETS.md).
- License not chosen.
- Blank-node-aware result comparison not designed.

## History

### 2026-12-15 · Quickstart updated for early exit and unique subjects

- `Quickstart` now has eight sections: new 6 (ASK and LIMIT stop the parse: 4 of 13 triples seen; an unbounded query does not stop) and new 7 (`Subjects.UNIQUE_CHECKED` gives the same star result; on a document that describes a subject twice it refuses, while plain `UNIQUE` returns 0 rows where the default engine returns 1); refusals moved to 8. README tour text and output block regenerated from a real run; `QuickstartTest` asserts the new lines.
- `./mvnw -B test`: passes (surefire reports total 228 tests, 0 failures, 0 errors, 0 skipped; the count may include reports from earlier runs).
- Limit: the early-exit numbers come from a 13-triple document, so they show the mechanism, not a speedup; measured gains are in the benchmark entries.

### 2026-12-15 · Idea noted: query-friendly JSON-LD profile

- Maintainer idea: a framing-based JSON-LD profile, possibly becoming a specification, that makes pushdown reads faster. Written up in [docs/PROFILE-IDEA.md](docs/PROFILE-IDEA.md): candidate guarantees, skip structure, spec shape, open questions.
- Nothing implemented or measured. Grounded only in reading `JsonLdTripleReader` (pending buffer, deferred rdf:type, key cache) and the existing timings in this file. The recalled W3C streaming note is unverified.
- Next: nested serialiser, then the ablation (see Next steps).

### 2026-12-15 · StreamRDF contenders (ntGraph, ntFilter)

- Added `StreamRdfContender` and the contenders `ntGraph` (RIOT N-Triples parser, checking off, into a graph, then Jena) and `ntFilter` (a `StreamRDF` that keeps only triples matching a query pattern, indexed by predicate, then Jena on the small graph). Both read `dataset.nt` beside the JSON-LD file. No early stop yet.
- `StreamRdfContenderTest` (2, ran, not skipped): both return Jena's rows for LUBM(1) Q1-Q14; the filter keeps some but not all triples for Q1, Q14 and ALL14.
- Short JMH (`bench-results/jmh-20261215-180853.json`, plus `jmh-20261215-181314.json` for one cell; LUBM(1) materialised, 1 fork, 2 warm-up + 3 measured iterations of 2 s, wide error bars), ms/op for Q1 / Q9 / Q14 / ALL14: ntGraph 142 / 151 / 144 / 177; ntFilter 103 / 121 / 104 / 166; streamGraph 65 / 73 / 67 / 100; pushMatched 25 / 44 / 28 / 104; pushNone 24 / 33 / 25 / 69.
- Reading: Jena's N-Triples parser is about twice as slow as our JSON-LD reader into a graph (142 vs 65), so the format is not the source of our speed. The stock prefilter helps (ntFilter is 1.1-1.4x faster than ntGraph) but stays 4x or more behind `pushMatched`, which keeps the same triples. The reader, not the filtering, is the difference.
- Incident: in the first run `pushMatched` Q1 failed with `ClassNotFoundException: org.quarser.engine.Retention`, and I reran that cell alone. Another process committed to this repository and changed files while I worked (commits e3c2607 and 0a298d7 appeared; my `docs/BENCHMARKS.md` edit was committed inside e3c2607). I did not find out what removed the class file. Treat the first run's numbers as valid for the cells that completed.

### 2026-12-15 · RDF4J contender and baseline plan

- Added `rdf4j` to `Contenders.NAMES` and `PushdownBenchmark` (`Rdf4jContender`: Rio JSON-LD into a MemoryStore, RDF4J SPARQL). RDF4J is a test-scope dependency, version 5.3.3: 6.1.0 compiled to class version 69 (Java 25) and failed on JDK 21.
- `Rdf4jContenderTest`: RDF4J rows equal Jena's for LUBM(1) Q1-Q14 (ran, not skipped). `./mvnw -B verify`: 226 tests, 0 failures, 0 skipped.
- Short JMH (`bench-results/jmh-20261215-175545.json`; LUBM(1) materialised, 1 fork, 2 warm-up + 3 measured iterations of 2 s, so wide error bars): ms/op for Q1 / Q9 / Q14 / ALL14. jena 390 / 406 / 408 / 455; rdf4j 238 / 250 / 241 / 272; streamGraph 72 / 80 / 72 / 100; pushNone 24 / 32 / 25 / 69. The setup agreement check passed. Not run: scales above 1, RDF4J heap probe.
- Not changed: `scripts/bench/min-heap.sh`. The queued `overnight.sh` run (waiting for 23:00) will include `rdf4j` through `NAMES`, so it will take longer.
- Recorded the baseline review for VLDB/ISWC in docs/BENCHMARKS.md. The list is from my judgement; tool versions and JSON-LD support were not checked.
### 2026-12-15 · Quickstart

- Added `org.quarser.quickstart.Quickstart` (six sections: evaluate while parsing, the three retention modes, several queries in one pass, a compact document with a provided context, agreement with Jena, what is refused), its data under `src/main/resources/quickstart/`, `scripts/quickstart.sh`, and a README section with the tour's real output.
- API addition: `PushdownEngine.evaluate/evaluateAll` accept an `InputStream`; the `Path` variants delegate to them.
- The reader's message for an unsupported keyword now names it ("keyword @list is not supported") instead of printing the bare key.
- `QuickstartTest` runs the tour and asserts its key lines, so it cannot silently go stale. `./mvnw -B verify`: 125 tests, 0 failures, 0 skipped. `ArchitectureTest` lists the `quickstart` package with the same allowance as `tools`.

### 2026-12-15 · All retention modes tested

- Added `PushdownModesTest` (17 tests): every retention mode (`NONE`, `MATCHED`, `ALL`) against every query set. For each mode and query R equals Jena's. Graph G: `NONE` is empty; `ALL` is isomorphic to Jena's parse; `MATCHED` is sufficient (Jena run on G alone returns R) and, where the data has no blank nodes and no repeated variable, **exactly** the triples matching some pattern, computed independently with Jena's own `Graph.find` on each pattern. Query sets: the 25 small-fixture queries singly and all together in one pass; LUBM Q1–Q14 singly and all 14 in one pass; five queries on a compact document with a provided context. Also: `MATCHED` of the 14 queries together equals the union of `MATCHED` of each; for Q1, Q9, Q14 the graph sizes order as `NONE` (0) < `MATCHED` < `ALL`.
- Mutation check that the tests can fail (each break reverted from git afterwards): `MATCHED` keeping nothing, 8 failures; the router reporting only the last matcher as matched, 5 failures; no row de-duplication, 15 failures.
- Full run `./mvnw -B verify`: 124 tests, 0 failures, 0 skipped.
- Limits: the exact `MATCHED` check does not model a variable repeated inside one pattern (an assertion refuses to run it), and the small-fixture exact check is skipped for graphs with blank nodes, so those cases rely on the sufficiency check only. Only LUBM scale 1 and the small fixtures were used.

### 2026-12-15 · Pushdown engine with retention

- Added `bind` (VarTable, CompiledPattern, PatternMatcher, TripleRouter, BindingJoin, Relation) and `engine` (PushdownEngine, QueryCompiler, Retention, UnsupportedQueryException); design in docs/ARCHITECTURE.md. `Retention` is a parameter: `NONE`, `MATCHED`, `ALL`. Parsing J for Q yields `Output(graph G, result R)`; `evaluateAll` serves several queries in one pass. `Result` now owns row rendering, so the baseline and the engine cannot format differently.
- Supported queries: a plain SELECT over a BGP. OPTIONAL, FILTER, UNION, DISTINCT, LIMIT, ORDER BY, GROUP BY, VALUES, property paths, ASK, empty patterns all throw (11 tested).
- Tests: 107, 0 failures, 0 skipped (`./mvnw -B verify`). `PushdownEngineTest` (60): 25 queries on a small committed fixture covering all eight shapes, repeated variables, a statement stated twice, literals, joins, a cycle, a cross product, duplicate-keeping projection, an unbound projected variable, a ground pattern; each result equals Jena's exactly and is the same under all three retentions. LUBM Q1–Q14 each equal Jena's on the materialised scale 1 data, and all 14 in one pass equal the separate runs. Retention: `NONE` leaves G empty, `ALL` is isomorphic to Jena's parse, `MATCHED` is a strict subgraph from which Jena returns the same R. Compact document with a provided context matches Jena.
- A test bug, not an engine bug: comparing the `MATCHED` and `ALL` graphs by triple identity failed on anonymous blank nodes, which differ between two parses; ground triples are compared instead.
- **Informal timing, not a benchmark** (one warm JVM, no JMH, LUBM scale 1 materialised, 22 MB, median of 5 runs after 2 warm-ups). A = Jena reader + Jena query; B = our streaming reader into a graph + Jena query (the fair contender for a pushdown claim); C = pushdown, retention NONE. Q1: 481 / 71 / 24 ms. Q9: 471 / 78 / 35 ms. Q14: 454 / 73 / 26 ms. Q1–Q14 in one pass: 559 / 111 / 73 ms. `MATCHED` and `ALL` cost about as much as B (e.g. 105 and 119 ms for the 14 queries), so keeping the graph removes most of the gain.
- Reading: pushdown beats stream-plus-graph by about 1.5x (14 queries) to 3x (single queries) here, and most of the 6 to 20x gap to Jena is the leaner reader. The gain shrinks as more queries share the pass, because the matching work grows while the graph cost does not. Caveats: one small scale, one dataset, JIT and GC noise, the queries run on a materialised graph, and the break-even number of queries against load-once is not yet measured (14 queries in one pass is still 1.5x ahead).
- Not done: JMH benchmark, larger scales, in-parse join, WatDiv, real data.

### 2026-12-15 · Context support and layering

- Decisions from the maintainer: keep the code modular; the `@context` is either at the start or the end of the document, and may be assumed to be provided.
- Split into layers (docs/ARCHITECTURE.md): `jsonld` (context model and parser, `Literals`, exception) below `parse` (reader, `TripleSink`). `ArchitectureTest` enforces the dependency direction.
- Context handling (docs/SUBSET.md): a provided context is used for the whole document; an inline context (start or end) is checked for equality, not used; with no context provided, a first-position inline context is adopted and a later one is rejected. Subset: terms, prefixes, `@vocab`, default `@language`, `@id`/`@vocab`/datatype coercion, null terms; everything else throws, with a test per rejection.
- Tests: 47, 0 failures, 0 skipped (`./mvnw -B verify`, JDK 21). New: Jena as oracle on a compact fixture in four forms (context last, first, absent-and-provided), on the earlier prototype's compact fixture, plus `ContextParserTest` (8) and `ArchitectureTest`.
- One earlier assertion (an inline `@context` is rejected) became obsolete by design and was replaced by two cases that must still be rejected: a scoped context inside a node, and a context after content with none provided.
- Informal re-timing after the refactor (same caveats as before, single JVM): reader to no-op about 21 to 29 ms (was about 18), into a graph about 63 to 69 ms (was about 60). Within noise for this method, but a small cost from the per-key cache is possible; settle it with JMH.
- Not done: compact LUBM data, binder, benchmark.

### 2026-12-15 · Streaming triple reader

- Added `org.quarser.parse.JsonLdTripleReader` (Jackson streaming, `TripleSink` callback), `UnsupportedJsonLdException`, and docs/SUBSET.md. Supported subset: absolute IRIs, no `@context`, nested nodes, `@id` in any key order (buffered only when it comes late), native and typed literals. Everything else throws.
- `JsonLdTripleReaderTest` (5 tests, 0 failures, 0 skipped): streamed graph isomorphic to Jena's JSON-LD reader on a hand-written fixture and on LUBM scale 1, raw (100,573 triples) and materialised (137,961). Rejection of unsupported constructs is tested.
- Bugs found by the oracle: (1) I assumed `1.0` and `1e3` are doubles; Jena/JSON-LD make an integral number below 1e21 an `xsd:integer`; fixed. (2) `@language` on a numeric `@value` was accepted; now rejected.
- Informal timing, **not a benchmark** (one JVM, six warm runs, 22 MB materialised LUBM scale 1, no JMH): streaming reader to a no-op sink about 18 ms; streaming reader into a Jena graph about 60 ms; Jena's JSON-LD reader into a graph about 400 ms. Caveat: Jena's reader performs full JSON-LD processing (context, expansion) that this subset skips, so it is not like for like.
- **Consequence for the research design:** most of the apparent gap to Jena comes from a leaner reader, not from pushing the query down. The gain from skipping graph construction is the roughly 60 versus 18 ms step. A fair claim about pushdown must compare against the streaming reader plus a graph, not only against Jena, hence the three contenders in the next steps.
- Not done: binder, benchmark.

### 2026-12-15 · LUBM inference materialised

- Decision (a): materialise inference. Fetched the canonical univ-bench ontology (SHA-256 in docs/DATASETS.md). Jena's OWL micro reasoner failed on restriction-defined classes (Q6=5,916, Q9=103, Q12=0, Q13=1), so `Materialise` uses an explicit rule set.
- Scale 1 materialised: +37,388 inferred triples. Q1–Q14 = 4, 0, 6, 34, 719, 7790, 67, 7790, 208, 4, 224, 15, 1, 5916. Q9 and Q13 cross-checked independently on raw data with explicit leaf types (208, 1). The rest match the published LUBM(1) counts as recalled, not verified against a source.
- `LubmScale1Test` locks the counts. `./mvnw -B verify` (JDK 21): 25 tests, 0 failures, 0 skipped. Not done: larger scales, memory limits, timing.

### 2026-12-15 · LUBM scale 1

- Built UBA 1.7 from source (`scripts/lubm/build-generator.sh`, source copied from the earlier prototype's `allan-benchmark/uba1.7/src`, not the prebuilt jars) and generated 1 university, seed 0, stock univ-bench namespace: 15 RDF/XML files, 100,573 triples.
- `RdfToJsonLd` writes N-Triples and a flattened JSON-LD file (18.2 MB). `RoundtripTest` (ran, not skipped): JSON-LD graph isomorphic to N-Triples. `mvn test`: 11 tests, 0 failures.
- Expanded and flat output are byte-identical for LUBM (no blank nodes); only one is kept.
- Q1–Q14 on the Jena baseline: 4, 0, 6, then zeros, 5916 for Q14 (full table in docs/DATASETS.md). Cause: most queries need inference. No scales above 1 generated; no timing is a benchmark (single cold run, includes load).

### 2026-12-15 · Build tooling and dataset decisions

- Replaced the pinned x86 JDK 13 `JAVA_HOME` in the user's `~/.zshrc` with `$(/usr/libexec/java_home -v 21)`. Verified in a fresh `zsh -ic` shell: Temurin 21.0.10, Maven 3.9.9. Shells opened earlier still hold the old value until restarted.
- Added maven-enforcer (JDK 21+, Maven 3.9+) and the Maven wrapper (`./mvnw`, Maven 3.9.9). `./mvnw -B verify` with JDK 21: both enforcer rules passed, 10 tests, 0 failures, BUILD SUCCESS.
- Decisions: LUBM is the controlled case with its own Q1–Q14; both real-data routes are required; benchmark queries for real data are generated, not hand-written. Plan in docs/DATASETS.md. No dataset downloaded and no generator written yet.

### 2026-12-15 · Baseline

- Created the project from the lessons in docs/LESSONS.md. Fixture and eight queries were copied from the earlier prototype's test resources.
- Ran `mvn -q test` with Temurin JDK 21 (arm64): 10 tests, 0 failures, 0 errors (surefire report). Not run: any benchmark, any parser-pushdown code (none exists).
- The default `java` on the machine is an x86 JDK 13 that fails to start; JDK 21 must be selected through `JAVA_HOME`.
- Git initialised locally with `origin` set to the upstream URL. Nothing committed or pushed.

### 2026-12-15 · First real benchmark (LUBM 1/10/25/50, materialised)

- JMH 1.37, single machine, JDK 21. Scales 1/10/25: 3 warm-up + 5 measured iterations. Scale 50: 1 warm-up + 3 measured, agreement reference = `streamGraph` (not Jena), `-Xmx54g`. Raw: `bench-results/jmh-*.json`, `minheap-*.csv`; figures: `plots/out/`.
- Versus Jena load-then-query: Quarser(none) is about 17x faster at scale 1, 19x at 10, 18x at 25, 23x at 50 (Q1). Most of this gap is a leaner reader, not pushdown.
- Versus the fair contender (stream+graph, same reader): Q1/Q14 2.5-3.2x, Q9 about 2x, Q1-Q14 in one pass only 1.05-1.3x. Ratios are flat across scale (no super-linear gain).
- Retention: `matched` is near `none` for selective queries (Q1, Q14) but costs more for Q9 and ALL14; `all` is about equal to stream+graph.
- Minimum heap at scale 25 (ALL14 / Q9): jena 6g/6g, streamGraph 2g/1g, pushNone 1g/512m, pushMatched 2g/512m, pushAll 2g/2g. Probe granularity is coarse (powers of two).
- Limits: scale 50 has wide error bars (3 iterations, some +-100%); scale 50 not compared with Jena's answer; one machine; materialised data only; flattened JSON-LD only; heap probe is one run per heap size.
- Reading: the idea holds for few queries per pass (2-3x over a same-reader graph, 2-4x less memory); with 14 queries in one pass the gain nearly vanishes, so the in-parse join and shared patterns are the next lever.

### 2026-12-15 · Motivation recorded

- Owner framing: agents write small queries over short-lived data; querying it directly is appealing. Written to `docs/MOTIVATION.md`. The VLDB keynote reference is the owner's report and is unverified.
- Decision: include `ASK` and `LIMIT` (early exit) in scope; prioritise the cold-start agentic workload and Common Crawl route ahead of WatDiv. Not yet implemented.

### 2026-12-15 · ASK and LIMIT with early exit

- Added `ASK` and `SELECT ... LIMIT k` (`QueryCompiler`), a limit-aware join (`BindingJoin.join(relations, limit)`), a binding-change counter in `TripleRouter`, `StopParsing`, and per-query completion checks in `PushdownEngine`. `Output`/`MultiOutput` now report `stoppedEarly` and `triplesSeen`. `JenaBaseline` answers `ASK`. Design in `docs/ARCHITECTURE.md`.
- Checks run: full suite 164 tests, 0 failures, 0 skipped (37 new in `PushdownEarlyExitTest`: ASK equals Jena in all retention modes; LIMIT row count and subset property; early exit asserted; LUBM(1) Q1-Q14 as ASK and with several limits). One mutation (accept a join result with fewer than `limit` solutions) failed 19 tests, so the tests do bite.
- First signal, LUBM(1) materialised, `LIMIT 1`, retention NONE (a single test run, not a benchmark): Q14 parsed 747 of 137,961 triples (0.54%), Q9 10,447 (7.6%), Q6 17 (0.01%). Document order helps here (LUBM lists one entity's triples together); this is a best case and the cold-start benchmark must measure time, not triples.
- Limits: OFFSET, DISTINCT and ORDER BY refused; early exit needs every query in the pass bounded; G is partial after an early stop. A no-witness `ASK` reads the whole document.
- Next: join during parsing (user's order), then the cold-start benchmark.

### 2026-12-15 · Where the time goes (profile before joins)

- Method: one JVM, LUBM scale 10 materialised (277 MB, about 1.4M triples), retention NONE, best of 7 runs, phases timed separately (reader with a no-op sink; plus matching; plus join and projection). Scratch harness, not committed. Allocation from the thread allocation counter. One machine; not a JMH result.
- Reader alone: 239-249 ms and 530 MB allocated, whatever the query. Q1: total 279 ms (match 29, join 10). Q14: 295 (match 33, join 13). Q9: 426 (match 107, join 70; join alone 39). Q1-Q14 in one pass (44 patterns): 875 (reader 244, match 371, join 260).
- So the reader is about 85% of a selective query and 28% of the 14-query pass. A join can only help the rest.
- Matched rows retained: Q1 24,023 (4 solutions), Q9 461,307 (2,540 solutions), Q14 75,547, 14-query pass 2,358,702 (186,577 solutions). Nearly all retained rows never join.
- Estimate of subject-local star pruning (rows that survive a semi-join among patterns sharing a subject variable, computed after the parse, not implemented): Q1 24,023 to 8; Q9 461,307 to 219,842 (48% kept); Q14 unchanged; 14-query pass 2,358,702 to 1,270,793 (54% kept). Upper bound on the saving, before the cost of tracking a node's state.
- Reading: a streaming join cannot prune across subjects, so a general symmetric hash join keeps the same state plus indexes. Node-local star evaluation is the one join idea with measured potential (memory and allocation, mainly Q1, Q9, multi-query). It needs unique subjects (flattened JSON-LD) to be correct. The reader floor suggests reader speed is a separate lever.
- Limits: the pruning figures are an offline computation; the time gain is unmeasured until it is built.

### 2026-12-15 · Star evaluation at node close

- Built `Subjects {ANY, UNIQUE, UNIQUE_CHECKED}` (`engine/Subjects`), `bind/StarMatcher`, `TripleMatcher`/`RelationSource` interfaces, `TripleSink.endNode`, router `endNode`. Reader calls `endNode` after a node's triples and types, never for a bare `{"@id": ...}` reference (a self-reference once closed its own node early; found by `bind-small.jsonld`). Design in `docs/ARCHITECTURE.md`. Added a `pushStar` contender to the JMH harness and heap probe (not yet run; not in the plots).
- Checks run: full suite 225 tests, 0 failures, 0 skipped (61 in `PushdownStarTest`: 12 star shapes in all retention modes, all earlier queries on unique data, LUBM(1) Q1-Q14 and the 14-query pass under `UNIQUE_CHECKED`, ASK and LIMIT with stars, a document with a repeated subject that checked mode refuses and trusted mode gets wrong). A mutation that ignores shared-variable consistency inside a star failed 2 tests. A second mutation (dropping the empty-slot check) passes, correctly: it is redundant.
- Informal measurements, one JVM, LUBM 10 and 25, retention NONE, not JMH. Time (best of 9): Q1 289 ms in both modes; Q9 429 to 365 ms; 14-query pass 856 to 755 ms. `UNIQUE_CHECKED` is as slow as batch or slower (the closed set). Allocation did not fall (14-query pass 1133 to 1260 MB: per-node scratch costs what the saved rows cost). Smallest heap that completes at scale 25 (power-of-two-ish steps): Q1 32m in both; Q9 384m to 128m; 14-query pass 1g to 384m.
- Reading: the gain is memory, about 3x lower for multi-pattern queries, plus 12-15% time where several patterns share a subject; nothing for Q1 or single-pattern Q14 where the reader dominates. Not a time win in general. Next: JMH with `pushStar` to confirm, then decide whether per-node allocation can be cut (reuse scratch) before the cold-start benchmark.
- Limits: unique-subjects assumption; the checked mode defeats the memory saving; figures are informal.

### 2026-12-15 · Real-data sources read; reader coverage on wild-json-ld

- Read the Web Data Commons Oct 2024 "how to get the data" page and the `rdmpage/wild-json-ld` repo (commit b218946). WDC embedded JSON-LD is N-Quads only (751 GB, 7,462 files), so Route 1 still means extracting from Common Crawl. Details in `docs/BENCHMARK-SETS.md`.
- Executed (scratch harness, not committed): our reader on the 26 `.json` files of wild-json-ld with no context supplied: 4 accepted, 22 refused (12 remote `@context`, 6 undefined terms, 2 scoped contexts, 1 `@base`, 1 `@container`). Parsed output not compared with Jena yet. No licence found for the repo: local use only.
- Finding: real documents depend on remote contexts, mainly schema.org. Next: obtain the schema.org context (provided locally, not fetched at parse time), check which of its term definitions exceed the supported subset, and re-run this coverage table with it supplied. Success: coverage count with the context supplied, and Jena-equal results on every accepted file.

### 2026-12-15 · schema.org context fits the supported subset

- Fetched `https://schema.org/docs/jsonldcontext.jsonld` (210,636 bytes, local copy in `data/ctx/`, provenance in `data/ctx/SOURCE.md`). Analysis: 3,103 entries: `@vocab`, 5 prefixes and 3,027 term definitions that use only `@id`, plus 76 prefix strings. No `@container`, no `@type` coercion in this served version.
- Executed: `ContextParser.load` parses it in 207 ms (cold, scratch harness) and resolves `name`, `author`, `datePublished`, `url`, `sameAs` and `Person` as expected. So the blocker for the 12 wild-json-ld files with a remote schema.org context is not the context content but that a remote `@context` URL is refused outright. Needed: a registry mapping context URLs (`http://schema.org`, `https://schema.org/`, ...) to local files.
- Not checked: whether this served version equals what `Jena` resolves for the same URLs (matters for Jena-equal results); the licence of the context file. A change to `ContextParser` is pending and is held back until after the overnight benchmark.

### 2026-12-15 · Note: concurrent activity on the benchmark machine and tree

- Observed at 18:10 local: uncommitted changes in the main tree that this session did not make (`pom.xml` adds RDF4J test dependencies; `Contenders.java` and `PushdownBenchmark.java` modified; new `Rdf4jContender.java` and `docs/PROFILE-IDEA.md`), two JMH result files created at 17:55 (`jmh-20261215-175545.json`) and 18:08 (`jmh-20261215-180853.json`, empty when seen), and a JMH process running at about 276% CPU for `jena|rdf4j|pushStar|pushAll`. The user confirmed more baselines are being built for tonight.
- Problem 1, timing contamination: the Common Crawl extraction agent ran between about 17:58 and 18:10 (niced, at most 3 workers, plus about 27 GB of downloads), overlapping the run that wrote the 17:55 file. Treat that file's timings as unreliable. Maven builds in the worktree `../quarser-ctx` also ran niced while another JMH process was active.
- Problem 2, unrecorded tree state: the overnight chain (`scripts/bench/overnight.sh`, waiting for 23:00) compiles whatever the working tree holds at that moment, including those uncommitted changes. Results must record the commit and the uncommitted diff, or the tree must be committed first.
- Rules from now on: no other work during a timed run; record `uptime`, running Java processes and `git status` at the start of each run; commit (or stash on purpose) before a run; discard timings taken while anything else was active. Not done: adding these checks to `overnight.sh` (it is being waited on by a running shell, so it was not edited).
