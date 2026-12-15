# Benchmarks

What is measured, how, and how to reproduce it. Results and their interpretation are in PROGRESS.md and in
the figures (plots/README.md).

## Question

Does evaluating a query while parsing (Quarser) beat answering the same query the usual way, and does it
need less memory? "The usual way" has two forms, because a faster reader would otherwise be mistaken for a
gain from pushdown.

## Contenders

They live in the library, package `org.quarser.contenders` (`Contenders.run(name, file, queries)`), so any program can compare them. The LUBM workloads and data paths are test-side (`org.quarser.bench.Workloads`). RDF4J is an optional Maven dependency: add it yourself to use the `rdf4j` contender.

All answer the same queries from the same JSON-LD file, parse time included, and return a `Result`.

| name | what it does |
|---|---|
| `jena` | Jena's JSON-LD reader builds a graph, Jena executes the queries. What a user gets by default. |
| `streamGraph` | Our streaming reader builds a graph, Jena executes the queries. Isolates the effect of pushdown from the effect of a leaner reader (it skips Jena's full JSON-LD processing). |
| `rdf4j` | RDF4J 5.3.3: Rio's JSON-LD parser into an in-memory store (no inference), RDF4J's SPARQL engine. A second stock engine, so a result is not specific to Jena. Rows are converted to Jena nodes and rendered by `Result`, so they compare equal. Test-scope dependency only (6.x needs Java 25). |
| `ntGraph` | The same triples, in the same order, as N-Triples (`dataset_docorder.nt`, written by `scripts/bench/ordered-nt.sh`; 5% larger than the JSON-LD), parsed by Jena RIOT (checking off) into a graph, then Jena executes the queries. Separates the format and Jena's N-Triples parser from pushdown. |
| `ntFilter` | As `ntGraph`, but a `StreamRDF` keeps only triples that match some pattern of some query (patterns indexed by predicate), then Jena executes the queries on that graph. The stock streaming prefilter. Both `nt*` contenders stop early for bounded queries (ASK, LIMIT) by re-running Jena on the graph so far at checkpoints that grow by 1.25x. Workloads take a suffix: `Q9-L1`, `Q9-ASK`, `ALL14-L5`. |
| `pushNone` | Quarser, retention `NONE`: matches during parsing, keeps only the bindings. |
| `pushStar` | As `pushNone`, plus `Subjects.UNIQUE`: patterns sharing a subject variable are joined when the node ends. Valid on flattened data only (each subject once). |
| `pushMatched` | Quarser, retention `MATCHED`: also keeps the triples that matched some pattern. |
| `pushAll` | Quarser, retention `ALL`: also keeps the whole graph. |

## Workloads and data

- Queries: LUBM Q1 (selective), Q9 (3-way join), Q14 (one bulk pattern), and `ALL14`: Q1–Q14 evaluated in one pass over the document.
- Data: LUBM generated with UBA 1.7 (seed 0), RDFS/OWL entailments **materialised** (`Materialise`), flattened JSON-LD without a context. Scales 1, 10, 25, 50 universities (100 k, 1.3 M, 3.3 M, 6.7 M base triples; 138 k, 1.7 M, 4.5 M, 9.1 M after materialisation). Every result must say it ran on the materialised data.

## Method

- JMH 1.37, average time per operation, one fork per benchmark and parameter combination. Scales 1, 10, 25: 3 warm-up and 5 measurement iterations of at least 1 s; scale 50: 1 warm-up and 3 measurements (each Jena operation is tens of seconds).
- Before timing anything, setup checks that every contender returns exactly the same results as the reference (Jena; at scale 50, if Jena's reader does not fit, `QUARSER_REFERENCE=streamGraph`: our reader with Jena's query engine). A fast wrong answer cannot be measured.
- Fork heap 24 GB (54 GB at scale 50) so that no contender is limited by it in the timing runs; memory is measured separately.
- Error bars are JMH's 99.9% confidence interval.
- Memory: `scripts/bench/min-heap.sh` runs each contender once per `-Xmx` in 64 MB … 48 GB (ascending) in a fresh JVM and reports the smallest that succeeds. A run is cut off after 15 minutes, which counts as a failure. This is a coarse measure (one run, powers of two), not a peak-heap profile.

## Reproduce

```bash
scripts/lubm/generate.sh 25 && scripts/lubm/convert.sh 25 && scripts/lubm/materialise.sh 25   # per scale; QUARSER_XMX=48g for 50
scripts/bench/run.sh 1,10,25 Q1,Q9,Q14,ALL14        # -> bench-results/jmh-*.json
scripts/bench/min-heap.sh 25 ALL14                  # -> bench-results/minheap-s25-ALL14.csv
python3 plots/make_plots.py --jmh 'bench-results/jmh-*.json' --minheap 'bench-results/minheap-*.csv'
```

## Threats to validity

- One dataset family (LUBM), synthetic, with a regular structure and no blank nodes; real JSON-LD (docs/DATASETS.md) is not yet measured.
- Materialised data: larger than the raw data, and every engine answers without reasoning.
- Jena's reader does full JSON-LD processing (contexts, expansion) that Quarser's does not; `streamGraph` is the fair comparison for pushdown.
- The joins happen after parsing. Joining during parsing is not implemented.
- Single machine (see the manifest in PROGRESS.md), one JVM, warm file cache, results rendered to strings by every contender.
- The queries are fixed and few; the break-even number of queries against a load-once baseline has not been measured beyond 1 and 14.

## Baselines still to add (venue review, 2026-12-15)

Not built; tool versions and JSON-LD support unchecked. In priority order.

1. Split the stock contenders' cost (parse, graph insertion, repeated checks) to see why they are about 5x slower than `pushNone` for the same triples.
2. A hand-coded matcher for Q1, Q9, Q14: the lower bound a generic pushdown engine should approach.
3. Python `rdflib` and a generic JSON route, in the cold-start regime (1 KB-1 MB, 1-3 queries). This is what an agent would use.
4. A fast native store such as Oxigraph (check JSON-LD support).
5. VLDB: DuckDB `read_json` with hand-translated SQL, `jq --stream`, SQLite JSON1 (not SPARQL: say so); larger scales and WatDiv.
6. ISWC: SPARQL Anything, an RML engine (RMLMapper, RMLStreamer or morph-kgc) then SPARQL; real data with contexts. RSP engines are optional.
