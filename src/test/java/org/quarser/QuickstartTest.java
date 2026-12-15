package org.quarser;

import org.junit.jupiter.api.Test;
import org.quarser.quickstart.Quickstart;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** The tour must keep running and keep telling the truth about what it shows. */
class QuickstartTest {
    @Test
    void theTourRunsAndShowsTheExpectedResults() throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        Quickstart.run(new PrintStream(buf, true, StandardCharsets.UTF_8));
        String out = buf.toString(StandardCharsets.UTF_8);

        assertTrue(out.contains("\"Alice\"  |  \"Bob\"") && out.contains("\"Bob\"  |  \"Carol\""), "who knows whom");
        assertTrue(out.contains("G (retention NONE) has 0 triples"));
        assertTrue(out.contains("Retention NONE: R has 1 row(s), G has 0 triple(s)"));
        assertTrue(out.contains("Retention MATCHED: R has 1 row(s), G has 3 triple(s)"));
        assertTrue(out.contains("Retention ALL: R has 1 row(s), G has 13 triple(s)"));
        assertTrue(out.contains("\"Bob\"  |  \"42\"^^xsd:integer"), "several queries in one pass");
        assertTrue(out.contains("same result as the expanded document: true"), "compact + provided context");
        assertTrue(out.contains("gives the same result: true"), "agrees with Jena");
        assertTrue(out.contains("ASK a person") && out.contains("stopped early: true, triples seen: 4 of 13"), "ASK stops early");
        assertTrue(out.contains("One person's name (LIMIT 1)") && out.contains("stopped early = false"), "LIMIT stops early, unbounded does not");
        assertTrue(out.contains("Same result as the default engine: true"), "star with unique subjects");
        assertTrue(out.contains("default engine: 1 row(s)") && out.contains("UNIQUE_CHECKED: refused")
                && out.contains("plain UNIQUE (no check, cheapest): 0 row(s)"), "the unique-subjects assumption is checked");
        assertTrue(out.contains("Query:    not supported:") && out.contains("Document: keyword @list is not supported"), "refusals");
    }
}
