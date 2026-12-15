# Architecture

Layers depend downwards only. `ArchitectureTest` fails the build if an import goes the wrong way.

```
tools        entry points (converter, materialiser, query runner)    may use anything below
engine       PushdownEngine, QueryCompiler, Retention                uses: root, bind, parse, jsonld
bind         PatternMatcher, TripleRouter, BindingJoin, Relation     uses: parse (for TripleSink)
parse        streaming reader: tokens -> triples (TripleSink)        uses: jsonld
jsonld       JSON-LD semantics: context, term expansion, literals    uses: nothing of ours
baseline     Jena load-then-query engine (oracle and competitor)     uses: root
contenders   every engine the benchmarks compare, behind one        uses: root, jsonld, parse, bind, engine, baseline
             name (jena, streamGraph, rdf4j, ntGraph, ntFilter,
             push*); RDF4J is an optional dependency
root         Engine, Result (the contract between engines and the runner)   uses: nothing of ours
```

## The pushdown engine

Parsing a document J for a query Q yields the graph G (as much as `Retention` keeps) and the result R of Q: `PushdownEngine.evaluate(file, query)` returns `Output(graph, result)`; `evaluateAll(file, queries)` serves several queries in one pass.

1. `QueryCompiler` turns the query into `CompiledPattern`s (constant node or variable id per position). Only a plain SELECT over one BGP is accepted; anything else throws `UnsupportedQueryException`.
2. Each pattern gets a `PatternMatcher` that compares the constants of a triple offered to it and, on a match, stores a de-duplicated row of the variables' bindings. A non-matching triple costs a few equality tests and no allocation. The reader emits a bag and an RDF graph is a set; one row plus the pattern's constants determines the triple, so de-duplicating rows is exactly de-duplicating triples.
3. `TripleRouter` is the `TripleSink` the reader feeds: one hash lookup on the predicate selects the matchers that can match, plus the variable-predicate ones. It holds the matchers of all queries, which is how one pass serves many.
4. After the document ends, `BindingJoin` joins each query's relations (smallest first, then the smallest one sharing a variable, hash join; cross product only if nothing is connected), and the result is projected and rendered through `Result.row`, the same function the baseline uses.

Retention is how much of G is kept: `NONE` (G empty), `MATCHED` (triples that matched some pattern; running Q on G gives R again), `ALL` (the whole graph). The result R never depends on it.

Not yet: joining while parsing (the join is after the document), an index on `(predicate, object)`, sharing identical patterns between queries.

## Rules of thumb

- **JSON-LD meaning lives in `jsonld`, syntax lives in `parse`.** `parse` never expands an IRI itself; it asks the context. `jsonld` never touches a token stream (apart from reading a context's own JSON).
- **The extension point is `TripleSink`.** Anything that wants triples as they are parsed implements it: a graph builder, a counter, a binder. The reader does not know what consumes its output.
- **Unsupported input throws `UnsupportedJsonLdException`** at the lowest layer that notices it. No layer guesses or skips.
- **Engines are interchangeable through `Engine`.** Benchmarks and tests see only that interface.

## Query forms and early exit

Supported: `SELECT` or `ASK` over one basic graph pattern, with an optional `LIMIT`. Refused with `UnsupportedQueryException`: `OFFSET`, `DISTINCT`, `ORDER BY`, aggregates, `OPTIONAL`, `FILTER`, `UNION`, `VALUES`, paths, `CONSTRUCT`, `DESCRIBE`. An `ASK` result is one row, `true` or `false`, under the variable `ASK`.

A query is *bounded* if it is an `ASK` (needs 1 solution) or has a `LIMIT k` (needs k). When every query in a pass is bounded, the engine checks after each triple that added a binding whether a bounded query now has enough solutions, and throws `StopParsing` (caught in `PushdownEngine`) once all have. Any solution found mid-parse is a solution of the final graph (a BGP is monotonic), so k of them are a valid answer. A single-pattern query is answered by the first k bindings; a multi-pattern one by a limited join, retried only when its matches have grown by about an eighth, so total join work stays small. One unbounded query in the set disables early exit for the pass.

`Output.stoppedEarly` and `triplesSeen` report what happened. After an early stop, G is only what had been parsed (`NONE`: empty; `MATCHED`/`ALL`: a prefix of the document's graph), so it no longer re-answers the query in general.

`LIMIT` without `ORDER BY` has no unique answer; tests check count = min(k, total) and that every row belongs to the full result. Jena's `ASK` is the oracle for `ASK`.

## Star evaluation at node close (`Subjects.UNIQUE`)

Patterns that share a subject variable form a *star* (`bind/StarMatcher`). The reader reports `TripleSink.endNode(subject)` when a node object ends (not for a bare `{"@id": ...}` reference). A star keeps a small scratch per open subject; at node end it joins its patterns over that scratch, appends the solutions to one relation and discards the rest. Other patterns keep their `PatternMatcher`. The global join then runs over the star relations. Embedded nodes end before their parent, so scratches are keyed by subject.

Valid only if each subject is described in one place (flattened JSON-LD, and LUBM as generated). `Subjects.UNIQUE_CHECKED` throws `IllegalStateException` if a subject returns after its node ended, at the cost of holding the closed subjects. `Subjects.ANY` (default) is the batch join and needs no assumption. With `MATCHED` retention G is unchanged (every triple matching some pattern is kept). `ASK`/`LIMIT` early exit works with stars; a star counts only once its node has ended.
