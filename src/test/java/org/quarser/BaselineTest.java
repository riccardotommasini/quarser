package org.quarser;

import org.apache.jena.query.Query;
import org.apache.jena.query.QueryFactory;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.quarser.baseline.JenaBaseline;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** Harness check: the oracle itself loads the fixture and answers every pattern shape. */
class BaselineTest {
    static final Path DATA = Path.of("src/test/resources/dataset_flattened.jsonld");

    @Test
    void fixtureHas99Triples() {
        Model m = ModelFactory.createDefaultModel();
        RDFDataMgr.read(m, DATA.toUri().toString(), Lang.JSONLD);
        assertEquals(99, m.size());
    }

    @Test
    void allVariablesQueryReturnsEveryTriple() throws Exception {
        Result r = new JenaBaseline().run(DATA, QueryFactory.create("SELECT * { ?s ?p ?o }"));
        assertEquals(99, r.size());
    }

    @ParameterizedTest
    @ValueSource(strings = {"test1.vvv", "test2.vvo", "test3.vpv", "test4.vpo",
                            "test5.svv", "test6.svo", "test7.spv", "test8.spo"})
    void everyShapeQueryParsesAndRuns(String name) throws Exception {
        Query q = QueryFactory.create(Files.readString(Path.of("src/test/resources/queries/" + name + ".sparql")));
        assertNotNull(new JenaBaseline().run(DATA, q));
    }
}
