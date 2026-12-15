package org.quarser.bench;

import org.apache.jena.graph.Graph;
import org.apache.jena.graph.GraphMemFactory;
import org.apache.jena.graph.Triple;
import org.apache.jena.query.Query;
import org.apache.jena.query.QueryFactory;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
import org.quarser.Result;
import org.quarser.baseline.JenaBaseline;
import org.quarser.engine.PushdownEngine;
import org.quarser.engine.Retention;
import org.quarser.engine.Subjects;
import org.quarser.jsonld.JsonLdContext;
import org.quarser.parse.JsonLdTripleReader;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * The ways of answering the same queries over the same JSON-LD file. Each returns the list of
 * results, so a benchmark can check that all contenders agree before it times any of them.
 */
public final class Contenders {
    private Contenders() {}

    public static final List<String> NAMES = List.of("jena", "streamGraph", "pushNone", "pushStar", "pushMatched", "pushAll");

    /** Workload names: a single LUBM query, or ALL14 for all fourteen in one pass over the data. */
    public static List<Query> workload(String name) {
        List<Query> qs = new ArrayList<>();
        if (name.equals("ALL14")) for (int i = 1; i <= 14; i++) qs.add(lubm(i));
        else qs.add(lubm(Integer.parseInt(name.substring(1))));
        return qs;
    }

    static Query lubm(int n) {
        try { return QueryFactory.create(Files.readString(Path.of("queries/lubm/Q" + n + ".sparql"))); }
        catch (IOException e) { throw new IllegalStateException(e); }
    }

    public static Path file(String scale) {
        return Path.of(String.format("data/lubm/scale_%03d/inferred/dataset_flattened.jsonld", Integer.parseInt(scale)));
    }

    public static List<Result> run(String contender, Path file, List<Query> qs) throws IOException {
        return switch (contender) {
            case "jena" -> jena(file, qs);
            case "streamGraph" -> streamGraph(file, qs);
            case "pushNone" -> push(file, qs, Retention.NONE);
            case "pushStar" -> new PushdownEngine(JsonLdContext.NONE, Retention.NONE, Subjects.UNIQUE).evaluateAll(file, qs).results();
            case "pushMatched" -> push(file, qs, Retention.MATCHED);
            case "pushAll" -> push(file, qs, Retention.ALL);
            default -> throw new IllegalArgumentException(contender);
        };
    }

    /** Jena's JSON-LD reader into a graph, then Jena executes the queries. */
    static List<Result> jena(Path file, List<Query> qs) {
        Model m = ModelFactory.createDefaultModel();
        RDFDataMgr.read(m, file.toUri().toString(), Lang.JSONLD);
        List<Result> out = new ArrayList<>();
        for (Query q : qs) out.add(JenaBaseline.evaluate(m, q));
        return out;
    }

    /** Our streaming reader into a graph (the fair competitor to pushdown), then Jena executes the queries. */
    static List<Result> streamGraph(Path file, List<Query> qs) throws IOException {
        Graph g = GraphMemFactory.createDefaultGraph();
        try (InputStream in = Files.newInputStream(file)) {
            JsonLdTripleReader.read(in, (s, p, o) -> g.add(Triple.create(s, p, o)));
        }
        Model m = ModelFactory.createModelForGraph(g);
        List<Result> out = new ArrayList<>();
        for (Query q : qs) out.add(JenaBaseline.evaluate(m, q));
        return out;
    }

    static List<Result> push(Path file, List<Query> qs, Retention r) throws IOException {
        return new PushdownEngine(JsonLdContext.NONE, r).evaluateAll(file, qs).results();
    }
}
