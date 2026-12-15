package org.quarser;

import org.apache.jena.graph.Graph;
import org.apache.jena.graph.GraphMemFactory;
import org.apache.jena.graph.Triple;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.quarser.jsonld.ContextParser;
import org.quarser.jsonld.JsonLdContext;
import org.quarser.parse.JsonLdTripleReader;
import org.quarser.jsonld.UnsupportedJsonLdException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** The streaming reader must produce exactly the graph Jena's JSON-LD reader produces (isomorphism, so blank nodes may differ). */
class JsonLdTripleReaderTest {

    record Parsed(Graph graph, long emitted) {}

    static Parsed stream(Path file) throws IOException { return stream(file, JsonLdContext.NONE); }

    static Parsed stream(Path file, JsonLdContext ctx) throws IOException {
        Graph g = GraphMemFactory.createDefaultGraph();
        try (InputStream in = Files.newInputStream(file)) {
            long n = JsonLdTripleReader.read(in, ctx, (s, p, o) -> g.add(Triple.create(s, p, o)));
            return new Parsed(g, n);
        }
    }

    static Graph jena(Path file) {
        Graph g = GraphMemFactory.createDefaultGraph();
        RDFDataMgr.read(g, file.toUri().toString(), Lang.JSONLD);
        return g;
    }

    static void assertSameGraph(Path file) throws IOException { assertSameGraph(file, file, JsonLdContext.NONE); }

    /** Jena reads {@code oracleFile}; the streaming reader reads {@code file} with {@code ctx}. */
    static void assertSameGraph(Path file, Path oracleFile, JsonLdContext ctx) throws IOException {
        Graph expected = jena(oracleFile);
        Graph actual = stream(file, ctx).graph();
        assertEquals(expected.size(), actual.size(), "triple count differs for " + file);
        assertTrue(expected.isIsomorphicWith(actual),
                "graphs are not isomorphic for " + file + "\nonly in Jena:   " + only(expected, actual)
                        + "\nonly in stream: " + only(actual, expected));
    }

    /** Up to 8 triples of a that are absent from b, ignoring those containing blank nodes. */
    static java.util.List<Triple> only(Graph a, Graph b) {
        return a.find().toList().stream()
                .filter(t -> !t.getSubject().isBlank() && !t.getObject().isBlank() && !b.contains(t))
                .limit(8).toList();
    }

    @Test
    void handWrittenFixtureMatchesJena() throws IOException {
        assertSameGraph(Path.of("src/test/resources/expanded-small.jsonld"));
    }

    static final Path RES = Path.of("src/test/resources");
    static final Path CTX_END = RES.resolve("compact-end.jsonld");   // context last; Jena is the oracle for all variants
    static JsonLdContext provided() throws IOException { return ContextParser.load(RES.resolve("compact.context.json")); }

    @Test
    void oldCompactFixtureWithContextFirstMatchesJena() throws IOException {
        assertSameGraph(RES.resolve("dataset_flattened.jsonld"));          // context adopted from the document
    }

    @Test
    void contextAtTheEndWithProvidedContextMatchesJena() throws IOException {
        assertSameGraph(CTX_END, CTX_END, provided());                     // trailing context checked, not used
    }

    @Test
    void documentWithoutAnyContextAndProvidedContextMatchesJena() throws IOException {
        assertSameGraph(RES.resolve("compact-nocontext.jsonld"), CTX_END, provided());
    }

    @Test
    void contextAtTheStartIsAdoptedWhenNoneProvided() throws IOException {
        assertSameGraph(RES.resolve("compact-start.jsonld"), CTX_END, JsonLdContext.NONE);
    }

    @Test
    void contextAtTheStartAndProvidedMatchesJena() throws IOException {
        assertSameGraph(RES.resolve("compact-start.jsonld"), CTX_END, provided());
    }

    @Test
    void contextAtTheEndWithoutProvidedContextIsRejected() {
        assertThrows(UnsupportedJsonLdException.class, () -> stream(CTX_END));
    }

    @Test
    void documentWithoutContextAndNoneProvidedIsRejected() {
        assertThrows(UnsupportedJsonLdException.class, () -> stream(RES.resolve("compact-nocontext.jsonld")));
    }

    @Test
    void inlineContextThatDiffersFromTheProvidedOneIsRejected() throws IOException {
        JsonLdContext other = ContextParser.fromJson(
                "{\"@vocab\": \"http://other.example/\", \"ex\": \"http://ex.org/\"}");
        assertThrows(UnsupportedJsonLdException.class, () -> stream(RES.resolve("compact-start.jsonld"), other));
    }

    @Test
    void duplicatesAreEmittedAsBagButCollapseInTheGraph() throws IOException {
        Parsed r = stream(Path.of("src/test/resources/expanded-small.jsonld"));
        assertTrue(r.emitted() > r.graph().size(), "fixture states one triple twice, so emitted > distinct");
    }

    @ParameterizedTest
    @ValueSource(strings = {"data/lubm/scale_001/jsonld/dataset_flattened.jsonld",
                            "data/lubm/scale_001/inferred/dataset_flattened.jsonld"})
    void lubmScale1MatchesJena(String f) throws IOException {
        Path file = Path.of(f);
        assumeTrue(Files.exists(file), "generate LUBM data first (scripts/lubm)");
        assertSameGraph(file);
    }

    private static void rejects(String json) {
        assertThrows(UnsupportedJsonLdException.class, () ->
                JsonLdTripleReader.read(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)), (s, p, o) -> {}), json);
    }

    @Test
    void rejectsWhatItDoesNotSupportInsteadOfGuessing() {
        rejects("[{\"@context\": {\"n\": \"http://ex.org/n\"}, \"@id\": \"http://ex.org/a\", \"n\": \"x\"}]");   // scoped context
        rejects("{\"@id\": \"http://ex.org/a\", \"http://ex.org/p\": \"x\", \"@context\": {\"n\": \"http://ex.org/n\"}}"); // context after content, none provided
        rejects("[{\"@id\": \"http://ex.org/a\", \"name\": \"x\"}]");                                   // term, no context
        rejects("[{\"@id\": \"relative\", \"http://ex.org/p\": \"x\"}]");                                  // relative IRI
        rejects("[{\"@id\": \"http://ex.org/a\", \"http://ex.org/p\": {\"@list\": [1, 2]}}]");              // @list
        rejects("[{\"@id\": \"http://ex.org/a\", \"@reverse\": {}}]");                                     // @reverse
        rejects("{\"@id\": \"http://ex.org/g\", \"@graph\": [{\"@id\": \"http://ex.org/a\"}]}");           // named graph
        rejects("[{\"@id\": \"http://ex.org/a\", \"http://ex.org/p\": [[1]]}]");                           // nested array
        rejects("[{\"@id\": \"http://ex.org/a\", \"http://ex.org/p\": {\"@value\": 1, \"@language\": \"en\", \"@type\": \"http://ex.org/t\"}}]");
    }
}
