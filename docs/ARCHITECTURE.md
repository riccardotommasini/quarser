# Architecture

Layers depend downwards only. `ArchitectureTest` fails the build if an import goes the wrong way.

```
tools        entry points (converter, materialiser, query runner)    may use anything below
engine       PushdownEngine, QueryCompiler, Retention                uses: root, bind, parse, jsonld
bind         PatternMatcher, TripleRouter, BindingJoin, Relation     uses: parse (for TripleSink)
parse        streaming reader: tokens -> triples (TripleSink)        uses: jsonld
jsonld       JSON-LD semantics: context, term expansion, literals    uses: nothing of ours
baseline     Jena load-then-query engine (oracle and competitor)     uses: root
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
