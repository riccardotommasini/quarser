# quarser-rs (qruster)

Rust experiments for **Quarser**: answering a SPARQL basic graph pattern while a JSON-LD file is read, instead of loading it into a store first. The idea comes from NoDB (Alagiannis et al., SIGMOD 2012: query raw files in situ with selective tokenizing and parsing, a positional map and caching), applied to RDF, first on JSON-LD, later to property graphs. The Java reference implementation is the sibling project `~/_Code/quarser` (read only from here).

Status and next steps: [PROGRESS.md](PROGRESS.md). Earlier attempts, removed: [POSTMORTEM.md](POSTMORTEM.md). Original brief: [RUST_HANDOFF.md](RUST_HANDOFF.md) (Java-oriented; the current plan supersedes its scope).

## Layout

| Path | What |
| --- | --- |
| `crates/bench` | driver: `bench VARIANT DATA [--rows] [Q.sparql...]` (variants `baseline-parse-only`, `baseline-jsonld-store`, `baseline-nt-store`, `baseline-jsonld-bulk`, `baseline-nt-bulk`) and `bench select` (freezes queries) |
| `queries/watdiv/s001`, `s010` | frozen WatDiv queries with `manifest.tsv` (template, candidate, rows) |
| `scripts/agree.sh` | correctness gate: JSON-LD path equals the N-Triples oracle on every frozen query |
| `scripts/coldrun.py`, `step1.sh`, `summarise.py` | cold-start timing (fresh process, 30 repetitions as outer loop), and its summary |
| `scripts/viz/rust_app.py` | Streamlit viewer for these results in the look of the Quarser viewer (tabs: Compare, Pipeline floors, Memory, Break-even, Numbers, Running now); `QRUSTER_RESULTS=<folder> streamlit run scripts/viz/rust_app.py` (a folder with `step-*.csv`, e.g. `results/vm377`); needs streamlit, pandas, altair (not in `.venv`; the VM's `~/venv-viz` has them) |
| `results/` | `step1-s001.csv`, `step1-s010.csv`, `step1-summary.txt`; the first attempt's `results-quick.csv` and `RESULTS.md` are old and indicative only |
| `env.sh`, `.toolchain/`, `.venv/` | isolated Rust 1.100.1 (the Oxigraph crates need 1.87; Homebrew has 1.85) and DuckDB; regenerable |

## Variants

Every system the driver can run is a *variant*, named `<kind>-<what>`. There are three kinds:

- **quarser** (`quarser-*`): one of our solutions, the thing being built.
- **baseline** (`baseline-*`): a system we should **beat**, on time or memory.
- **control** (`control-*`): a system we should **match**, either on rows (correctness) or on time (to show a change cost nothing, or to isolate one factor).

The correctness oracle is `baseline-nt-store`: it is a baseline for time and also the reference whose rows every other variant must equal (checked by `scripts/agree.sh`). "Kept in memory" says what a run holds besides the parser's working state: the whole graph, only the triples matching a query pattern, or nothing.

| Variant | Kind | Role | Input | Parser | Evaluation | Kept in memory | Passes over the file | Question it answers | Status |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| `baseline-parse-only` | baseline | beat on time (the floor that only skipping can go below) | JSON-LD | `oxjsonld` from crates.io, unmodified | none, counts triples | nothing | 1 per run | what does JSON-LD parsing alone cost | step 1, run |
| `baseline-read-only` | baseline (floor) | none: it is the lower bound for every variant | JSON-LD | none, reads the bytes | none | nothing | 1 per run | cost of reading the file | floors, run |
| `baseline-tokenise-only` | baseline (floor) | none: any variant that keeps well-formedness checking cannot go below it | JSON-LD | `json-event-parser` inside the vendored crate, no expansion | none | nothing (streams) | 1 per run | cost of tokenising | floors, run |
| `baseline-expand-only` | baseline (floor) | beat: expansion without building quads | JSON-LD | vendored: tokenise + JSON-LD expansion, no quads | none | the document (default profile buffers) | 1 per run | cost of expansion | floors, run |
| `baseline-jsonld-store` | baseline | beat on time and memory | JSON-LD | `oxjsonld` from crates.io, unmodified | Oxigraph, sequential inserts, then query | whole graph, indexed | 1 per run, then queries are free of parsing | the "parse, load, then query" path Quarser tries to beat | step 1, run |
| `baseline-jsonld-bulk` | baseline | beat on time and memory | JSON-LD | same | Oxigraph bulk loader, then query | whole graph, indexed | same | does the bulk loader help for JSON-LD | step 1, run |
| `baseline-nt-store` | baseline, and the oracle | beat on time; match on rows (oracle) | N-Triples | `oxttl` | Oxigraph, sequential inserts, then query | whole graph, indexed | same | format cost versus load cost; reference answers | step 1, run |
| `baseline-nt-bulk` | baseline | beat on time and memory | N-Triples | `oxttl` | Oxigraph bulk loader, then query | whole graph, indexed | same | bulk loader on N-Triples | step 1, run |
| `control-push-crate` | control | match on rows; match `quarser-push` on time while the vendored parser is unmodified | JSON-LD | `oxjsonld` from crates.io, unmodified | single-BGP pushdown from the quad stream | matching (s,o) pairs per pattern | 1 per query | does vendoring cost anything; after parser changes, what does the parser change alone buy | step 2.1, run |
| `quarser-push` | quarser | beat the `baseline-*` store variants | JSON-LD | vendored `oxjsonld-nodb` (currently byte-identical to the crate) | single-BGP pushdown, hash join at the end | matching (s,o) pairs per pattern | 1 per query | does answering during parsing beat loading first | step 2.1, run |
| `quarser-skip` | quarser | beat `baseline-parse-only` and `quarser-push` | JSON-LD | vendored; property values the query does not name are tokenised but not expanded (`SkipLeaf`); refuses inputs that could hide wanted triples (nested nodes, `@list`, `@reverse`, typed node references, container-mapped, reverse and `@json` properties, keys outside the value/reference set inside a skipped value) | same pushdown | matching pairs | 1 per query | does selective parsing go below the parsing floor (the NoDB idea) | step 2.2, gate passes, timing on VM pending |
| `quarser-push-stream` | quarser | match `quarser-push` on rows; beat it on time and memory | JSON-LD | vendored, streaming profile (no per-object buffering), `@type` may follow other keys when the context defines no terms | single-BGP pushdown, hash join | matching pairs | 1 per query | what the buffering default profile costs | step 2.2b, gate passes |
| `quarser-skip-stream` | quarser | beat `quarser-skip` and `quarser-push-stream`; approach `baseline-tokenise-only` | JSON-LD | vendored, streaming profile plus property skipping | same | matching pairs | 1 per query | the combined effect; the best variant so far | step 2.2b, gate passes |
| `quarser-multi-skip-stream` | quarser | beat k separate runs of `quarser-skip-stream`; beat `baseline-jsonld-store` on k queries | JSON-LD | the parser of `quarser-skip-stream`; the property filter is the union of all the queries' predicates | one shared pass: each parsed quad is routed to the queries that read its predicate, one hash join per query at the end | matching pairs per query | 1 for all k | removes the "k passes" cost, the measured break-even against the store variants (LUBM 1, 14 queries: 2.7 s for 14 passes against 0.95 s for the store) | gate passes (LUBM 1, 10; WatDiv 1, 10, all queries) |
| `quarser-multi-store-skip-stream` | quarser | beat `baseline-jsonld-store` on k queries over one file; beat `quarser-multi-skip-stream` | JSON-LD | same parser and union property filter | one pass into a shared per-property store (interned terms, one sorted deduplicated pair list per property); each query applies its constants and joins over ids | the shared lists | 1 for all k | laptop: 2.1 to 9.1x over the store on 14 to 93 queries, 21 to 258 MB | AGREE (LUBM 1, 10; WatDiv 1, 10, all queries) |
| `quarser-posmap-build` / `quarser-posmap-skip-stream` | quarser | beat `quarser-skip-stream` on selective queries over a file queried several times | context-free `{"@graph": [...]}` JSON-LD | the same skipping parser, on only the nodes that hold a query predicate | build: one byte scan writes node byte ranges and property to nodes (sidecar in `posmap-cache/`); query: positioned reads of those nodes, shared store | the shared lists | 1 (+ the build) | laptop, WatDiv 10: 8.8 to 20.8x over the store on S2, L2, F3; no gain on LUBM or ALL | AGREE (LUBM 1, 10; WatDiv 1, 10, all queries) |
| `baseline-filter-store` | baseline | beat on time (value of filtering alone, and of the Rust join) | JSON-LD | `oxjsonld` from crates.io, unmodified | keep only quads that match a pattern, load them into Oxigraph, Oxigraph answers | matching triples, indexed | 1 per query | compare with `baseline-jsonld-store` (filtering) and `control-push-crate` (join in Rust vs Oxigraph) | step 3, gate passes |
| `baseline-filter-store-skip-stream` | baseline | beat on time | JSON-LD | the parser of `quarser-skip-stream` | same filter, Oxigraph answers | matching triples, indexed | 1 per query | compare with `quarser-skip-stream`: same parse, other evaluation | step 3, gate passes |

Names used before 2026-12-23 in the step 1 and 2.1 result files were `parse-only`, `jsonld-store`, `nt-store`, `jsonld-bulk`, `nt-bulk`, `push-stock` (now `control-push-crate`) and `push-jsonld` (now `quarser-push`); the result files were rewritten with the new names, nothing else changed.

## Usage

```sh
. ./env.sh && cargo build --release
scripts/agree.sh 001            # also 010; needs ~/_Code/quarser/data (or QUARSER=...), read only
python3 scripts/coldrun.py 001 30 results/out.csv baseline-jsonld-store baseline-nt-store --workloads S2,L2
```

Tested: the gate on both scales (all variants agree with the oracle) and the timings in PROGRESS.md. Not tested: other datasets, the Streaming profile, anything on the shared VM. Nothing is committed yet.

## Project metadata

```yaml
organization:
  schema: code-readme/v1
  name: quarser-rs
  summary: Rust experiments applying NoDB-style in-situ querying to RDF, starting with JSON-LD and WatDiv; step 1 baselines of stock oxjsonld and Oxigraph
  repository_id: null
  artifact_ids: []
  family: quarser
  topics: [json-ld, sparql, streaming, lubm, duckdb, oxigraph]
  activities: [research]
  roles: [experiment, benchmark]
  lifecycle: active
  provenance: original
  upstream: null
  maintainers: []
  languages: [rust, python, sh]
  environments: [macos, rust-1.100.1, duckdb-2.0.1]
  entry_points: [crates/bench/src/main.rs, scripts/agree.sh, scripts/coldrun.py]
  datasets: []
  license: null
  relationships: []
```

Lifecycle `active` is based on this session's work on 2026-12-16 (see PROGRESS.md). Provenance `original` is the author's handover brief; no upstream was verified.
