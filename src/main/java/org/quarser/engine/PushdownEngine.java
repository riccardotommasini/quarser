package org.quarser.engine;

import org.apache.jena.graph.Graph;
import org.apache.jena.graph.GraphMemFactory;
import org.apache.jena.graph.Node;
import org.apache.jena.graph.Triple;
import org.apache.jena.query.Query;
import org.quarser.Engine;
import org.quarser.Result;
import org.quarser.bind.BindingJoin;
import org.quarser.bind.PatternMatcher;
import org.quarser.bind.Relation;
import org.quarser.bind.TripleRouter;
import org.quarser.jsonld.JsonLdContext;
import org.quarser.parse.JsonLdTripleReader;
import org.quarser.parse.TripleSink;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Evaluates SELECT/BGP queries while the JSON-LD document is parsed. Parsing a document J for a
 * query Q yields the graph G (as much of it as {@link Retention} keeps) and the result R of Q.
 * Several queries can share one pass: {@link #evaluateAll}.
 */
public final class PushdownEngine implements Engine {
    /** G and R for one query. G is empty under {@link Retention#NONE}. */
    public record Output(Graph graph, Result result) {}

    /** G and the results of several queries evaluated in one pass, in query order. */
    public record MultiOutput(Graph graph, List<Result> results) {}

    private final JsonLdContext context;
    private final Retention retention;

    public PushdownEngine() { this(JsonLdContext.NONE, Retention.NONE); }

    public PushdownEngine(JsonLdContext context, Retention retention) {
        this.context = context; this.retention = retention;
    }

    @Override public String id() { return "pushdown-" + retention.name().toLowerCase(); }

    @Override
    public Result run(Path jsonLdFile, Query query) throws IOException { return evaluate(jsonLdFile, query).result(); }

    public Output evaluate(Path jsonLdFile, Query query) throws IOException {
        MultiOutput m = evaluateAll(jsonLdFile, List.of(query));
        return new Output(m.graph(), m.results().get(0));
    }

    public MultiOutput evaluateAll(Path jsonLdFile, List<Query> queries) throws IOException {
        try (InputStream in = Files.newInputStream(jsonLdFile)) { return evaluateAll(in, queries); }
    }

    /** Evaluate from a stream (not closed by this method). */
    public Output evaluate(InputStream jsonLdStream, Query query) throws IOException {
        MultiOutput m = evaluateAll(jsonLdStream, List.of(query));
        return new Output(m.graph(), m.results().get(0));
    }

    /** Evaluate several queries over a stream in one pass (the stream is not closed by this method). */
    public MultiOutput evaluateAll(InputStream jsonLdStream, List<Query> queries) throws IOException {
        List<QueryCompiler.Compiled> compiled = new ArrayList<>();
        List<List<PatternMatcher>> perQuery = new ArrayList<>();
        List<PatternMatcher> all = new ArrayList<>();
        for (Query q : queries) {
            QueryCompiler.Compiled c = QueryCompiler.compile(q);
            compiled.add(c);
            List<PatternMatcher> ms = c.patterns().stream().map(PatternMatcher::new).toList();
            perQuery.add(ms);
            all.addAll(ms);
        }

        Graph graph = GraphMemFactory.createDefaultGraph();
        TripleSink matchedSink = retention == Retention.MATCHED ? (s, p, o) -> graph.add(Triple.create(s, p, o)) : null;
        TripleRouter router = new TripleRouter(all, matchedSink);
        TripleSink sink = retention == Retention.ALL
                ? (s, p, o) -> { graph.add(Triple.create(s, p, o)); router.triple(s, p, o); }
                : router;

        JsonLdTripleReader.read(jsonLdStream, context, sink);

        List<Result> results = new ArrayList<>();
        for (int i = 0; i < compiled.size(); i++) {
            QueryCompiler.Compiled c = compiled.get(i);
            List<Relation> rels = perQuery.get(i).stream().map(PatternMatcher::relation).toList();
            results.add(project(c, BindingJoin.join(rels)));
        }
        return new MultiOutput(graph, results);
    }

    private static Result project(QueryCompiler.Compiled c, Relation joined) {
        List<String> names = c.resultVars();
        int[] col = new int[names.size()];                 // column of each result variable in the joined rows, or -1
        for (int i = 0; i < col.length; i++) {
            int id = c.vars().idOrAbsent(names.get(i));
            col[i] = -1;
            for (int k = 0; id >= 0 && k < joined.vars().length; k++) if (joined.vars()[k] == id) col[i] = k;
        }
        List<String> rows = new ArrayList<>(joined.size());
        for (Node[] r : joined.rows()) {
            Node[] out = new Node[col.length];
            for (int i = 0; i < col.length; i++) out[i] = col[i] < 0 ? null : r[col[i]];
            rows.add(Result.row(out));
        }
        return Result.of(names, rows);
    }
}
