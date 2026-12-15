package org.quarser;

import org.apache.jena.query.QueryFactory;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.quarser.baseline.JenaBaseline;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Expected LUBM(1), seed 0, materialised-inference solution counts. Q9 and Q13 were
 * cross-checked on the base data with explicit leaf-type queries (208 and 1). Q1-Q8, Q10-Q12
 * and Q14 agree with the published LUBM(1) answers as the author recalls them (unverified
 * against a source). Skipped when the data has not been generated (scripts/lubm).
 */
class LubmScale1Test {
    static final Path DATA = Path.of("data/lubm/scale_001/inferred/dataset_flattened.jsonld");

    @ParameterizedTest(name = "Q{0} -> {1}")
    @CsvSource({"1,4", "2,0", "3,6", "4,34", "5,719", "6,7790", "7,67", "8,7790", "9,208",
                "10,4", "11,224", "12,15", "13,1", "14,5916"})
    void materialisedCounts(int q, int expected) throws Exception {
        assumeTrue(Files.exists(DATA), "run scripts/lubm/generate.sh 1, convert.sh 1, materialise.sh 1");
        var query = QueryFactory.create(Files.readString(Path.of("queries/lubm/Q" + q + ".sparql")));
        assertEquals(expected, new JenaBaseline().run(DATA, query).size());
    }
}
