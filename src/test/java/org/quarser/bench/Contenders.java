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

    public static final List<String> NAMES = List.of("jena", "streamGraph", "rdf4j", "ntGraph", "ntFilter", "pushNone", "pushStar", "pushMatched", "pushAll");

    /**
     * Workload names: a single LUBM query ("Q9") or all fourteen in one pass over the data ("ALL14"), with an
     * optional bound: "-ASK" turns every query into an ASK, "-L5" adds LIMIT 5. Example: "Q9-L1", "ALL14-ASK".
     */
    public static List<Query> workload(String name) {
        String base = name, bound = "";
        int dash = name.indexOf('-');
        if (dash >= 0) { base = name.substring(0, dash); bound = name.substring(dash + 1); }
        List<Query> qs = new ArrayList<>();
        if (base.equals("ALL14")) for (int i = 1; i <= 14; i++) qs.add(lubm(i));
        else qs.add(lubm(Integer.parseInt(base.substring(1))));
        for (int i = 0; i < qs.size(); i++) {
            Query q = qs.get(i);
            if (bound.equals("ASK")) q.setQueryAskType();
            else if (bound.startsWith("L")) q.setLimit(Long.parseLong(bound.substring(1)));
            else if (!bound.isEmpty()) throw new IllegalArgumentException(name);
        }
        return qs;
    }

    /** The same queries without LIMIT, to check a limited answer against the full one. */
    public static List<Query> unlimited(List<Query> qs) {
        List<Query> out = new ArrayList<>();
        for (Query q : qs) { Query c = q.cloneQuery(); c.setLimit(Query.NOLIMIT); out.add(c); }
        return out;
    }

    /**
     * Throws unless {@code got} is a valid answer to {@code q}. A query without LIMIT must return exactly
     * {@code full}'s rows. With LIMIT k there is no single right answer (no ORDER BY): the row count must be
     * min(k, full size) and every row must occur in the full answer (as a multiset).
     */
    public static void checkAnswer(Query q, Result full, Result got, String what) {
        if (!q.hasLimit()) {
            if (!full.rows().equals(got.rows())) throw new IllegalStateException(what + ": rows differ");
            return;
        }
        if (got.size() != Math.min(q.getLimit(), full.size())) throw new IllegalStateException(what + ": LIMIT row count " + got.size());
        List<String> pool = new ArrayList<>(full.rows());
        for (String r : got.rows()) if (!pool.remove(r)) throw new IllegalStateException(what + ": row not in the full answer: " + r);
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
            case "rdf4j" -> Rdf4jContender.run(file, qs);
            case "ntGraph" -> StreamRdfContender.graph(file, qs);
            case "ntFilter" -> StreamRdfContender.filter(file, qs);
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
