package org.quarser.bench;

import org.quarser.contenders.Contenders;
import org.quarser.contenders.StreamRdfContender;
import org.apache.jena.graph.Graph;
import org.apache.jena.graph.GraphMemFactory;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFParser;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.quarser.Result;

import java.nio.file.Files;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The N-Triples contenders must return Jena's rows, and the filter must really filter. */
class StreamRdfContenderTest {
    private static final String SCALE = "1";

    @Test
    void bothContendersAgreeWithJenaOnAllFourteenQueries() throws Exception {
        var file = Workloads.file(SCALE);
        Assumptions.assumeTrue(Files.exists(file) && Files.exists(StreamRdfContender.ntFile(file)), "LUBM scale 1 not generated");
        var qs = Workloads.workload("ALL14");
        List<Result> jena = Contenders.run("jena", file, qs);
        for (String c : List.of("ntGraph", "ntFilter")) {
            List<Result> got = Contenders.run(c, file, qs);
            for (int i = 0; i < jena.size(); i++) assertEquals(jena.get(i).rows(), got.get(i).rows(), c + " Q" + (i + 1));
        }
        assertFalse(jena.get(8).rows().isEmpty(), "Q9 must be non-empty, or the check is vacuous");
    }

    @Test
    void filterKeepsOnlyMatchingTriples() {
        var file = Workloads.file(SCALE);
        Assumptions.assumeTrue(Files.exists(StreamRdfContender.ntFile(file)), "LUBM scale 1 not generated");
        Graph all = GraphMemFactory.createDefaultGraph();
        RDFParser.create().source(StreamRdfContender.ntFile(file)).lang(Lang.NTRIPLES).parse(all);
        for (String w : List.of("Q1", "Q14", "ALL14")) {
            Graph kept = GraphMemFactory.createDefaultGraph();
            var f = new StreamRdfContender.PatternFilter(Workloads.workload(w), kept);
            all.find().forEachRemaining(f::triple);
            assertTrue(kept.size() > 0, w + " kept nothing");
            assertTrue(kept.size() < all.size(), w + " kept everything: the filter does nothing");
        }
    }

    @Test
    void orderedFileHasTheSameTriplesAsTheOriginalInReaderOrder() throws Exception {
        var file = Workloads.file(SCALE);
        var ordered = StreamRdfContender.ntFile(file);
        Assumptions.assumeTrue(Files.exists(ordered), "run scripts/bench/ordered-nt.sh 1");
        Graph a = GraphMemFactory.createDefaultGraph(), b = GraphMemFactory.createDefaultGraph();
        RDFParser.create().source(ordered).lang(Lang.NTRIPLES).parse(a);
        RDFParser.create().source(file.resolveSibling("dataset.nt")).lang(Lang.NTRIPLES).parse(b);
        assertTrue(a.isIsomorphicWith(b), "same triples as the original N-Triples");
        // first 2000 triples in the same sequence as the JSON-LD reader emits them
        List<org.apache.jena.graph.Triple> fromReader = new java.util.ArrayList<>(), fromFile = new java.util.ArrayList<>();
        try (var in = Files.newInputStream(file)) {
            org.quarser.parse.JsonLdTripleReader.read(in, (s, p, o) -> {
                if (fromReader.size() >= 2000) throw org.quarser.parse.StopParsing.INSTANCE;
                fromReader.add(org.apache.jena.graph.Triple.create(s, p, o));
            });
        } catch (org.quarser.parse.StopParsing stop) { /* enough */ }
        try {
            RDFParser.create().source(ordered).lang(Lang.NTRIPLES).parse(new org.apache.jena.riot.system.StreamRDFBase() {
                @Override public void triple(org.apache.jena.graph.Triple t) {
                    if (fromFile.size() >= 2000) throw org.quarser.parse.StopParsing.INSTANCE;
                    fromFile.add(t);
                }
            });
        } catch (org.quarser.parse.StopParsing stop) { /* enough */ }
        assertEquals(fromReader, fromFile);
    }

    // ---- early stop ----

    private static long ntLines() throws Exception {
        try (var lines = Files.lines(StreamRdfContender.ntFile(Workloads.file(SCALE)))) { return lines.count(); }
    }

    /** A bounded workload with an answer must give a valid answer and stop well before the end of the file. */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"Q1-L1", "Q9-L1", "Q14-L1", "Q14-L50", "Q1-ASK", "Q9-ASK", "Q14-ASK"})
    void boundedQueriesStopEarlyWithAValidAnswer(String workload) throws Exception {
        var file = Workloads.file(SCALE);
        Assumptions.assumeTrue(Files.exists(StreamRdfContender.ntFile(file)), "LUBM scale 1 not generated");
        var qs = Workloads.workload(workload);
        List<Result> full = Contenders.run("jena", file, Contenders.unlimited(qs));
        long total = ntLines();
        for (String c : List.of("ntGraph", "ntFilter")) {
            List<Result> got = Contenders.run(c, file, qs);
            for (int i = 0; i < qs.size(); i++) Contenders.checkAnswer(qs.get(i), full.get(i), got.get(i), c + " " + workload);
            assertTrue(StreamRdfContender.lastTriplesSeen < total / 2,
                    c + " " + workload + " parsed " + StreamRdfContender.lastTriplesSeen + " of " + total + ": did not stop early");
        }
    }

    /** No witness (Q2 has no answer at LUBM(1)) or an unbounded query in the pass: the whole file must be read. */
    @Test
    void readsEverythingWhenNothingCanStop() throws Exception {
        var file = Workloads.file(SCALE);
        Assumptions.assumeTrue(Files.exists(StreamRdfContender.ntFile(file)), "LUBM scale 1 not generated");
        long total = ntLines();
        var noWitness = Workloads.workload("Q2-ASK");
        var mixed = new java.util.ArrayList<>(Workloads.workload("Q14-ASK"));
        mixed.addAll(Workloads.workload("Q1"));
        for (String c : List.of("ntGraph", "ntFilter")) {
            Contenders.run(c, file, noWitness);
            assertEquals(total, StreamRdfContender.lastTriplesSeen, c + " Q2-ASK");
            Contenders.run(c, file, mixed);
            assertEquals(total, StreamRdfContender.lastTriplesSeen, c + " ASK plus unbounded");
        }
    }
}
