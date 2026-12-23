# quarser-rs (qruster)

Rust experiments for **Quarser**: answering a SPARQL basic graph pattern while a JSON-LD file is read, instead of loading it into a store first. The idea comes from NoDB (Alagiannis et al., SIGMOD 2012: query raw files in situ with selective tokenizing and parsing, a positional map and caching), applied to RDF, first on JSON-LD, later to property graphs. The Java reference implementation is the sibling project `~/_Code/quarser` (read only from here).

Status and next steps: [PROGRESS.md](PROGRESS.md). Earlier attempts, removed: [POSTMORTEM.md](POSTMORTEM.md). Original brief: [RUST_HANDOFF.md](RUST_HANDOFF.md) (Java-oriented; the current plan supersedes its scope).

## Layout

| Path | What |
| --- | --- |
| `crates/bench` | driver: `bench VARIANT DATA [--rows] [Q.sparql...]` (variants `parse-only`, `jsonld-store`, `nt-store`, `jsonld-bulk`, `nt-bulk`) and `bench select` (freezes queries) |
| `queries/watdiv/s001`, `s010` | frozen WatDiv queries with `manifest.tsv` (template, candidate, rows) |
| `scripts/agree.sh` | correctness gate: JSON-LD path equals the N-Triples oracle on every frozen query |
| `scripts/coldrun.py`, `step1.sh`, `summarise.py` | cold-start timing (fresh process, 30 repetitions as outer loop), and its summary |
| `results/` | `step1-s001.csv`, `step1-s010.csv`, `step1-summary.txt`; the first attempt's `results-quick.csv` and `RESULTS.md` are old and indicative only |
| `env.sh`, `.toolchain/`, `.venv/` | isolated Rust 1.100.1 (the Oxigraph crates need 1.87; Homebrew has 1.85) and DuckDB; regenerable |

## Usage

```sh
. ./env.sh && cargo build --release
scripts/agree.sh 001            # also 010; needs ~/_Code/quarser/data (or QUARSER=...), read only
python3 scripts/coldrun.py 001 30 results/out.csv jsonld-store nt-store --workloads S2,L2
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
