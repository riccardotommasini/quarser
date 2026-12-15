package org.quarser.bench;

import org.quarser.contenders.Contenders;
import org.apache.jena.query.Query;
import org.openjdk.jmh.annotations.*;
import org.quarser.Result;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * End-to-end time to answer the workload from the JSON-LD file (parse included), per contender.
 * Run with scripts/bench/run.sh. Before timing anything, setup checks that every contender returns
 * exactly the same results, so a fast wrong answer cannot be measured.
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(value = 1, jvmArgsAppend = {"-Xmx24g"})
public class PushdownBenchmark {
    @Param({"1", "10"})
    public String scale;

    @Param({"Q1", "Q9", "Q14", "ALL14"}) // also "Q9-L1", "Q9-ASK", "ALL14-L1": see Contenders.workload
    public String workload;

    Path file;
    List<Query> queries;

    @Setup(Level.Trial)
    public void setup() throws IOException {
        file = Workloads.file(scale);
        queries = Workloads.workload(workload);
        // Jena's reader is the reference. At the largest scales it may not fit in memory; then run with
        // QUARSER_REFERENCE=streamGraph (our reader, Jena's query engine) and say so with the results.
        String ref = System.getenv().getOrDefault("QUARSER_REFERENCE", "jena");
        // For LIMIT workloads the reference answers the unlimited queries, so a limited answer can be checked against it.
        List<Result> reference = Contenders.run(ref, file, Contenders.unlimited(queries));
        boolean limited = queries.stream().anyMatch(Query::hasLimit);
        for (String c : Contenders.NAMES) {
            if (c.equals(ref) && !limited) continue;
            List<Result> got = Contenders.run(c, file, queries);
            for (int i = 0; i < reference.size(); i++)
                Contenders.checkAnswer(queries.get(i), reference.get(i), got.get(i), c + " vs " + ref + ", query " + i + ", scale " + scale);
        }
    }

    static long rows(List<Result> rs) { long n = 0; for (Result r : rs) n += r.size(); return n; }

    @Benchmark public long jena() throws IOException { return rows(Contenders.run("jena", file, queries)); }
    @Benchmark public long streamGraph() throws IOException { return rows(Contenders.run("streamGraph", file, queries)); }
    @Benchmark public long rdf4j() throws IOException { return rows(Contenders.run("rdf4j", file, queries)); }
    @Benchmark public long ntGraph() throws IOException { return rows(Contenders.run("ntGraph", file, queries)); }
    @Benchmark public long ntFilter() throws IOException { return rows(Contenders.run("ntFilter", file, queries)); }
    @Benchmark public long pushNone() throws IOException { return rows(Contenders.run("pushNone", file, queries)); }
    @Benchmark public long pushStar() throws IOException { return rows(Contenders.run("pushStar", file, queries)); }
    @Benchmark public long pushMatched() throws IOException { return rows(Contenders.run("pushMatched", file, queries)); }
    @Benchmark public long pushAll() throws IOException { return rows(Contenders.run("pushAll", file, queries)); }
}
