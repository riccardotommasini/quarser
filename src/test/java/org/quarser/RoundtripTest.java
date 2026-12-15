package org.quarser;

import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** The generated JSON-LD must carry exactly the triples of the N-Triples it was written with. Skipped if data is absent. */
class RoundtripTest {
    @Test
    void lubmScale1JsonLdEqualsNTriples() {
        Path dir = Path.of("data/lubm/scale_001/jsonld");
        assumeTrue(Files.exists(dir.resolve("dataset.nt")) && Files.exists(dir.resolve("dataset_flattened.jsonld")),
                "run scripts/lubm first");
        Model nt = ModelFactory.createDefaultModel(), js = ModelFactory.createDefaultModel();
        RDFDataMgr.read(nt, dir.resolve("dataset.nt").toUri().toString(), Lang.NTRIPLES);
        RDFDataMgr.read(js, dir.resolve("dataset_flattened.jsonld").toUri().toString(), Lang.JSONLD);
        assertEquals(nt.size(), js.size());
        assertEquals(true, nt.isIsomorphicWith(js), "graphs differ");
    }
}
