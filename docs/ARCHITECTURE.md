# Architecture

Layers depend downwards only. `ArchitectureTest` fails the build if an import goes the wrong way.

```
tools        entry points (converter, materialiser, query runner)   may use anything below
  |
baseline     Jena load-then-query engine (oracle and competitor)    uses: root
  |
parse        streaming reader: tokens -> triples (TripleSink)       uses: jsonld
  |
jsonld       JSON-LD semantics: context, term expansion, literals   uses: nothing of ours
  
root         Engine, Result (the contract between engines and the runner)   uses: nothing of ours
```

Planned, not yet written: `bind` (pattern binders, consume a `TripleSink`, use `parse` and `jsonld`) and `engine` (pushdown engine implementing `Engine`, uses `bind`, `parse`, `jsonld`, root). Add each to `ArchitectureTest.ALLOWED` when created.

## Rules of thumb

- **JSON-LD meaning lives in `jsonld`, syntax lives in `parse`.** `parse` never expands an IRI itself; it asks the context. `jsonld` never touches a token stream (apart from reading a context's own JSON).
- **The extension point is `TripleSink`.** Anything that wants triples as they are parsed implements it: a graph builder, a counter, a binder. The reader does not know what consumes its output.
- **Unsupported input throws `UnsupportedJsonLdException`** at the lowest layer that notices it. No layer guesses or skips.
- **Engines are interchangeable through `Engine`.** Benchmarks and tests see only that interface.
