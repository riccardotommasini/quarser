# Quarser

Quarser evaluates SPARQL basic graph patterns (BGPs) **inside a streaming JSON-LD parser**, so bindings are produced while parsing instead of after a graph is loaded. It targets recurrent queries where the query is known before the data arrives.

This repository is a clean restart of earlier prototypes (a MSc thesis, "Quarser: a graph-aware JSON-LD parser", and several engine variants). The lessons from that work are in [docs/LESSONS.md](docs/LESSONS.md). Current status and next steps are in [PROGRESS.md](PROGRESS.md).

## Status

The evaluation harness, the LUBM data pipeline, a streaming JSON-LD triple reader and a first pushdown engine exist: a stock-Jena **baseline** (load, then query) that serves as the correctness oracle and the performance competitor. The pushdown engine evaluates plain SELECT/BGP queries during parsing, with the retention of the parsed graph as a parameter. It matches Jena on all tests; an informal first timing is encouraging but is not a benchmark (see PROGRESS.md). Whether pushdown beats the baseline is the open research question; see PROGRESS.md.

## Build and test

Requires JDK 21 and Maven (Jena 6.x needs Java 21).

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
./mvnw verify        # enforcer checks JDK 21+, then runs the tests
```

Tested: `./mvnw -B verify` passed, 10 tests, 0 failures (see PROGRESS.md for date and environment).

## Layout

```
src/main/java/org/quarser/Engine.java            contract every engine satisfies
src/main/java/org/quarser/Result.java            canonical, comparable result
src/main/java/org/quarser/baseline/JenaBaseline  load-then-query oracle
src/main/java/org/quarser/jsonld/                JSON-LD semantics: context, term expansion, literals
src/main/java/org/quarser/bind/                  pattern matchers, router, join
src/main/java/org/quarser/engine/                PushdownEngine, Retention (see docs/ARCHITECTURE.md)
src/main/java/org/quarser/parse/                 streaming JSON-LD triple reader (see docs/SUBSET.md)
src/main/java/org/quarser/tools/                 RdfToJsonLd, Materialise, RunQueries
src/test/resources/                              99-triple fixture, 8 pattern-shape queries
queries/lubm/                                    LUBM Q1-Q14 (stock univ-bench namespace)
scripts/lubm/                                    generate, convert and materialise LUBM data
docs/LESSONS.md                                  lessons from the earlier variants
docs/ARCHITECTURE.md                             layers and dependency rules (enforced by a test)
docs/SUBSET.md                                   supported JSON-LD and context subset
docs/DATASETS.md                                 evaluation dataset plan
data/                                            (git-ignored) downloaded and generated data
```

## Project metadata

```yaml
organization:
  schema: code-readme/v1
  name: Quarser
  summary: Graph-aware JSON-LD parser that evaluates SPARQL BGPs during parsing.
  repository_id: null
  artifact_ids: []
  family: quarser
  topics: [json-ld, sparql, rdf, streaming-parsing, query-pushdown]
  activities: [research]
  roles: []
  lifecycle: active
  provenance: original
  upstream: https://github.com/riccardotommasini/quarser
  maintainers: [riccardotommasini]
  languages: [java]
  environments: [jdk-21, maven]
  entry_points: []
  datasets: [LUBM, WatDiv]
  license: null
  relationships: []
```

Evidence: lifecycle from the initial commit-less scaffold dated in PROGRESS.md; provenance is a rewrite of the maintainer's earlier prototypes; license is unresolved (none declared), so redistribution terms are open.
