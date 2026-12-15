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
import org.quarser.parse.StopParsing;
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
    /**
     * G and R for one query. If {@code stoppedEarly}, parsing ended as soon as the answer was
     * complete, so G is only what had been parsed by then (never the whole graph).
     */
    public record Output(Graph graph, Result result, boolean stoppedEarly, long triplesSeen) {}

    /** G and the results of several queries evaluated in one pass, in query order. See {@link Output} for the early-exit meaning. */
    public record MultiOutput(Graph graph, List<Result> results, boolean stoppedEarly, long triplesSeen) {}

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
        return new Output(m.graph(), m.results().get(0), m.stoppedEarly(), m.triplesSeen());
    }

    public MultiOutput evaluateAll(Path jsonLdFile, List<Query> queries) throws IOException {
        try (InputStream in = Files.newInputStream(jsonLdFile)) { return evaluateAll(in, queries); }
    }

    /** Evaluate from a stream (not closed by this method). */
    public Output evaluate(InputStream jsonLdStream, Query query) throws IOException {
        MultiOutput m = evaluateAll(jsonLdStream, List.of(query));
        return new Output(m.graph(), m.results().get(0), m.stoppedEarly(), m.triplesSeen());
    }

    /**
     * Evaluate several queries over a stream in one pass (the stream is not closed by this method).
     * When every query is bounded (ASK, or SELECT with LIMIT) and has its answer, parsing stops.
     */
    public MultiOutput evaluateAll(InputStream jsonLdStream, List<Query> queries) throws IOException {
        List<QueryRun> runs = new ArrayList<>();
        List<PatternMatcher> all = new ArrayList<>();
        for (Query q : queries) {
            QueryRun r = new QueryRun(QueryCompiler.compile(q));
            runs.add(r);
            all.addAll(r.matchers);
        }

        Graph graph = GraphMemFactory.createDefaultGraph();
        TripleSink matchedSink = retention == Retention.MATCHED ? (s, p, o) -> graph.add(Triple.create(s, p, o)) : null;
        TripleRouter router = new TripleRouter(all, matchedSink);
        TripleSink inner = retention == Retention.ALL
                ? (s, p, o) -> { graph.add(Triple.create(s, p, o)); router.triple(s, p, o); }
                : router;

        boolean allBounded = runs.stream().allMatch(r -> r.c.bounded());
        for (QueryRun r : runs) if (r.c.limit() == 0) r.finishEmpty();
        int open = (int) runs.stream().filter(r -> !r.done).count();
        long[] seen = {0};
        boolean[] stopped = {false};
        if (!allBounded || open > 0) {
            long[] lastVersion = {router.version()};
            int[] openLeft = {open};
            TripleSink sink = (s, p, o) -> {
                seen[0]++;
                inner.triple(s, p, o);
                if (allBounded && router.version() != lastVersion[0]) {
                    lastVersion[0] = router.version();
                    for (QueryRun r : runs) if (!r.done && r.check()) openLeft[0]--;
                    if (openLeft[0] == 0) throw StopParsing.INSTANCE;
                }
            };
            try {
                JsonLdTripleReader.read(jsonLdStream, context, sink);
            } catch (StopParsing e) {
                stopped[0] = true;
            }
        }

        List<Result> results = new ArrayList<>();
        for (QueryRun r : runs) results.add(r.done ? r.result : r.finish());
        return new MultiOutput(graph, results, stopped[0], seen[0]);
    }

    /** The state of one query during a pass: its matchers, and its answer once that is complete. */
    private static final class QueryRun {
        final QueryCompiler.Compiled c;
        final List<PatternMatcher> matchers;
        boolean done;
        Result result;
        private long nextCheck;

        QueryRun(QueryCompiler.Compiled c) {
            this.c = c;
            this.matchers = c.patterns().stream().map(PatternMatcher::new).toList();
            this.nextCheck = matchers.size();
        }

        void finishEmpty() { done = true; result = build(new Relation(new int[0], List.of())); }

        /**
         * Is the answer complete with what has been matched so far? Every solution found now is a
         * solution of the final graph (a BGP is monotonic), so {@code limit} of them are a valid answer.
         * The join is retried only after the matches have grown by about an eighth, so total join work stays small.
         */
        boolean check() {
            long total = 0;
            for (PatternMatcher m : matchers) { if (m.size() == 0) return false; total += m.size(); }
            if (total < nextCheck) return false;
            Relation j = BindingJoin.join(relations(), c.limit());
            if (j.size() >= c.limit()) { done = true; result = build(j); return true; }
            nextCheck = total + Math.max(1, total / 8);
            return false;
        }

        Result finish() { return build(BindingJoin.join(relations(), c.limit())); }

        private List<Relation> relations() { return matchers.stream().map(PatternMatcher::relation).toList(); }

        private Result build(Relation joined) {
            if (c.ask()) return Result.of(c.resultVars(), List.of(Boolean.toString(joined.size() > 0)));
            return project(c, joined);
        }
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
