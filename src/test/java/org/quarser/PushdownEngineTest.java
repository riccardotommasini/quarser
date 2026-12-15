package org.quarser;

import org.apache.jena.graph.Graph;
import org.apache.jena.graph.GraphMemFactory;
import org.apache.jena.query.Query;
import org.apache.jena.query.QueryFactory;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.quarser.baseline.JenaBaseline;
import org.quarser.engine.PushdownEngine;
import org.quarser.engine.PushdownEngine.MultiOutput;
import org.quarser.engine.PushdownEngine.Output;
import org.quarser.engine.Retention;
import org.quarser.engine.UnsupportedQueryException;
import org.quarser.jsonld.ContextParser;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** The pushdown engine must return exactly Jena's result for every supported query (Jena is the oracle). */
class PushdownEngineTest {
    static final Path SMALL = Path.of("src/test/resources/bind-small.jsonld");
    static final String EX = "PREFIX ex: <http://ex.org/>\n";

    static Query q(String where) { return QueryFactory.create(EX + where); }

    static void assertSameAsJena(Path file, Query query, PushdownEngine engine) throws IOException {
        Result expected = new JenaBaseline().run(file, query);
        Result actual = engine.run(file, query);
        assertEquals(expected.vars(), actual.vars());
        assertEquals(expected.rows(), actual.rows(), "rows differ for: " + query);
    }

    // The eight pattern shapes, then the cases that went wrong in earlier variants or are easy to get wrong.
    static Stream<String> queries() {
        return Stream.of(
            "SELECT * { ?s ?p ?o }",                                                    // vvv
            "SELECT * { ?s ?p ex:a }",                                                  // vvo
            "SELECT * { ?s ex:name ?o }",                                               // vpv
            "SELECT * { ?s a ex:Person }",                                              // vpo
            "SELECT * { ex:a ?p ?o }",                                                  // svv
            "SELECT * { ex:a ?p ex:b }",                                                // svo
            "SELECT * { ex:a ex:knows ?o }",                                            // spv
            "SELECT * { ex:a ex:knows ex:b }",                                          // spo, one match
            "SELECT * { ex:a ex:knows ex:c }",                                          // spo, no match
            "SELECT * { ?x ex:self ?x }",                                               // same variable twice
            "SELECT * { ?x ?p ?x }",                                                    // same variable, s and o
            "SELECT * { ?x ?x ?o }",                                                    // same variable, s and p
            "SELECT * { ex:c ex:name ?n }",                                             // statement stated twice: one row
            "SELECT * { ?s ex:name \"Alice\" }",                                        // literal constant
            "SELECT * { ?s ex:age 30 }",                                                // typed literal constant
            "SELECT * { ?s ex:age 31 }",                                                // literal that is absent
            "SELECT * { ?x a ex:Person . ?x ex:knows ?y . ?y ex:name ?n }",             // join
            "SELECT * { ?x ex:knows ?y . ?y ex:knows ?z }",                             // chain, through blank nodes too
            "SELECT * { ?x ex:knows ?y . ?y ex:knows ?x }",                             // cycle
            "SELECT * { ?x ex:self ?a . ?y ex:loop ?b }",                               // cross product
            "SELECT ?y { ?x ex:knows ?y }",                                             // projection keeps duplicates
            "SELECT ?x ?zz { ?x a ex:Person }",                                         // projected variable no pattern binds
            "SELECT * { ?x ex:knows ?y . ?x ex:knows ?y }",                             // the same pattern twice
            "SELECT * { ?s ex:name ?n . ex:a ex:knows ex:b }",                          // ground pattern next to a variable one
            "SELECT * { ?s ex:name ?n . ex:a ex:knows ex:nobody }"                      // ground pattern that fails
        );
    }

    @ParameterizedTest
    @MethodSource("queries")
    void matchesJenaOnTheSmallDocument(String query) throws IOException {
        assertSameAsJena(SMALL, q(query), new PushdownEngine());
    }

    @ParameterizedTest
    @ValueSource(strings = {"NONE", "MATCHED", "ALL"})
    void theResultDoesNotDependOnRetention(String r) throws IOException {
        for (String query : queries().toList())
            assertSameAsJena(SMALL, q(query), new PushdownEngine(org.quarser.jsonld.JsonLdContext.NONE, Retention.valueOf(r)));
    }

    // ---- retention: the graph G ----

    static final String JOIN = "SELECT * { ?x a ex:Person . ?x ex:knows ?y . ?y ex:name ?n }";

    static Graph parsedByJena(Path file) {
        Graph g = GraphMemFactory.createDefaultGraph();
        RDFDataMgr.read(g, file.toUri().toString(), Lang.JSONLD);
        return g;
    }

    @Test
    void retentionNoneKeepsNothing() throws IOException {
        Output out = new PushdownEngine(org.quarser.jsonld.JsonLdContext.NONE, Retention.NONE).evaluate(SMALL, q(JOIN));
        assertTrue(out.graph().isEmpty());
        assertTrue(out.result().size() > 0, "the result must still be there");
    }

    @Test
    void retentionAllKeepsTheWholeGraph() throws IOException {
        Output out = new PushdownEngine(org.quarser.jsonld.JsonLdContext.NONE, Retention.ALL).evaluate(SMALL, q(JOIN));
        assertTrue(parsedByJena(SMALL).isIsomorphicWith(out.graph()));
    }

    @Test
    void retentionMatchedKeepsASufficientSubgraph() throws IOException {
        Query query = q(JOIN);
        Output matched = new PushdownEngine(org.quarser.jsonld.JsonLdContext.NONE, Retention.MATCHED).evaluate(SMALL, query);
        Graph all = new PushdownEngine(org.quarser.jsonld.JsonLdContext.NONE, Retention.ALL).evaluate(SMALL, query).graph();
        assertTrue(matched.graph().size() > 0 && matched.graph().size() < all.size(), "a strict, non-empty subgraph");
        // two separate parses give anonymous blank nodes different identities, so compare ground triples only
        matched.graph().find().forEachRemaining(t -> {
            if (!t.getSubject().isBlank() && !t.getObject().isBlank()) assertTrue(all.contains(t), "subset of G: " + t);
        });
        // sufficient: Q over the matched subgraph alone gives the same result R
        Result again = JenaBaseline.evaluate(ModelFactory.createModelForGraph(matched.graph()), query);
        assertEquals(matched.result().rows(), again.rows());
    }

    // ---- several queries in one pass ----

    @Test
    void severalQueriesInOnePassEqualTheSeparateRuns() throws IOException {
        List<Query> qs = queries().map(PushdownEngineTest::q).toList();
        MultiOutput multi = new PushdownEngine().evaluateAll(SMALL, qs);
        for (int i = 0; i < qs.size(); i++)
            assertEquals(new PushdownEngine().run(SMALL, qs.get(i)).rows(), multi.results().get(i).rows(), "query " + i);
    }

    // ---- compact documents with a provided context ----

    @Test
    void worksWithAProvidedContext() throws IOException {
        var ctx = ContextParser.load(Path.of("src/test/resources/compact.context.json"));
        PushdownEngine engine = new PushdownEngine(ctx, Retention.NONE);
        Path doc = Path.of("src/test/resources/compact-end.jsonld");
        for (String query : List.of("SELECT * { ?s ex:name ?n }", "SELECT * { ?s ex:knows ?o }", "SELECT * { ?s a ex:Person }",
                "SELECT * { ?s ?p ?o }", "SELECT * { ?s ex:age ?a }"))
            assertSameAsJena(doc, q(query), engine);
    }

    // ---- what it must refuse ----

    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT * { ?s ex:name ?n OPTIONAL { ?s ex:age ?a } }",
            "SELECT * { ?s ex:name ?n FILTER (?n != \"x\") }",
            "SELECT DISTINCT ?s { ?s ex:name ?n }",
            "SELECT * { { ?s ex:name ?n } UNION { ?s ex:age ?n } }",
            "SELECT * { ?s ex:name ?n } OFFSET 1",
            "SELECT * { ?s ex:name ?n } LIMIT 1 OFFSET 1",
            "SELECT * { ?s ex:name ?n } ORDER BY ?n",
            "SELECT * { ?s ex:knows+ ?o }",
            "SELECT (COUNT(*) AS ?c) { ?s ex:name ?n }",
            "SELECT * { }",
            "ASK { ?s ex:name ?n FILTER (?n != \"x\") }",
            "CONSTRUCT { ?s ex:p ?n } WHERE { ?s ex:name ?n }",
            "SELECT * { VALUES ?s { ex:a } ?s ex:name ?n }"})
    void refusesWhatItDoesNotEvaluate(String query) {
        assertThrows(UnsupportedQueryException.class, () -> new PushdownEngine().run(SMALL, q(query)), query);
    }

    // ---- LUBM (skipped when the data has not been generated) ----

    static final Path LUBM_RAW = Path.of("data/lubm/scale_001/jsonld/dataset_flattened.jsonld");
    static final Path LUBM = Path.of("data/lubm/scale_001/inferred/dataset_flattened.jsonld");

    static Query lubm(int n) {
        try { return QueryFactory.create(Files.readString(Path.of("queries/lubm/Q" + n + ".sparql"))); }
        catch (IOException e) { throw new RuntimeException(e); }
    }

    @ParameterizedTest(name = "LUBM Q{0}")
    @ValueSource(ints = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14})
    void lubmQueriesMatchJena(int n) throws IOException {
        assumeTrue(Files.exists(LUBM), "generate LUBM first (scripts/lubm)");
        assertSameAsJena(LUBM, lubm(n), new PushdownEngine());
    }

    @Test
    void lubmAllFourteenInOnePassMatchJena() throws IOException {
        assumeTrue(Files.exists(LUBM), "generate LUBM first (scripts/lubm)");
        List<Query> qs = IntStream.rangeClosed(1, 14).mapToObj(PushdownEngineTest::lubm).toList();
        MultiOutput multi = new PushdownEngine().evaluateAll(LUBM, qs);
        for (int i = 0; i < 14; i++)
            assertEquals(new JenaBaseline().run(LUBM, qs.get(i)).rows(), multi.results().get(i).rows(), "Q" + (i + 1));
    }

    @Test
    void lubmMatchedSubgraphIsMuchSmallerAndSufficient() throws IOException {
        assumeTrue(Files.exists(LUBM), "generate LUBM first (scripts/lubm)");
        Query query = lubm(9);
        Output out = new PushdownEngine(org.quarser.jsonld.JsonLdContext.NONE, Retention.MATCHED).evaluate(LUBM, query);
        long total = parsedByJena(LUBM).size();
        assertTrue(out.graph().size() < total / 2, "matched " + out.graph().size() + " of " + total);
        assertEquals(out.result().rows(), JenaBaseline.evaluate(ModelFactory.createModelForGraph(out.graph()), query).rows());
    }
}
