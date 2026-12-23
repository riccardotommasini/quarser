# Rust spike: handoff

For the agent that builds the Rust prototype. Read this first, then `README.md`, `PROGRESS.md`, `docs/SUBSET.md` and `docs/BENCHMARKS.md`. The Java code is the reference implementation and the oracle. Do not change it, except to add a golden-output exporter if you need one (say so in your report).

## Why this exists

Quarser answers SPARQL BGP queries while it parses JSON-LD, without building a graph. The Java experiments show:

- Steady state, fast reader, scale 25: pushdown (`pushNone`) is a median 2.8x faster than our own reader loading into a Jena graph (`streamGraph`), 17.9x faster than Jena's JSON-LD path, with lower memory.
- Cold start is where it loses: one run is about 860-980 ms against about 140 ms for an empty JVM, and one Jena node costs about 131 ms of start-up. That time is JVM and Jena initialisation, not the engine. The project's priority is cold start (an agent's small query over small, short-lived documents).
- Class-data sharing is a partial fix (laptop: about 220 ms to about 115 ms). Removing the JVM and Jena from the path is the larger lever.

The spike answers one question: **does a Rust implementation of the same subset remove the cold-start cost without losing steady-state throughput?** The result decides whether Rust becomes the main line. Be ready for either answer, and report it plainly.

## Scope of the spike

Build a small crate (suggested `rust/quarser-rs/`, on its own branch or worktree, `feature/rust-spike`) that does exactly this, and no more:

1. **Reader** for the subset in `docs/SUBSET.md`: a streaming JSON-LD reader that emits triples to a sink, without a document tree. Same supported and refused constructs. A refused construct must be an error that names it, as in Java (`UnsupportedJsonLdException`).
2. **Context handling**: a provided context, an inline first-member context, and a registry of contexts by URL (schema.org) with the late-context prescan. Relative `@id` resolved against a base (RFC 3986 section 5.2), as `PushdownEngine.withBase` does.
3. **BGP queries**: read the same `.sparql` files (SELECT with a BGP, ASK, and LIMIT, nothing else; `QueryCompiler` refuses DISTINCT, OPTIONAL, FILTER, UNION, OFFSET, ORDER BY, GROUP BY, VALUES and property paths, and Rust must refuse the same). Use an existing SPARQL parser crate for parsing, then compile the BGP to matchers before the document is read. Do not write a SPARQL parser.
4. **Evaluation**: retention NONE (`pushNone`) and the star evaluation at node close (`pushStar`, `Subjects.UNIQUE`). MATCHED and ALL are out of scope for the spike. ASK and LIMIT stop the parse early.
5. **CLI**: `quarser-rs --query Q.sparql [--query ...] [--context-registry FILE] [--base IRI] DOC.jsonld`, printing one solution per line in the same canonical form as `Result.row` (see below), sorted.

Out of scope: a store, updates, FILTER, OPTIONAL, UNION, property paths, a server, bindings to other languages.

Use existing crates where they exist (I believe `oxrdf`, `spargebra` and `oxjsonld` are the relevant ones; check their current state before depending on them). **`oxjsonld` and Oxigraph are also baselines.** Write our own reader for the subset, and use their parser only as a comparison, so the measurement is of our design.

## What to read in the Java code

| What | Where |
|---|---|
| Subset and refusals | `docs/SUBSET.md`, `parse/JsonLdTripleReader.java`, `jsonld/*` |
| Query compilation and matching | `engine/QueryCompiler.java`, `bind/PatternMatcher.java`, `bind/StarMatcher.java`, `bind/BindingJoin.java`, `bind/TripleRouter.java` |
| Driver, retention, early exit | `engine/PushdownEngine.java`, `engine/Retention.java`, `engine/Subjects.java`, `parse/StopParsing.java` |
| IRI well-formedness | `jsonld/Iris.java`, `src/test/java/org/quarser/IriCheckTest.java` |
| Result rendering | `Result.java` (`row`, `render`) |
| Contenders | `contenders/Contenders.java` |

## Semantics that are easy to get wrong

- **Bag, not set.** The reader emits a triple once per statement. Jena holds it once. The pushdown engine counts per statement. Check `PROGRESS.md` for the decision and keep it identical.
- **Numbers.** An integral value below 1e21 is `xsd:integer` (also when written `1.0` or `1e3`); anything else is `xsd:double` in canonical form (`1.75E0`). The doubles are where output differs by the last digit; the known Common Crawl case is a Jena difference, not ours.
- **Ill-formed IRIs are dropped, not refused**: the triple is not emitted (see `docs/SUBSET.md`, "IRIs"). The exact rule is `Iris.isWellFormed`. Port the decisions, then test your port against `IriCheckTest`'s corpus (2 million generated strings, mutations of seed IRIs).
- **Blank nodes** render as `_:b` in results. Labels are not preserved across parsers.
- **Key order**: `@id` may come after the properties it describes; `rdf:type` triples are emitted when the node closes.
- **Type coercion** by context (`@type: @id`, `@vocab`, datatypes) and the default language: see the context section of `docs/SUBSET.md`.

## Correctness: differential testing

Do this before any timing. A fast wrong answer is worth nothing.

1. **Golden outputs from the Java oracle.** Produce, for each (document, query) pair, the Java `pushNone` answer. `org.quarser.tools.RunQueries` only prints solution counts from the Jena baseline, so it is not enough. Add the smallest exporter that prints `Result.rows()` one per line, and report it. The exact string rendering of terms comes from `Result.render` (Jena `Node.toString`), so derive it from the Java output and do not guess.
2. **Compare** the Rust rows with the golden rows as sorted multisets.
3. Corpora, in this order:
   - the fixtures in `src/test/resources` (`expanded-small.jsonld`, `compact-*.jsonld`, `bind-small.jsonld`, `star-repeated-subject.jsonld`, and `queries/`);
   - LUBM(1) slices in `data/sets/lubm-s001` with `queries/lubm-s001` and the Q1..Q14 workloads (`Workloads.java` defines them);
   - WatDiv(1) with its templates;
   - Common Crawl: `queries/cc/<dataset>/*.sparql` over the documents listed in `data/cc/CC-MAIN-2026-47/datasets/<dataset>.sha` (documents at `docs/<first two hex>/<sha>.jsonld`, schema.org context at `data/ctx/schemaorg-raw.jsonld`, page IRI in `manifest.jsonl`). `ClusterContendersTest` and `ClusterQueryTest.inline/pageUrls` show how Java sets up each document. Java refuses about 2.4% of query-document pairs; Rust must refuse the same ones, or accept strictly more with correct answers.
4. Report agreement counts per corpus: agree, differ (with the first few differences), refused by Java only, refused by Rust only.

Data under `data/` is local and may be absent on a fresh checkout. Say which corpora you could run.

## Performance: what to measure

Only after correctness. Same protocol as the Java experiments (`docs/BENCHMARKS.md`, `scripts/bench/coldstart.py`), so the numbers are comparable.

1. **Cold start**: a fresh process reads one small document and answers one to three queries once. Wall time and peak RSS from outside (`/usr/bin/time`), 30 repetitions, repetitions as the outer loop, an `error` column for failures. Reference points from Java on the same machine: an empty JVM about 140 ms, Quarser about 860-980 ms (slow reader; a re-run on the fixed reader is in `bench-results/coldstart-vm377f*.csv` when finished). Workloads: `Q1`, `Q9`, `Q9-ASK`, `Q9-L1`, `ALL5`, `ALL14` over the four documents in `coldstart.py`'s `DEFAULT_DOCS`.
2. **Steady state**: throughput over larger inputs (LUBM scale 10 and 25, `Q1`, `Q9`, `ALL14`), with the reader into a null sink as well, to separate the reader from the matcher. Report triples per second and MB/s.
3. **Baselines in Rust** (so the comparison is not Rust against Java): Oxigraph load-then-query, and `oxjsonld` into a null sink. Java numbers go beside them as context only.
4. **Parse-only**: our reader to a counting sink against Java's reader, Jena's reader and `oxjsonld` to counting sinks on the same files. This isolates "the subset is faster to parse" from "pushdown is faster to query", which the Java results confound.

Timing rules: release build, a warm file cache stated explicitly, no other load on the machine, report the machine. **The VM is shared and needs the user's go-ahead for timed runs**; do laptop work freely, but do not start a timed run on the VM without being asked, and use a fresh directory there. State every number's fork or repetition count and spread. Ratios under about 1.2x are within the between-JVM noise seen in Java; do not claim them.

## Decision criteria (write the verdict in your report)

- **Go**: cold start under about 50 ms for the cold workloads, and steady-state throughput at least on par with the Java `pushNone` on the same machine, with identical answers on all corpora.
- **No-go on language**: steady-state throughput clearly below Java, or cold start not much better than the JVM with class-data sharing. Then say what dominates instead.
- **Partial**: say which workloads and why.

Also report: lines of code, which crates were used, which constructs were hard, and what you would cut or add if this became the main line.

## Constraints

- Do not push to any remote, and do not commit unless asked. Leave a reviewable diff.
- Leave alone the uncommitted work of another session: `scripts/cc/*`, `.editorconfig`, `src/main/java/org/quarser/quickstart/Quickstart.java`, and the worktree `../quarser-viz`.
- Downloaded data is untrusted: each download in its own empty directory, never run from inside it.
- Do not send project or personal details to outside services; fetching public crates and documentation is fine.
- No LUBM scales above 100.
- Update `PROGRESS.md` with a dated entry for substantive work (the project rule in `AGENTS.md`), and add a README note for the crate. Distinguish what you ran from what you only read.

## Deliverables

1. The crate, building with `cargo build --release` and testing with `cargo test`, with the differential test runnable from one command.
2. `docs/RUST_SPIKE.md`: the agreement table, the timing tables with protocol and spread, the verdict against the criteria, the semantics you had to decide, and open issues.
3. A `PROGRESS.md` entry.
4. A short list of Java behaviours that look like bugs or that the spec leaves unclear. Do not fix them in Java.
