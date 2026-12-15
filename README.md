# Quarser

Quarser evaluates SPARQL basic graph patterns (BGPs) **inside a streaming JSON-LD parser**, so bindings are produced while parsing instead of after a graph is loaded. It targets recurrent queries where the query is known before the data arrives.

This repository is a clean restart of earlier prototypes (a MSc thesis, "Quarser: a graph-aware JSON-LD parser", and several engine variants). The lessons from that work are in [docs/LESSONS.md](docs/LESSONS.md). Current status and next steps are in [PROGRESS.md](PROGRESS.md).

## Status

What exists: a stock-Jena **baseline** (load, then query) that serves as the correctness oracle and the performance competitor; the LUBM data pipeline; a streaming JSON-LD triple reader; and a first **pushdown engine** that evaluates plain SELECT/BGP queries during parsing, with the retention of the parsed graph as a parameter. The engine matches Jena on all tests. An informal first timing is encouraging but is not a benchmark (see PROGRESS.md). Whether pushdown beats the baseline is the open research question; see PROGRESS.md.

## Quickstart

```bash
scripts/quickstart.sh        # JDK 21; compiles and runs org.quarser.quickstart.Quickstart
```

The tour (source: `src/main/java/org/quarser/quickstart/Quickstart.java`, data in `src/main/resources/quickstart/`) evaluates queries on a small people graph while it is parsed, and shows the retention modes, several queries in one pass, a compact document with a provided context, a check against Jena, early exit for ASK and LIMIT, the unique-subjects assumption for faster stars, and what the engine refuses. Its output, from a real run:

```text
== 1. Evaluate a query while parsing
Document: four resources, three people who know each other and a company (src/main/resources/quickstart/people.jsonld).
Query:    who knows whom, by name?
R (the result of Q)  [name, friend]  3 row(s)
   "Alice"  |  "Bob"
   "Alice"  |  "Carol"
   "Bob"  |  "Carol"
G (retention NONE) has 0 triples: nothing was kept, only the bindings.

== 2. Retention: how much of the graph G to keep
Retention NONE: R has 1 row(s), G has 0 triple(s)
Retention MATCHED: R has 1 row(s), G has 3 triple(s)
   ex:alice ex:knows ex:bob
   ex:alice ex:knows ex:carol
   ex:bob ex:knows ex:carol
Retention ALL: R has 1 row(s), G has 13 triple(s)
R is identical in all three. MATCHED keeps every triple that matches some pattern of Q, even one that ends up in no
solution; from those triples alone Q gives R again. ALL keeps the whole document's graph.

== 3. Several queries, one pass over the document
Query 1  [n]  3 row(s)
   "Alice"
   "Bob"
   "Carol"
Query 2  [n]  1 row(s)
   "ACME"
Query 3  [n, age]  1 row(s)
   "Bob"  |  "42"^^xsd:integer

== 4. Compact JSON-LD with a provided context
people-compact.jsonld uses terms (name, knows) and has no @context; the context is given to the engine.
Same query, same result as the expanded document: true

== 5. Checking against Jena
Jena (load the whole graph, then query) gives the same result: true

== 6. Stop early: ASK and LIMIT
When every query is bounded (ASK, or SELECT with LIMIT) and has its answer, parsing stops; the rest of the document is never read.
ASK a person  [ASK]  1 row(s)
   true
   stopped early: true, triples seen: 4 of 13
One person's name (LIMIT 1)  [n]  1 row(s)
   "Alice"
   stopped early: true, triples seen: 4 of 13
An unbounded query (section 1) always reads the whole document: stopped early = false.

== 7. Telling the engine each subject is described once
A flattened document describes every subject in one place, so a star (patterns sharing a subject) can be joined
as soon as that node ends, without keeping the matches. Subjects.UNIQUE_CHECKED does that and verifies the promise.
Same result as the default engine: true
Subject described twice, default engine: 1 row(s)
Subject described twice, UNIQUE_CHECKED: refused (subject http://example.org/a is described in more than one place; unique subjects were assumed)
Subject described twice, plain UNIQUE (no check, cheapest): 0 row(s), a silently wrong answer.

== 8. What it refuses (it never guesses)
Query:    not supported: anything but a basic graph pattern (found leftjoin)
Document: keyword @list is not supported
```

The core calls, if you want to use the library directly:

```java
PushdownEngine engine = new PushdownEngine(JsonLdContext.NONE, Retention.MATCHED);   // retention: NONE, MATCHED, ALL
PushdownEngine.Output o = engine.evaluate(Path.of("data.jsonld"), QueryFactory.create(sparql));
o.result();   // R, the result of the query
o.graph();    // G, as much of the parsed graph as the retention keeps
engine.evaluateAll(path, queries);                                                    // many queries, one pass
new PushdownEngine(ContextParser.load(Path.of("ctx.json")), Retention.NONE);          // compact documents
```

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
src/main/java/org/quarser/quickstart/            guided tour of the library (scripts/quickstart.sh)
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
