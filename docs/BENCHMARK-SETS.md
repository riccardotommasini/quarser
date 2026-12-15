# Benchmark sets for the agentic regime

Written 2026-12-15. Motivation: [MOTIVATION.md](MOTIVATION.md). The aim is documents an agent meets once (1 KB to a few MB), 1 to 3 queries per document, and a fresh process. The scale-up sets in [DATASETS.md](DATASETS.md) answer a different question (large files, warm JVM) and stay as they are.

## Set status

| Set | Content | Status |
|---|---|---|
| **LUBM-doc** (`lubm_sets.py`) | LUBM(1) materialised, split into documents | built and validated (below) |
| **LUBM-compact** | the same graph compacted, with a context | built and validated |
| **WatDiv** | generated RDF, 20 basic query templates | leads checked, nothing downloaded |
| **Route 1: web JSON-LD** | JSON-LD blocks extracted from Common Crawl pages | not started; WDC page read, see below |
| **wild-json-ld** | 26 hand-picked real documents from many sites | cloned locally; reader coverage measured (below) |
| **Route 2: native collection** | a published JSON-LD collection | candidates only, nothing downloaded |

## LUBM-doc and LUBM-compact (built)

`python3 -I scripts/sets/lubm_sets.py <scale>` writes `data/sets/lubm-sNNN/` (git-ignored) with a `manifest.json` (bytes, nodes, SHA-256 per file and for the source). Scale 1, materialised, 17,189 nodes, 137,961 triples:

| Variant | Documents | Size min / median / max | Nature |
|---|---|---|---|
| `dept/` | 16 (one per department host) | 638 KB / 825 KB / 1.07 MB | natural grouping, minified |
| `slice-100/` | 172 | 35 KB / 84 KB / 138 KB | **synthetic**: 100 consecutive nodes sorted by `@id` |
| `slice-10/` | 1,719 | 2.4 KB / 5.9 KB / 56 KB | **synthetic**: 10 consecutive nodes |
| `compact/` | 1 graph, three files | 13 MB total | `@vocab` + object-property coercion; context first, or supplied separately |

Slices cut at arbitrary node boundaries, so a join partner is often in a different document and many queries return nothing on a single slice. Label them synthetic in every result. References to nodes elsewhere stay as bare `{"@id": ...}`.

Checks run (2026-12-15, scratch validator, not committed): the compact file read by Jena is isomorphic to the flattened source (137,961 triples); the union of the documents of each of `dept/`, `slice-10/`, `slice-100/` equals the source graph; Q1-Q14 through our reader with the provided context, on both compact files, equal Jena's answers on the source. Not checked: timings, other scales.

## WatDiv

The project page offers the data generator and query/template generator (v0.6, source and executables), asks users to cite the paper, and states the software is provided as is; the generator needs Boost. The basic test set has 20 templates in four shapes (linear, star, snowflake, complex). A dataset record lists the licence as "not specified": resolve before redistributing anything derived. Next: build the generator in a scratch directory, generate a scale, record template IDs and seed, convert with `RdfToJsonLd`, check the isomorphism as for LUBM. Sources: https://dsg.uwaterloo.ca/watdiv, https://dsg-uwaterloo.github.io/watdiv/Description.html.

## Route 1: web JSON-LD (Common Crawl)

Web Data Commons publishes the extracted structured data as N-Quads, not the original JSON-LD text, so it gives content but not original shape (already noted in DATASETS.md). Original shape needs extraction from Common Crawl HTML/WARC: take `<script type="application/ld+json">` blocks, keep the text unchanged, record the page URL, crawl ID and retrieval date. WDC extracts with Apache Any23 on AWS; their code is a lead, not verified. Plan: pick one crawl, fetch a bounded sample of WARC records, extract, drop non-JSON, profile (size distribution, `@context` forms, nesting depth, `@graph` use, subject uniqueness), and report how many documents fall inside the supported subset, since real pages use features the reader refuses. Licence: page content belongs to its publishers; keep the sample as a local, non-redistributed artifact and publish only URLs, hashes and the extraction script.

## Route 2: native collection

Leads from a web search, none verified: OpenCitations Meta (bibliographic metadata published as JSON-LD, tens of GB; licence not seen), Wikidata dumps (JSON format, CC0 on one archived dump; the dump is Wikidata's own JSON, not JSON-LD, so a JSON-LD export route must be checked), DPLA bulk data (JSON; JSON-LD not confirmed). No Linked Art or IIIF dump was found. Choose by: published as JSON-LD, nested structure, redistributable, repeatable download. Sources: https://zenodo.org/records/17483301, https://pro.dp.la/developers/bulk-download, https://www.bwl.uni-mannheim.de/en/details/wdc-json-ld-microdata-rdfa-data-corpus-2024-published/.

## Query generation for real data

No published query set exists, so generate and freeze:
1. Profile the data: predicate frequencies, class sizes, join-path statistics.
2. Instantiate templates over observed predicates and values: single triple pattern, star (2-4 patterns), chain (2-3), `ASK` and `LIMIT k` variants.
3. Stratify by selectivity (result size classes) and keep only queries whose result Jena (the oracle) computes.
4. Freeze queries, template IDs, seed and expected counts in a manifest.

## Workload to run on these sets

- Cold start: one fresh JVM per measurement, document read from disk, 1 to 3 queries; report wall-clock and peak RSS. Contenders: `jena`, `streamGraph`, `pushNone`, `pushStar` (only where subjects are unique), and the `ASK`/`LIMIT` variants with triples parsed recorded.
- Warm: the same documents in a JMH loop, to separate JVM start-up from algorithm.
- Many documents: a directory of slices processed one after another, reporting totals and per-document median.
- Not built yet: the harness (it changes `src/test`, held back until the overnight run has finished).

## Sources read on 2026-12-15 (user-supplied links)

**Web Data Commons, October 2024 corpus** (https://webdatacommons.org/structureddata/2024-12/stats/how_to_get_the_data.html). Embedded JSON-LD is provided as gzipped N-Quads, "a variation of the N-Quads format": the original JSON-LD text is **not** kept, which confirms the caution above. Files are about 100 MB each; the page states 13,396 files and 1.4 TB in total (its table sums to 13,392) and 7,462 files and 751 GB for `html-embedded-jsonld`. Download with `wget -i` on a per-format list under `/structureddata/2024-12/files/`. Extraction code: Web-based-Systems-Group/WDCFramework. The page states no licence, no citation request, and nothing on `@context` handling; it names no crawl. Use for content statistics and class subsets only, and label any query set derived from it as generated shape.

**wild-json-ld** (https://github.com/rdmpage/wild-json-ld, commit b218946, 2025-12-04). A README plus about 26 example files served by real sites (Bionomia, Catalogue of Life, CiNii, Dryad, ORCID, Zenodo, WorldCat, SciGraph, ...). The README says some files are truncated or hand-edited, some are "not valid RDF", and some may have changed since. Two `.nt` files are conversions. **No licence is visible on the page: do not redistribute; keep a local clone in `data/wild/` (git-ignored).** Small (0.5-20 KB each), so it is a robustness corpus, not a performance set.

### Reader coverage on wild-json-ld (executed, scratch harness, no context supplied)

The reader parsed 4 of 26 files and refused 22, each with a reason:

| Reason | Files |
|---|---|
| remote `@context` (`http://schema.org`, `https://schema.org/`, ...) | 12 |
| terms not defined (no usable context in the file) | 6 |
| scoped `@context` inside a node | 2 |
| `@base`, or `@container` in a term definition | 2 (one each) |
| accepted | 4 (`Gerald R. Allen`, `bionomia`, `cinii`, `knb`; 47-139 triples) |

Reading: real web JSON-LD mostly points at the schema.org context by URL. The project assumption "the context is provided" is therefore the decisive feature for real data: a bundled schema.org context would unlock about half of these files. Not yet checked: whether the schema.org context itself stays inside the supported term-definition subset (it may use constructs such as `@container`). Correctness of the 4 accepted files against Jena was not checked either.
