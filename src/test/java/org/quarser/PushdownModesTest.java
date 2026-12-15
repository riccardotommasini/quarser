package org.quarser;

import org.apache.jena.graph.Graph;
import org.apache.jena.graph.GraphMemFactory;
import org.apache.jena.graph.Node;
import org.apache.jena.graph.Triple;
import org.apache.jena.query.Query;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
import org.apache.jena.sparql.algebra.Algebra;
import org.apache.jena.sparql.algebra.Op;
import org.apache.jena.sparql.algebra.op.OpBGP;
import org.apache.jena.sparql.algebra.op.OpProject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.quarser.baseline.JenaBaseline;
import org.quarser.engine.PushdownEngine;
import org.quarser.engine.Retention;
import org.quarser.jsonld.ContextParser;
import org.quarser.jsonld.JsonLdContext;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Every retention mode against every query set. For each mode and query: R equals Jena's, and G
 * has the property the mode promises (NONE: empty; ALL: the whole parsed graph; MATCHED: exactly the
 * triples that match some pattern, which an independent computation with Jena's own pattern lookup confirms).
 */
class PushdownModesTest {
    static final Path SMALL = PushdownEngineTest.SMALL;
    static final Path LUBM = PushdownEngineTest.LUBM;
    static final Path COMPACT = Path.of("src/test/resources/compact-end.jsonld");

    static PushdownEngine engine(Retention r) { return new PushdownEngine(JsonLdContext.NONE, r); }

    /** The triples of {@code all} that match at least one pattern of the query, found with Jena's own lookup. */
    static Graph expectedMatched(Graph all, Query query) {
        Op op = Algebra.compile(query);
        if (op instanceof OpProject p) op = p.getSubOp();
        Graph out = GraphMemFactory.createDefaultGraph();
        for (Triple t : ((OpBGP) op).getPattern().getList()) {
            Node s = t.getSubject().isVariable() ? Node.ANY : t.getSubject();
            Node p = t.getPredicate().isVariable() ? Node.ANY : t.getPredicate();
            Node o = t.getObject().isVariable() ? Node.ANY : t.getObject();
            assertFalse(repeatedVariable(t), "this oracle does not model a repeated variable inside one pattern: " + t);
            all.find(s, p, o).forEachRemaining(out::add);
        }
        return out;
    }

    static boolean repeatedVariable(Triple t) {
        return (t.getSubject().isVariable() && t.getSubject().equals(t.getPredicate()))
            || (t.getSubject().isVariable() && t.getSubject().equals(t.getObject()))
            || (t.getPredicate().isVariable() && t.getPredicate().equals(t.getObject()));
    }

    /** Asserts the graph promised by {@code mode}, given the whole parsed graph and the queries answered. */
    static void assertGraph(Retention mode, Graph g, Graph all, List<Query> queries, List<Result> results, boolean ground) {
        switch (mode) {
            case NONE -> assertTrue(g.isEmpty(), "NONE keeps nothing");
            case ALL -> {
                assertEquals(all.size(), g.size());
                assertTrue(all.isIsomorphicWith(g), "ALL is the whole graph");
            }
            case MATCHED -> {
                // sufficient: every query, run by Jena on G alone, gives R
                Model m = ModelFactory.createModelForGraph(g);
                for (int i = 0; i < queries.size(); i++)
                    assertEquals(results.get(i).rows(), JenaBaseline.evaluate(m, queries.get(i)).rows(), "Q over G gives R: " + queries.get(i));
                assertTrue(g.size() <= all.size());
                if (ground) {   // exact: the union of what each pattern matches, computed independently
                    Graph expected = GraphMemFactory.createDefaultGraph();
                    for (Query q : queries) expectedMatched(all, q).find().forEachRemaining(expected::add);
                    assertEquals(expected.size(), g.size(), "matched triple count");
                    assertTrue(expected.isIsomorphicWith(g), "G is exactly the triples matching some pattern");
                }
            }
        }
    }

    // ---- the small committed fixture: 25 queries (all shapes and edge cases) ----

    @ParameterizedTest
    @EnumSource(Retention.class)
    void smallDocumentAllQueries(Retention mode) throws IOException {
        Graph all = PushdownEngineTest.parsedByJena(SMALL);
        for (String text : PushdownEngineTest.queries().toList()) {
            Query q = PushdownEngineTest.q(text);
            PushdownEngine.Output out = engine(mode).evaluate(SMALL, q);
            assertEquals(new JenaBaseline().run(SMALL, q).rows(), out.result().rows(), mode + ": " + text);
            // the exact check needs ground triples and no repeated variable; sufficiency is checked for every query
            boolean exact = out.graph().find().toList().stream().noneMatch(t -> t.getSubject().isBlank() || t.getObject().isBlank())
                    && !text.contains("?x ex:self ?x") && !text.contains("?x ?p ?x") && !text.contains("?x ?x ?o");
            assertGraph(mode, out.graph(), all, List.of(q), List.of(out.result()), exact);
        }
    }

    @ParameterizedTest
    @EnumSource(Retention.class)
    void smallDocumentManyQueriesInOnePass(Retention mode) throws IOException {
        List<Query> qs = PushdownEngineTest.queries().map(PushdownEngineTest::q).toList();
        PushdownEngine.MultiOutput out = engine(mode).evaluateAll(SMALL, qs);
        for (int i = 0; i < qs.size(); i++)
            assertEquals(new JenaBaseline().run(SMALL, qs.get(i)).rows(), out.results().get(i).rows(), mode + " Q" + i);
        assertGraph(mode, out.graph(), PushdownEngineTest.parsedByJena(SMALL), qs, out.results(), false);
    }

    // ---- LUBM scale 1, materialised: Q1-Q14 singly and together ----

    static Model jenaModel;
    static final Map<Integer, Result> JENA = new HashMap<>();

    static void loadOracle() {
        assumeTrue(Files.exists(LUBM), "generate LUBM first (scripts/lubm)");
        if (jenaModel == null) {
            jenaModel = ModelFactory.createDefaultModel();
            RDFDataMgr.read(jenaModel, LUBM.toUri().toString(), Lang.JSONLD);
            for (int n = 1; n <= 14; n++) JENA.put(n, JenaBaseline.evaluate(jenaModel, PushdownEngineTest.lubm(n)));
        }
    }

    @ParameterizedTest
    @EnumSource(Retention.class)
    void lubmEachQuerySeparately(Retention mode) throws IOException {
        loadOracle();
        Graph all = jenaModel.getGraph();
        for (int n = 1; n <= 14; n++) {
            Query q = PushdownEngineTest.lubm(n);
            PushdownEngine.Output out = engine(mode).evaluate(LUBM, q);
            assertEquals(JENA.get(n).rows(), out.result().rows(), mode + " LUBM Q" + n);
            assertGraph(mode, out.graph(), all, List.of(q), List.of(out.result()), true);
        }
    }

    @ParameterizedTest
    @EnumSource(Retention.class)
    void lubmAllFourteenInOnePass(Retention mode) throws IOException {
        loadOracle();
        List<Query> qs = IntStream.rangeClosed(1, 14).mapToObj(PushdownEngineTest::lubm).toList();
        PushdownEngine.MultiOutput out = engine(mode).evaluateAll(LUBM, qs);
        for (int n = 1; n <= 14; n++)
            assertEquals(JENA.get(n).rows(), out.results().get(n - 1).rows(), mode + " LUBM Q" + n);
        assertGraph(mode, out.graph(), jenaModel.getGraph(), qs, out.results(), true);
    }

    @Test
    void lubmMatchedOfManyEqualsTheUnionOfMatchedOfEach() throws IOException {
        loadOracle();
        List<Query> qs = IntStream.rangeClosed(1, 14).mapToObj(PushdownEngineTest::lubm).toList();
        Graph together = engine(Retention.MATCHED).evaluateAll(LUBM, qs).graph();
        Graph union = GraphMemFactory.createDefaultGraph();
        for (Query q : qs) engine(Retention.MATCHED).evaluate(LUBM, q).graph().find().forEachRemaining(union::add);
        assertEquals(union.size(), together.size());
        assertTrue(union.isIsomorphicWith(together));
    }

    @Test
    void lubmRetentionOrdersTheGraphSizes() throws IOException {
        loadOracle();
        for (int n : new int[]{1, 9, 14}) {
            Query q = PushdownEngineTest.lubm(n);
            long none = engine(Retention.NONE).evaluate(LUBM, q).graph().size();
            long matched = engine(Retention.MATCHED).evaluate(LUBM, q).graph().size();
            long all = engine(Retention.ALL).evaluate(LUBM, q).graph().size();
            assertEquals(0, none);
            assertTrue(0 < matched && matched < all, "Q" + n + ": NONE 0 < MATCHED " + matched + " < ALL " + all);
        }
    }

    // ---- a compact document with a provided context ----

    @ParameterizedTest
    @EnumSource(Retention.class)
    void compactDocumentWithProvidedContext(Retention mode) throws IOException {
        JsonLdContext ctx = ContextParser.load(Path.of("src/test/resources/compact.context.json"));
        Graph all = PushdownEngineTest.parsedByJena(COMPACT);
        List<Query> qs = Stream.of("SELECT * { ?s ex:name ?n }", "SELECT * { ?s ex:knows ?o }", "SELECT * { ?s a ex:Person }",
                "SELECT * { ?s ?p ?o }", "SELECT * { ?s ex:age ?a }").map(PushdownEngineTest::q).toList();
        for (Query q : qs) {
            PushdownEngine.Output out = new PushdownEngine(ctx, mode).evaluate(COMPACT, q);
            assertEquals(new JenaBaseline().run(COMPACT, q).rows(), out.result().rows(), mode + ": " + q);
            assertGraph(mode, out.graph(), all, List.of(q), List.of(out.result()), false);
        }
    }

    private static class Stream { static java.util.stream.Stream<String> of(String... s) { return java.util.stream.Stream.of(s); } }
}
