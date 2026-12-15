package org.quarser;

import org.apache.jena.query.Query;
import org.apache.jena.query.QueryFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.quarser.baseline.JenaBaseline;
import org.quarser.engine.PushdownEngine;
import org.quarser.engine.PushdownEngine.MultiOutput;
import org.quarser.engine.PushdownEngine.Output;
import org.quarser.engine.Retention;
import org.quarser.jsonld.JsonLdContext;
import org.quarser.parse.JsonLdTripleReader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.quarser.PushdownEngineTest.*;

/**
 * ASK and LIMIT. ASK must equal Jena's boolean. LIMIT k has no single right answer without ORDER BY, so the
 * check is: exactly min(k, total) rows, and every row belongs to the full result (as a multiset). Where the
 * answer is bounded, parsing must actually stop early.
 */
class PushdownEarlyExitTest {
    static PushdownEngine engine(Retention r) { return new PushdownEngine(JsonLdContext.NONE, r); }

    static void assertValidLimit(Path file, String select, int k, PushdownEngine e) throws IOException {
        Result full = new JenaBaseline().run(file, QueryFactory.create(select));
        Result got = e.run(file, QueryFactory.create(select + " LIMIT " + k));
        assertEquals(full.vars(), got.vars());
        assertEquals(Math.min(k, full.size()), got.size(), "row count for LIMIT " + k + ": " + select);
        Map<String, Long> avail = full.rows().stream().collect(Collectors.groupingBy(x -> x, Collectors.counting()));
        for (String row : got.rows()) {
            Long n = avail.get(row);
            assertTrue(n != null && n > 0, "row not in the full result (or too many copies): [" + row + "] for " + select);
            avail.put(row, n - 1);
        }
    }

    // ---- ASK ----

    @ParameterizedTest
    @ValueSource(strings = {
            "ASK { ?s ex:name ?n }", "ASK { ?s ex:name \"Nobody\" }", "ASK { ex:a ex:knows ex:b }", "ASK { ex:a ex:knows ex:c }",
            "ASK { ?x a ex:Person . ?x ex:knows ?y . ?y ex:name ?n }", "ASK { ?x ex:knows ?y . ?y ex:knows ?x }",
            "ASK { ?x ex:self ?x }", "ASK { ?x ex:self ?a . ?y ex:loop ?b }", "ASK { ?s ex:age 31 }"})
    void askMatchesJena(String query) throws IOException {
        for (Retention r : Retention.values()) assertSameAsJena(SMALL, q(query), engine(r));
    }

    // ---- LIMIT ----

    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT * { ?s ?p ?o }", "SELECT * { ?s ex:name ?n }", "SELECT ?y { ?x ex:knows ?y }",
            "SELECT * { ?x a ex:Person . ?x ex:knows ?y . ?y ex:name ?n }", "SELECT * { ?x ex:self ?a . ?y ex:loop ?b }",
            "SELECT * { ?s ex:age 31 }"})
    void limitReturnsValidRows(String select) throws IOException {
        for (int k : new int[]{0, 1, 2, 3, 100})
            for (Retention r : Retention.values()) assertValidLimit(SMALL, PushdownEngineTest.EX + select, k, engine(r));
    }

    // ---- early exit really happens ----

    private static long totalTriples(Path file) throws IOException {
        try (var in = Files.newInputStream(file)) { return JsonLdTripleReader.read(in, (s, p, o) -> {}); }
    }

    @Test
    void askStopsAtTheFirstWitness() throws IOException {
        Output o = engine(Retention.NONE).evaluate(SMALL, q("ASK { ?s ex:name ?n }"));
        assertTrue(o.stoppedEarly());
        assertTrue(o.triplesSeen() < totalTriples(SMALL), "should stop before the end of the document");
        assertEquals(List.of("true"), o.result().rows());
    }

    @Test
    void anAskWithNoWitnessReadsEverything() throws IOException {
        Output o = engine(Retention.NONE).evaluate(SMALL, q("ASK { ?s ex:name \"Nobody\" }"));
        assertFalse(o.stoppedEarly());
        assertEquals(totalTriples(SMALL), o.triplesSeen());
        assertEquals(List.of("false"), o.result().rows());
    }

    @Test
    void unboundedQueryInTheSetPreventsEarlyExit() throws IOException {
        MultiOutput m = engine(Retention.NONE).evaluateAll(SMALL, List.of(q("ASK { ?s ex:name ?n }"), q("SELECT * { ?s ex:name ?n }")));
        assertFalse(m.stoppedEarly());
        assertEquals(totalTriples(SMALL), m.triplesSeen());
        assertEquals(List.of("true"), m.results().get(0).rows());
        assertTrue(m.results().get(1).size() > 1);
    }

    @Test
    void boundedQueriesTogetherStopOnceAllAreAnswered() throws IOException {
        MultiOutput m = engine(Retention.NONE).evaluateAll(SMALL, List.of(q("ASK { ?s ex:name ?n }"), q("SELECT * { ?s ex:age ?a } LIMIT 1")));
        assertTrue(m.stoppedEarly());
        assertEquals(List.of("true"), m.results().get(0).rows());
        assertEquals(1, m.results().get(1).size());
    }

    @Test
    void limitZeroNeedsNoParsing() throws IOException {
        Output o = engine(Retention.NONE).evaluate(SMALL, q("SELECT * { ?s ex:name ?n } LIMIT 0"));
        assertEquals(0, o.result().size());
        assertEquals(0, o.triplesSeen());
    }

    @ParameterizedTest
    @EnumSource(Retention.class)
    void retentionAfterAnEarlyStopIsWhatWasParsed(Retention r) throws IOException {
        Output o = engine(r).evaluate(SMALL, q("ASK { ?s ex:name ?n }"));
        assertTrue(o.stoppedEarly());
        switch (r) {
            case NONE -> assertEquals(0, o.graph().size());
            case MATCHED -> assertTrue(o.graph().size() >= 1 && o.graph().size() <= o.triplesSeen());
            case ALL -> assertTrue(o.graph().size() >= 1 && o.graph().size() <= o.triplesSeen());
        }
    }

    // ---- LUBM ----

    @ParameterizedTest(name = "LUBM Q{0}")
    @ValueSource(ints = {1, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14})
    void lubmAskAndLimit(int n) throws IOException {
        assumeTrue(Files.exists(LUBM), "generate LUBM first (scripts/lubm)");
        Query sel = lubm(n);
        Query ask = sel.cloneQuery();
        ask.setQueryAskType();
        assertSameAsJena(LUBM, ask, engine(Retention.NONE));
        for (int k : new int[]{1, 7, 1000})
            assertValidLimit(LUBM, sel.toString(), k, engine(Retention.NONE));
    }

    @Test
    void lubmEarlyExitSavesParsing() throws IOException {
        assumeTrue(Files.exists(LUBM), "generate LUBM first (scripts/lubm)");
        long total = totalTriples(LUBM);
        for (int n : new int[]{14, 9, 6}) {
            Output o = engine(Retention.NONE).evaluate(LUBM, QueryFactory.create(lubm(n).toString() + " LIMIT 1"));
            assertTrue(o.stoppedEarly(), "Q" + n);
            assertEquals(1, o.result().size());
            System.out.printf("LUBM(1) Q%d LIMIT 1: parsed %d of %d triples (%.2f%%)%n", n, o.triplesSeen(), total, 100.0 * o.triplesSeen() / total);
            assertTrue(o.triplesSeen() < total / 2, "Q" + n + " should stop well before the end");
        }
    }
}
