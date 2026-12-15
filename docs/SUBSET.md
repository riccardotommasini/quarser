# Supported JSON-LD subset

`org.quarser.parse.JsonLdTripleReader` is a streaming reader (Jackson `JsonParser`, no document tree, no graph). It accepts only the subset below and throws `UnsupportedJsonLdException` for anything else. It never skips or guesses. Every item in the "not supported" list has a test that expects the exception.

## Supported

- Top level: an array of node objects, a single node object, or an object wrapping `@graph` (array or single object).
- `@id` (string), `@type` (string or array; emitted as `rdf:type`).
- Values: `{"@id": ...}` references; `{"@value": ...}` with optional `@type` or `@language`; native string, number and boolean; embedded node objects (with or without `@id`, giving a blank node when absent); arrays of any of these; `null` values are dropped; `@index` is ignored.
- Numbers follow Jena/JSON-LD: an integral value below 1e21 is `xsd:integer` (also when written `1.0` or `1e3`); otherwise `xsd:double` in canonical form (`1.75E0`).
- Key order: `@id` may follow the properties it describes. Triples are emitted at once when the subject is known and buffered until it is. `rdf:type` triples are emitted when the node object ends.

### Context

The context must be known before the keys it explains. Three cases:

| Situation | Behaviour |
|---|---|
| A context is **provided** to the reader (`ContextParser.load(file)` or `fromJson`) | It is used for the whole document. An inline `@context`, at the start or the end, is parsed and **checked for equality** with the provided one; a difference throws. It is never used in place of the provided one. |
| **No** context provided, `@context` is the **first** member | The inline context is adopted. |
| **No** context provided, `@context` comes **after** other content (e.g. at the end) | Throws: the keys before it cannot be resolved in one pass. |
| Document without `@context`, none provided | Only absolute IRIs resolve; any term or relative IRI throws. |

Supported context content: simple term definitions (`"name": "http://..."` or via a prefix), object definitions with `@id` and `@type` (`@id`, `@vocab`, or a datatype IRI) and `@prefix`; compact IRIs (`ex:name`); `@vocab`; default `@language`; terms mapped to `null` (the property and its values are dropped); keyword aliases for `@id`, `@type`, `@graph`, `@value` and `@language` (`"id": "@id"`, as in the schema.org context); a context named by URL, if a `ContextRegistry` provides it (nothing is ever fetched); an array of contexts, applied in order (a `null` entry resets). A simple term acts as a prefix only if its IRI ends in `:` `/` `?` `#` `[` `]` or `@`, as in JSON-LD 1.1. Terms may be defined through a prefix declared later in the same context.

Type coercion: a term typed `@id` or `@vocab` turns plain *string* values into IRIs; a term typed with a datatype turns every plain scalar into a typed literal; the default language applies to plain strings of untyped terms only, never to explicit value objects.

## Not supported (throws)

- Document: `@list`, `@set`, `@reverse`, `@nest`, `@included`, `@direction`, `@json`; named graphs (`@graph` beside `@id` or other members, or inside an embedded node); nested arrays; `@language` together with `@type`, or on a non-string value; scoped `@context` inside a node; content after the top-level value.
- Context: remote contexts not in the registry, `@base`, `@import`, `@propagate`, `@direction`, `@type` entries, `@container`, `@reverse`, nested `@context`, per-term `@language`, `@type` of `@none` or `@json`, aliases of other keywords (`@list`, `@set`, `@reverse`, ...), cyclic definitions, relative IRIs with no `@vocab`.

## Semantics to remember

- The reader emits a **bag**: a triple stated twice is emitted twice, while an RDF graph (and Jena) holds it once. Engines built on it must decide whether solutions are counted per statement or per distinct triple, and compare against Jena accordingly.
- Blank-node labels are not preserved across parsers; comparison is by graph isomorphism.

## Tested against Jena

`JsonLdTripleReaderTest` requires the streamed graph to be isomorphic to Jena's JSON-LD reader on: a hand-written expanded fixture (`expanded-small.jsonld`: id-last objects, embedded nodes, language tags, typed and native literals, number boundaries at 1e21); a compact fixture in four forms (`compact-end/start/nocontext.jsonld` with `compact.context.json`: context last, first, absent-and-provided; terms, prefixes, `@vocab`, default language, coercion, null terms); the earlier prototype's compact fixture; and, when the data exists, LUBM scale 1 raw and materialised. Jena reads the context-at-end document as the oracle for all compact variants. `ContextParserTest` covers the context layer alone, including every rejection.

## Open

- Compacting the LUBM data (and WatDiv) with a context, so the controlled case also has a compact form; the Jena writer can compact with a given context.
- Real documents will probably need more of JSON-LD 1.1 than this context subset (for example `@container: @set/@language`, scoped contexts, remote contexts). Add only what a real dataset demonstrably needs, each with an oracle test.
- Whether a compact document with its context at the end really occurs in the target data, or whether the provided-context case suffices (the maintainers' working assumption).
