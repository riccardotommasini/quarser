package org.quarser;

import org.apache.jena.query.Query;
import org.apache.jena.query.QueryFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.quarser.baseline.JenaBaseline;
import org.quarser.engine.PushdownEngine;
import org.quarser.engine.PushdownEngine.Output;
import org.quarser.engine.Retention;
import org.quarser.engine.Subjects;
import org.quarser.jsonld.JsonLdContext;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.quarser.PushdownEngineTest.*;

/**
 * Star evaluation at node close ({@link Subjects#UNIQUE}) must give exactly Jena's result wherever each subject is
 * described in one place, and the checked mode must refuse a document where that is false.
 */
class PushdownStarTest {
    static final Path FLAT = Path.of("src/test/resources/dataset_flattened.jsonld");
    static final Path UNIQUE_DOC = Path.of("src/test/resources/star-unique.jsonld");
    static final Path REPEATED_DOC = Path.of("src/test/resources/star-repeated-subject.jsonld");

    static PushdownEngine engine(Retention r, Subjects s) { return new PushdownEngine(JsonLdContext.NONE, r, s); }

    static List<String> starQueries() {
        return List.of(
            "SELECT * { ?x a ex:Person . ?x ex:name ?n }",
            "SELECT * { ?x a ex:Person . ?x ex:name ?n . ?x ex:age ?a }",
            "SELECT * { ?x ex:knows ?y . ?x ex:likes ?y }",                       // two slots share a non-subject variable
            "SELECT * { ?x ex:knows ?y . ?x ex:likes ?z }",                       // a star that multiplies
            "SELECT * { ?x ex:knows ?y . ?y ex:name ?n }",                        // no star: plain join
            "SELECT * { ?x a ex:Person . ?x ex:knows ?y . ?y a ex:Person . ?y ex:name ?n }",  // two stars joined
            "SELECT * { ?x ?p ex:b . ?x ex:name ?n }",                            // variable predicate inside a star
            "SELECT * { ?x ex:name ?n . ?x ex:name ?m }",                         // the same pattern twice
            "SELECT * { ?x ex:self ?x . ?x ex:name ?n }",                         // repeated variable inside a slot
            "SELECT * { ?x ex:name ?n . ?x ex:age 31 }",                          // a slot that never matches
            "SELECT ?n { ?x ex:name ?n . ?x ex:age ?a }",                         // projection
            "SELECT * { ?x a ex:Person . ?x ex:name ?n . ex:a ex:knows ?x }");   // a star plus a constant-subject pattern
    }

    @ParameterizedTest
    @MethodSource("starQueries")
    void starsMatchJena(String query) throws IOException {
        for (Retention r : Retention.values()) assertSameAsJena(UNIQUE_DOC, q(query), engine(r, Subjects.UNIQUE_CHECKED));
    }

    @ParameterizedTest
    @MethodSource("org.quarser.PushdownEngineTest#queries")
    void everyExistingQueryStillMatchesJenaOnUniqueData(String query) throws IOException {
        assertSameAsJena(UNIQUE_DOC, q(query), engine(Retention.NONE, Subjects.UNIQUE_CHECKED));
    }

    @Test
    void checkedModeRefusesASubjectDescribedTwice() {
        Query query = q("SELECT * { ?x ex:name ?n . ?x ex:age ?a }");
        assertThrows(IllegalStateException.class, () -> engine(Retention.NONE, Subjects.UNIQUE_CHECKED).run(REPEATED_DOC, query));
    }

    @Test
    void theAssumptionIsReallyNeeded() throws IOException {
        // On the same document the trusted mode loses the solution that the batch join finds. This documents the risk.
        Query query = q("SELECT * { ?x ex:name ?n . ?x ex:age ?a }");
        Result truth = new PushdownEngine().run(REPEATED_DOC, query);
        assertEquals(new JenaBaseline().run(REPEATED_DOC, query).rows(), truth.rows());
        assertTrue(truth.size() > 0);
        Result trusted = engine(Retention.NONE, Subjects.UNIQUE).run(REPEATED_DOC, query);
        assertNotEquals(truth.rows(), trusted.rows());
    }

    @Test
    void severalQueriesInOnePass() throws IOException {
        List<Query> qs = List.of(q(starQueries().get(1)), q(starQueries().get(5)), q("SELECT * { ?s ex:name ?n }"));
        var m = engine(Retention.NONE, Subjects.UNIQUE_CHECKED).evaluateAll(UNIQUE_DOC, qs);
        for (int i = 0; i < qs.size(); i++) assertEquals(new JenaBaseline().run(UNIQUE_DOC, qs.get(i)).rows(), m.results().get(i).rows());
    }

    @ParameterizedTest
    @ValueSource(strings = {"ASK { ?x ex:name ?n . ?x ex:age ?a }", "ASK { ?x ex:name ?n . ?x ex:age 31 }"})
    void askWithAStar(String query) throws IOException {
        assertSameAsJena(UNIQUE_DOC, q(query), engine(Retention.NONE, Subjects.UNIQUE_CHECKED));
    }

    @Test
    void limitWithAStarStopsEarly() throws IOException {
        Output o = engine(Retention.NONE, Subjects.UNIQUE_CHECKED).evaluate(UNIQUE_DOC, q("SELECT * { ?x ex:name ?n . ?x ex:age ?a } LIMIT 1"));
        assertEquals(1, o.result().size());
        assertTrue(o.stoppedEarly());
    }

    @ParameterizedTest
    @EnumSource(Retention.class)
    void matchedGraphStillReanswersTheQuery(Retention r) throws IOException {
        if (r == Retention.NONE) return;
        Query query = q("SELECT * { ?x a ex:Person . ?x ex:knows ?y . ?x ex:name ?n }");
        Output o = engine(r, Subjects.UNIQUE_CHECKED).evaluate(UNIQUE_DOC, query);
        Result again = JenaBaseline.evaluate(org.apache.jena.rdf.model.ModelFactory.createModelForGraph(o.graph()), query);
        assertEquals(o.result().rows(), again.rows());
    }

    // ---- LUBM (flattened, unique subjects) ----

    @ParameterizedTest(name = "LUBM Q{0}")
    @ValueSource(ints = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14})
    void lubmStarsMatchJena(int n) throws IOException {
        assumeTrue(Files.exists(LUBM), "generate LUBM first (scripts/lubm)");
        assertSameAsJena(LUBM, lubm(n), engine(Retention.NONE, Subjects.UNIQUE_CHECKED));
    }

    @Test
    void lubmFourteenQueriesInOnePass() throws IOException {
        assumeTrue(Files.exists(LUBM), "generate LUBM first (scripts/lubm)");
        List<Query> qs = java.util.stream.IntStream.rangeClosed(1, 14).mapToObj(PushdownEngineTest::lubm).toList();
        var star = engine(Retention.NONE, Subjects.UNIQUE_CHECKED).evaluateAll(LUBM, qs);
        var batch = new PushdownEngine().evaluateAll(LUBM, qs);
        for (int i = 0; i < 14; i++) assertEquals(batch.results().get(i).rows(), star.results().get(i).rows(), "Q" + (i + 1));
    }
}
