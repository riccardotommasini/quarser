# Supported JSON-LD subset

`org.quarser.parse.JsonLdTripleReader` is a streaming reader (Jackson `JsonParser`, no document tree, no graph). It accepts only the subset below and throws `UnsupportedJsonLdException` for anything else. It never skips or guesses. Every item in the "not supported" list has a test that expects the exception.

## Supported

- Top level: an array of node objects, a single node object, or an object wrapping `@graph` (array or single object).
- **All IRIs absolute, no `@context`.** Property keys, `@id` and `@type` values carry full IRIs (or `_:label` blank nodes). This is the shape Jena writes without a context, and the shape LUBM and WatDiv are generated in.
- `@id` (string), `@type` (string or array; emitted as `rdf:type`).
- Values: `{"@id": ...}` references; `{"@value": ...}` with optional `@type` or `@language`; native string, number and boolean; embedded node objects (with or without `@id`, giving a blank node when absent); arrays of any of these; `null` values are dropped; `@index` is ignored.
- Numbers follow Jena/JSON-LD: an integral value below 1e21 is `xsd:integer` (also when written `1.0` or `1e3`); otherwise `xsd:double` in canonical form (`1.75E0`).
- Key order: `@id` may follow the properties it describes. Triples are emitted at once when the subject is known and buffered until it is. `rdf:type` triples are emitted when the node object ends.

## Not supported (throws)

`@context`; terms and compact IRIs; relative IRIs; `@list`, `@set`, `@reverse`, `@nest`, `@included`, `@direction`, `@json`; named graphs (`@graph` beside `@id` or other members, or inside an embedded node); nested arrays; `@language` together with `@type`, or on a non-string value; content after the top-level value.

## Semantics to remember

- The reader emits a **bag**: a triple stated twice is emitted twice, while an RDF graph (and Jena) holds it once. Engines built on it must decide whether solutions are counted per statement or per distinct triple, and compare against Jena accordingly.
- Blank-node labels are not preserved across parsers; comparison is by graph isomorphism.

## Tested against Jena

`JsonLdTripleReaderTest` requires the streamed graph to be isomorphic to Jena's JSON-LD reader on a hand-written fixture (`src/test/resources/expanded-small.jsonld`: id-last objects, embedded nodes, language tags, typed and native literals, number boundaries at 1e21) and, when the data exists, on LUBM scale 1 raw and materialised.

## Open

Compacted documents with `@context` are the common real-world shape, and the part of JSON-LD where a streaming parser is hardest (the context can change what every later key means). Routes 1 and 2 of the real-data plan (docs/DATASETS.md) will need it. See PROGRESS.md.
