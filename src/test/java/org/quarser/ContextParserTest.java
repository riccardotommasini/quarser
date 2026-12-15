package org.quarser;

import org.junit.jupiter.api.Test;
import org.quarser.jsonld.ContextParser;
import org.quarser.jsonld.JsonLdContext;
import org.quarser.jsonld.UnsupportedJsonLdException;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.*;

/** Unit tests of the context layer on its own (no streaming involved). */
class ContextParserTest {
    static JsonLdContext ctx(String json) throws IOException { return ContextParser.fromJson(json); }

    static final String BASE = "{\"ex\": \"http://ex.org/\", \"v\": \"http://v.example/ns\","
            + "\"name\": \"ex:name\", \"@vocab\": \"http://vocab.example/\", \"gone\": null,"
            + "\"typed\": {\"@id\": \"ex:t\", \"@type\": \"@id\"}}";

    @Test
    void expandsTermsPrefixesVocabAndAbsoluteIris() throws IOException {
        JsonLdContext c = ctx(BASE);
        assertEquals("http://ex.org/name", c.property("name").iri());
        assertEquals("http://ex.org/x", c.property("ex:x").iri());          // prefix ends in '/', so it is a prefix
        assertEquals("http://vocab.example/free", c.property("free").iri());  // @vocab
        assertEquals("http://abs.example/p", c.property("http://abs.example/p").iri());
        assertEquals("@id", c.property("typed").type());
        assertNull(c.property("gone"));                                     // mapped to null
    }

    @Test
    void aSimpleTermNotEndingInAGenDelimIsNotAPrefix() throws IOException {
        JsonLdContext c = ctx(BASE);
        assertEquals("v:x", c.property("v:x").iri(), "v maps to .../ns, no gen-delim, so v:x stays as written");
    }

    @Test
    void idsExpandWithoutTermsAndWithoutVocab() throws IOException {
        JsonLdContext c = ctx(BASE);
        assertEquals("http://ex.org/alice", c.expandDocument("ex:alice"));
        assertThrows(UnsupportedJsonLdException.class, () -> c.expandDocument("name"));   // a term is not an @id; relative IRI
        assertEquals("http://ex.org/name", c.expandVocab("name"));
        assertEquals("http://vocab.example/Thing", c.expandVocab("Thing"));
    }

    @Test
    void withoutVocabARelativeKeyIsRejected() throws IOException {
        JsonLdContext c = ctx("{\"ex\": \"http://ex.org/\"}");
        assertThrows(UnsupportedJsonLdException.class, () -> c.property("unknown"));
    }

    @Test
    void laterContextsOverrideEarlierOnesAndNullResets() throws IOException {
        assertEquals("http://b/", ctx("[{\"a\": \"http://a/\"}, {\"a\": \"http://b/\"}]").property("a").iri());
        assertThrows(UnsupportedJsonLdException.class, () -> ctx("[{\"a\": \"http://a/\"}, null]").property("a"));
    }

    @Test
    void aTermMayBeDefinedThroughAPrefixDeclaredLater() throws IOException {
        assertEquals("http://ex.org/n", ctx("{\"n\": \"ex:n\", \"ex\": \"http://ex.org/\"}").property("n").iri());
    }

    @Test
    void equalContextsAreEqual() throws IOException {
        assertEquals(ctx(BASE), ctx(BASE));
        assertNotEquals(ctx(BASE), ctx("{\"ex\": \"http://ex.org/\"}"));
    }

    @Test
    void rejectsWhatItDoesNotSupport() {
        for (String bad : new String[]{
                "\"http://remote.example/context.jsonld\"",                       // remote context
                "{\"a\": {\"@id\": \"http://a/\", \"@container\": \"@list\"}}",  // containers
                "{\"a\": {\"@reverse\": \"http://a/\"}}",
                "{\"a\": {\"@id\": \"http://a/\", \"@context\": {}}}",              // scoped context
                "{\"@base\": \"http://base.example/\"}",
                "{\"@import\": \"http://x/\"}",
                "{\"a\": {\"@id\": \"http://a/\", \"@language\": \"en\"}}",         // per-term language
                "{\"a\": {\"@id\": \"http://a/\", \"@type\": \"@json\"}}",
                "{\"a\": \"b\", \"b\": \"a\"}",                                    // cycle
                "{\"alias\": \"@list\"}",                                         // alias of a keyword the reader does not handle
        }) assertThrows(UnsupportedJsonLdException.class, () -> ctx(bad), bad);
    }
}
