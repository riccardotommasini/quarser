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
| `results/` | `step1-s001.csv`, `step1-s010.csv`, `step1-summary.txt`; the first attempt's `results-quick.csv` and `RESULTS.md` are old and indicative only |
| `env.sh`, `.toolchain/`, `.venv/` | isolated Rust 1.100.1 (the Oxigraph crates need 1.87; Homebrew has 1.85) and DuckDB; regenerable |

## Variants

Every system the driver can run is a *variant*, named `<kind>-<what>`. A **quarser variant** is one of our solutions (the thing being built). A **baseline variant** is a system that exists to study one aspect of the work: a reference to beat, or a control that isolates one factor. The oracle for correctness is `baseline-nt-store`.

| Variant | Kind | Input | Parser | Evaluation | Store built | Passes per query | Studies / answers | Status |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| `baseline-parse-only` | baseline | JSON-LD | `oxjsonld` from crates.io, unmodified | none (counts triples) | no | 1 for the whole run | cost of JSON-LD parsing alone (the floor for any variant that reads every value) | step 1, run |
| `baseline-jsonld-store` | baseline | JSON-LD | `oxjsonld` from crates.io, unmodified | Oxigraph, sequential inserts, then query | yes (in memory) | load once, then queries | the "parse, load, then query" path Quarser tries to beat | step 1, run |
| `baseline-jsonld-bulk` | baseline | JSON-LD | same | Oxigraph bulk loader, then query | yes | same | does the bulk loader help for JSON-LD | step 1, run |
| `baseline-nt-store` | baseline | N-Triples | `oxttl` | Oxigraph, sequential inserts, then query | yes | same | parsing format versus loading cost; also the correctness oracle | step 1, run |
| `baseline-nt-bulk` | baseline | N-Triples | `oxttl` | Oxigraph bulk loader, then query | yes | same | bulk loader on N-Triples | step 1, run |
| `baseline-push-crate` | baseline | JSON-LD | `oxjsonld` from crates.io, unmodified | single-BGP pushdown from the quad stream | no | 1 per query | control: same evaluation as `quarser-push` on the unmodified parser, so any later parser change is measured against it | step 2.1, run |
| `quarser-push` | quarser | JSON-LD | vendored `oxjsonld-nodb` (currently byte-identical to the crate) | single-BGP pushdown from the quad stream, hash join at the end | no | 1 per query | does answering during parsing beat loading first | step 2.1, run |
| `quarser-skip` (planned) | quarser | JSON-LD | vendored, skips values of predicates not in the query | same pushdown | no | 1 per query | does selective tokenizing go below the parsing floor (the NoDB idea) | step 2.2, not started |
| `baseline-filter-store` (planned) | baseline | JSON-LD | vendored | keep only matching triples, then Oxigraph | small | 1 per query | value of filtering alone, separated from pushing the join into the parser | step 3, not started |

Names used before 2026-12-23 in the step 1 and 2.1 result files were `parse-only`, `jsonld-store`, `nt-store`, `jsonld-bulk`, `nt-bulk`, `push-stock` (now `baseline-push-crate`) and `push-jsonld` (now `quarser-push`); the result files were rewritten with the new names, nothing else changed.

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
