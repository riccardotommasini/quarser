package org.quarser.bench;

import org.quarser.contenders.Contenders;
import org.quarser.contenders.Rdf4jContender;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.quarser.Result;

import java.nio.file.Files;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** The RDF4J contender must return exactly Jena's rows, or its timings mean nothing. */
class Rdf4jContenderTest {
    @Test
    void agreesWithJenaOnLubmScale1AllQueries() throws Exception {
        var file = Workloads.file("1");
        Assumptions.assumeTrue(Files.exists(file), "LUBM scale 1 not generated");
        var qs = Workloads.workload("ALL14");
        List<Result> jena = Contenders.run("jena", file, qs);
        List<Result> rdf4j = Contenders.run("rdf4j", file, qs);
        assertEquals(jena.size(), rdf4j.size());
        for (int i = 0; i < jena.size(); i++) {
            assertEquals(jena.get(i).rows(), rdf4j.get(i).rows(), "Q" + (i + 1));
        }
        assertFalse(rdf4j.get(8).rows().isEmpty(), "Q9 must be non-empty, or the check is vacuous");
    }
}
