package org.quarser;

import org.apache.jena.atlas.json.JSON;
import org.apache.jena.atlas.json.JsonObject;
import org.apache.jena.query.Query;
import org.apache.jena.query.QueryFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.quarser.baseline.JenaBaseline;
import org.quarser.engine.PushdownEngine;
import org.quarser.engine.Retention;
import org.quarser.engine.Subjects;
import org.quarser.jsonld.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Contexts named by URL, resolved from a local registry. The oracle for documents is Jena reading the same
 * document with the context written inline in place of the URL, so no test needs the network.
 */
class ContextRegistryTest {
    static final Path MINI = Path.of("src/test/resources/mini-schema.context.json");
    static final Query ALL = QueryFactory.create("SELECT * { ?s ?p ?o }");

    static ContextRegistry mini() throws IOException { return ContextRegistry.schemaOrg(MINI); }

    // ---- the context itself ----

    @Test void aUrlResolvesToTheRegisteredContext() throws IOException {
        JsonLdContext c = ContextParser.fromJson("\"https://schema.org\"", mini());
        assertEquals("http://schema.org/name", c.property("name").iri());
        assertEquals("@id", c.property("url").type());
        assertEquals("http://www.w3.org/2001/XMLSchema#date", c.property("birthDate").type());
        assertEquals("http://schema.org/Person", c.expandVocab("Person"));
    }

    @Test void everySchemaOrgSpellingResolves() throws IOException {
        ContextRegistry r = mini();
        for (String u : ContextRegistry.SCHEMA_ORG_URLS)
            assertEquals("http://schema.org/name", ContextParser.fromJson("\"" + u + "\"", r).property("name").iri(), u);
    }

    @Test void spellingsAreExact() throws IOException {
        ContextRegistry r = new ContextRegistry().register("https://schema.org", MINI);
        var e = assertThrows(UnsupportedJsonLdException.class, () -> ContextParser.fromJson("\"http://schema.org\"", r));
        assertTrue(e.getMessage().contains("not in the registry"), e.getMessage());
    }

    @Test void withoutARegistryTheMessageIsUnchanged() {
        var e = assertThrows(UnsupportedJsonLdException.class, () -> ContextParser.fromJson("\"https://schema.org\""));
        assertEquals("remote @context 'https://schema.org'", e.getMessage());
    }

    @Test void layersApplyInOrderAndLaterOnesOverride() throws IOException {
        JsonLdContext c = ContextParser.fromJson("[\"https://schema.org\", {\"name\": \"http://ex.org/myName\", \"mine\": \"http://ex.org/mine\"}]", mini());
        assertEquals("http://ex.org/myName", c.property("name").iri());
        assertEquals("http://ex.org/mine", c.property("mine").iri());
        assertEquals("http://schema.org/age", c.property("age").iri());
    }

    @Test void aNullLayerResetsRegisteredDefinitions() throws IOException {
        JsonLdContext c = ContextParser.fromJson("[\"https://schema.org\", null, {\"x\": \"http://ex.org/x\"}]", mini());
        assertEquals("http://ex.org/x", c.property("x").iri());
        assertThrows(UnsupportedJsonLdException.class, () -> c.property("name"));   // no @vocab any more
    }

    @Test void aContextNamedByUrlIsBuiltOnceAndShared() throws IOException {
        ContextRegistry r = mini();
        assertSame(ContextParser.fromJson("\"https://schema.org\"", r), ContextParser.fromJson("\"https://schema.org\"", r));
    }

    @Test void aRegisteredContextMustBeOneContextObject() {
        assertThrows(UnsupportedJsonLdException.class, () -> new ContextRegistry().registerJson("http://x.org/c", "[{\"a\": \"http://x.org/a\"}]"));
    }

    // ---- keyword aliases ("id": "@id"), as in the real schema.org context ----

    @Test void aTermCanBeAnAliasOfAKeyword() throws IOException {
        JsonLdContext c = ContextParser.fromJson("{\"@vocab\": \"http://x.org/\", \"id\": \"@id\", \"kind\": {\"@id\": \"@type\"}}");
        assertEquals("@id", c.keyword("id"));
        assertEquals("@type", c.keyword("kind"));
        assertEquals("name", c.keyword("name"));
        assertThrows(UnsupportedJsonLdException.class, () -> c.property("id"));
    }

    @Test void onlyKeywordsTheReaderHandlesCanBeAliased() {
        for (String kw : List.of("@list", "@set", "@reverse", "@container", "@nest", "@index"))
            assertThrows(UnsupportedJsonLdException.class, () -> ContextParser.fromJson("{\"x\": \"" + kw + "\"}"), kw);
    }

    @Test void documentsUsingKeywordAliasesMatchJena(@TempDir Path dir) throws IOException {
        String doc = "{\"@context\": \"https://schema.org\", \"id\": \"http://ex.org/a\", \"type\": [\"Person\", \"Thing\"], \"name\": \"Ann\","
                + " \"knows\": {\"id\": \"http://ex.org/b\", \"type\": \"Person\", \"name\": \"Bo\"}, \"worksFor\": {\"type\": [\"Organization\"], \"name\": \"Org\"}}";
        for (Subjects s : new Subjects[]{Subjects.ANY, Subjects.UNIQUE_CHECKED})
            assertSameAsInline(dir, "alias-" + s, doc, "https://schema.org", Retention.NONE, s);
    }

    // ---- documents ----

    private static final String CONTEXT_OBJECT = contextObject();
    private static String contextObject() {
        try {
            String t = Files.readString(MINI).trim();
            return t.substring(t.indexOf(':') + 1, t.lastIndexOf('}')).trim();      // the value of "@context"
        } catch (IOException e) { throw new RuntimeException(e); }
    }

    /** Our result for the remote form, Jena's for the same document with the context inline. */
    private static void assertSameAsInline(Path dir, String name, String remoteDoc, String url, Retention r, Subjects s) throws IOException {
        Path remote = dir.resolve(name + "-remote.jsonld"), inline = dir.resolve(name + "-inline.jsonld");
        Files.writeString(remote, remoteDoc);
        Files.writeString(inline, remoteDoc.replace("\"" + url + "\"", CONTEXT_OBJECT));
        assertNotEquals(Files.readString(remote), Files.readString(inline), "the test document must name " + url);
        Result expected = new JenaBaseline().run(inline, ALL);
        Result actual = new PushdownEngine(JsonLdContext.NONE, r, s, mini()).run(remote, ALL);
        assertEquals(expected.rows(), actual.rows(), name);
        assertTrue(actual.size() > 0, name);
    }

    @Test void documentsMatchJenaWithTheContextInline(@TempDir Path dir) throws IOException {
        String person = "{\"@context\": \"https://schema.org\", \"@id\": \"http://ex.org/a\", \"@type\": \"Person\", \"name\": \"Ann\","
                + " \"url\": \"http://ex.org/ann\", \"birthDate\": \"1990-01-02\", \"knows\": {\"@id\": \"http://ex.org/b\"}}";
        String graph = "{\"@context\": \"http://schema.org/\", \"@graph\": [{\"@id\": \"http://ex.org/a\", \"@type\": [\"Person\", \"Thing\"], \"name\": [\"Ann\", \"Anne\"],"
                + " \"worksFor\": {\"@id\": \"http://ex.org/o\", \"@type\": \"Organization\", \"name\": \"Org\"}}, {\"@id\": \"http://ex.org/o\", \"url\": \"http://ex.org/org\"}]}";
        for (Retention r : Retention.values())
            for (Subjects s : new Subjects[]{Subjects.ANY, Subjects.UNIQUE_CHECKED}) {
                assertSameAsInline(dir, "person-" + r + s, person, "https://schema.org", r, s);
                assertSameAsInline(dir, "graph-" + r + s, graph, "http://schema.org/", r, s);
            }
    }

    @Test void aProvidedContextEqualToTheNamedOneIsAccepted(@TempDir Path dir) throws IOException {
        Path doc = dir.resolve("d.jsonld");
        Files.writeString(doc, "{\"@context\": \"https://schema.org\", \"@id\": \"http://ex.org/a\", \"name\": \"Ann\"}");
        JsonLdContext provided = ContextParser.load(MINI);
        Result r = new PushdownEngine(provided, Retention.NONE, Subjects.ANY, mini()).run(doc, ALL);
        assertEquals(1, r.size());
    }

    @Test void aProvidedContextThatDiffersFromTheNamedOneIsRefused(@TempDir Path dir) throws IOException {
        Path doc = dir.resolve("d.jsonld");
        Files.writeString(doc, "{\"@context\": \"https://schema.org\", \"@id\": \"http://ex.org/a\", \"name\": \"Ann\"}");
        JsonLdContext other = ContextParser.fromJson("{\"@vocab\": \"http://other.org/\"}");
        assertThrows(UnsupportedJsonLdException.class, () -> new PushdownEngine(other, Retention.NONE, Subjects.ANY, mini()).run(doc, ALL));
    }

    @Test void anUnregisteredUrlIsStillRefused(@TempDir Path dir) throws IOException {
        Path doc = dir.resolve("d.jsonld");
        Files.writeString(doc, "{\"@context\": \"https://example.org/ctx\", \"@id\": \"http://ex.org/a\", \"name\": \"Ann\"}");
        assertThrows(UnsupportedJsonLdException.class, () -> new PushdownEngine(JsonLdContext.NONE, Retention.NONE, Subjects.ANY, mini()).run(doc, ALL));
    }

    // ---- real documents (skipped when the local data is absent) ----

    static final Path SCHEMA = Path.of("data/ctx/schemaorg-raw.jsonld");
    static final Path CC = Path.of("data/cc/CC-MAIN-2026-47");

    /**
     * A sample of the Common Crawl documents that name schema.org as their context: read by us through the
     * registry, and by Jena with the real schema.org context inline. Counts are printed; any disagreement fails.
     */
    @Test void realDocumentsAgreeWithJena(@TempDir Path dir) throws Exception {
        assumeTrue(Files.exists(SCHEMA) && Files.exists(CC.resolve("manifest.jsonl")), "needs data/ctx and data/cc (local only)");
        ContextRegistry reg = ContextRegistry.schemaOrg(SCHEMA);
        JsonObject ctxDoc = JSON.parse(Files.readString(SCHEMA));
        var inlineCtx = ctxDoc.get("@context");
        int wanted = Integer.getInteger("quarser.realDocs", 300);
        Set<String> seen = new HashSet<>();
        int equal = 0, weRefuse = 0, jenaFails = 0, mismatch = 0, tried = 0;
        Map<String, Integer> reasons = new TreeMap<>();
        List<String> bad = new ArrayList<>();
        try (var lines = Files.lines(CC.resolve("manifest.jsonl"))) {
            for (String line : (Iterable<String>) lines::iterator) {
                if (tried >= wanted) break;
                if (!line.contains("\"valid_json\": true") || !line.contains("\"kind\": \"object\"") || !line.contains("\"context_form\": \"string\"")) continue;
                String sha = line.replaceAll(".*\"sha256\": \"([0-9a-f]+)\".*", "$1");
                String url = line.replaceAll(".*\"context_url\": \"([^\"]*)\".*", "$1");
                if (!ContextRegistry.SCHEMA_ORG_URLS.contains(url) || !seen.add(sha)) continue;
                Path file = CC.resolve("docs").resolve(sha.substring(0, 2)).resolve(sha + ".jsonld");
                JsonObject doc;
                try { doc = JSON.parse(Files.readString(file)); } catch (Exception e) { continue; }
                if (!(doc.get("@context") != null && doc.get("@context").isString())) continue;   // the manifest records the first node's form
                tried++;
                Path remote = dir.resolve(sha + ".jsonld"), inline = dir.resolve(sha + "-inline.jsonld");
                Files.copy(file, remote);
                doc.put("@context", inlineCtx);
                Files.writeString(inline, doc.toString());
                Result want;
                try { want = new JenaBaseline().run(inline, ALL); } catch (Exception e) { jenaFails++; continue; }
                try {
                    Result got = new PushdownEngine(JsonLdContext.NONE, Retention.NONE, Subjects.ANY, reg).run(remote, ALL);
                    if (got.rows().equals(want.rows())) equal++; else { mismatch++; bad.add(sha); }
                } catch (UnsupportedJsonLdException e) {
                    weRefuse++;
                    reasons.merge(e.getMessage().replaceAll("'[^']*'", "'..'").replaceAll(" \\(at .*", ""), 1, Integer::sum);
                }
            }
        }
        System.out.printf("real documents: tried %d: equal to Jena %d, refused by us %d, Jena failed %d, mismatches %d%n", tried, equal, weRefuse, jenaFails, mismatch);
        reasons.forEach((k, v) -> System.out.println("  refused " + v + "x: " + k));
        assertEquals(0, mismatch, "documents that disagree with Jena: " + bad);
        assertTrue(tried > 0);
    }
}
