package org.quarser.tools;

import org.apache.jena.query.Query;
import org.apache.jena.query.QueryFactory;
import org.quarser.Result;
import org.quarser.baseline.JenaBaseline;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/** Run every *.sparql in a directory on the Jena baseline over one JSON-LD file; print solution counts. */
public final class RunQueries {
    private RunQueries() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 2) { System.err.println("usage: RunQueries <data.jsonld> <queriesDir>"); System.exit(2); }
        Path data = Path.of(args[0]);
        List<Path> qs;
        try (Stream<Path> s = Files.list(Path.of(args[1]))) {
            qs = s.filter(p -> p.toString().endsWith(".sparql"))
                  .sorted((a, b) -> Integer.compare(num(a), num(b))).toList();
        }
        JenaBaseline engine = new JenaBaseline();
        System.out.println("query\tsolutions\tms(load+query)");
        for (Path q : qs) {
            Query query = QueryFactory.create(Files.readString(q));
            long t = System.nanoTime();
            Result r = engine.run(data, query);
            System.out.println(q.getFileName().toString().replace(".sparql", "") + "\t" + r.size() + "\t" + (System.nanoTime() - t) / 1_000_000);
        }
    }

    private static int num(Path p) {
        String n = p.getFileName().toString().replaceAll("\\D+", "");
        return n.isEmpty() ? 0 : Integer.parseInt(n);
    }
}
