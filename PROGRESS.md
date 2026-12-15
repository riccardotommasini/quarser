# Progress

## Current state

A Maven project (JDK 21, Jena 6.3.0, JUnit 5) with the `Engine` contract, a canonical `Result`, and `JenaBaseline` (load-then-query). `BaselineTest` verifies that the 99-triple flattened fixture loads as 99 triples and that all eight pattern-shape queries (`vvv`, `vvo`, `vpv`, `vpo`, `svv`, `svo`, `spv`, `spo`) run. No parser-pushdown engine exists.

## Next steps

- [ ] Implement one binder (`?s <p> ?o`) on top of `JsonLdTripleReader`, matching during parsing without building a graph, checked against the oracle on all eight shape queries (docs/SUBSET.md for what the reader supports).
- [ ] Add a JMH benchmark with **three** contenders on a LUBM file: Jena JSON-LD reader plus query; the streaming reader plus an in-memory graph plus query; the pushdown binder. Done when a table of times with a recorded manifest exists. This is the stop-or-continue gate.
- [ ] Compact LUBM (and WatDiv) with a context so the controlled case has a compact form; check the reader against it.
- [ ] LUBM: generate larger scales (10, 25, 50...) and measure the memory limits of the in-memory converter and materialiser. Then WatDiv.
- [ ] Add a nested (framed) JSON-LD serialisation; flat and expanded are identical for LUBM.
- [ ] Real JSON-LD, both routes (Common Crawl extraction and a natively published collection); write the query generator (profile, templates, selectivity strata, oracle validation, frozen manifest).
- [ ] Decide blank-node comparison (currently every blank node renders as `_:b`, which can hide errors).

## Blockers and open decisions

- Generator source: UBA 1.7 is GPL-2+ and kept out of this repo; its canonical source location is unverified (the copy used came from the earlier prototype).
- Which natively published collection to use for the second real route; no candidate is verified yet (docs/DATASETS.md).
- License not chosen.
- Blank-node-aware result comparison not designed.

## History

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
