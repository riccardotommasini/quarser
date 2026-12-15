package org.quarser.contenders;

import org.apache.jena.graph.Graph;
import org.apache.jena.graph.GraphMemFactory;
import org.apache.jena.graph.Node;
import org.apache.jena.graph.Triple;
import org.apache.jena.query.Query;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFParser;
import org.apache.jena.riot.system.StreamRDFBase;
import org.apache.jena.sparql.algebra.Algebra;
import org.apache.jena.sparql.algebra.OpVisitorBase;
import org.apache.jena.sparql.algebra.OpWalker;
import org.apache.jena.sparql.algebra.op.OpBGP;
import org.apache.jena.sparql.core.Var;
import org.quarser.Result;
import org.quarser.baseline.JenaBaseline;
import org.quarser.parse.StopParsing;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What a user can assemble from stock Jena without our parser: the same triples as N-Triples,
 * parsed by RIOT into a {@code StreamRDF}. Two contenders, both with RIOT's checking off (the
 * strongest setting, since our reader does not validate either):
 * <ul>
 *   <li>{@code ntGraph}: every triple goes into a graph, then Jena executes the queries. Separates the
 *       effect of the format (and of Jena's N-Triples parser) from the effect of pushdown.</li>
 *   <li>{@code ntFilter}: a {@code StreamRDF} that keeps only triples matching some pattern of some
 *       query, then Jena executes the queries on that small graph. The hand-made streaming prefilter;
 *       it does what retention MATCHED does, with Jena's own join afterwards.</li>
 * </ul>
 * Both stop early for bounded queries (ASK, LIMIT) by re-running Jena on the graph so far at geometric
 * checkpoints, see {@link Collector}. Benchmark code only.
 */
public final class StreamRdfContender {
    private StreamRdfContender() {}

    /**
     * The N-Triples twin of a flattened JSON-LD file: the same triples in the same order (written by
     * {@code OrderedNTriples}; generate with scripts/bench/ordered-nt.sh). The order matters for early exit.
     */
    public static Path ntFile(Path jsonld) { return jsonld.resolveSibling("dataset_docorder.nt"); }

    /** Triples the RIOT parser delivered in the last run (benchmark code, single-threaded use only). */
    public static long lastTriplesSeen;

    public static List<Result> graph(Path jsonld, List<Query> qs) { return run(jsonld, qs, false); }

    public static List<Result> filter(Path jsonld, List<Query> qs) { return run(jsonld, qs, true); }

    private static List<Result> run(Path jsonld, List<Query> qs, boolean filter) {
        Graph g = GraphMemFactory.createDefaultGraph();
        Collector c = new Collector(qs, g, filter ? new PatternFilter(qs, g) : null);
        try {
            parse(ntFile(jsonld), c);
        } catch (StopParsing stop) {
            // every query was bounded and answered; the graph holds what was kept so far
        }
        lastTriplesSeen = c.seen;
        return evaluate(g, qs);
    }

    private static void parse(Path nt, StreamRDFBase sink) {
        RDFParser.create().source(nt).lang(Lang.NTRIPLES).checking(false).parse(sink);
    }

    private static List<Result> evaluate(Graph g, List<Query> qs) {
        Model m = ModelFactory.createModelForGraph(g);
        List<Result> out = new ArrayList<>();
        for (Query q : qs) out.add(JenaBaseline.evaluate(m, q));
        return out;
    }

    /** Keeps a triple iff it matches some triple pattern of some query. Patterns are indexed by predicate. */
    public static final class PatternFilter extends StreamRDFBase {
        private final Map<Node, List<Triple>> byPredicate = new HashMap<>();
        private final List<Triple> anyPredicate = new ArrayList<>();
        private final Graph out;

        public PatternFilter(List<Query> qs, Graph out) {
            this.out = out;
            for (Query q : qs) {
                OpWalker.walk(Algebra.compile(q), new OpVisitorBase() {
                    @Override public void visit(OpBGP bgp) { bgp.getPattern().forEach(p -> add(p)); }
                });
            }
        }

        private void add(Triple p) {
            Triple any = Triple.create(wild(p.getSubject()), wild(p.getPredicate()), wild(p.getObject()));
            if (any.getPredicate() == Node.ANY) anyPredicate.add(any);
            else byPredicate.computeIfAbsent(any.getPredicate(), k -> new ArrayList<>()).add(any);
        }

        /** A variable (or blank-node variable) matches anything; a repeated variable is over-approximated, which is safe. */
        private static Node wild(Node n) { return Var.isVar(n) || n.isBlank() ? Node.ANY : n; }

        public boolean matches(Triple t) {
            List<Triple> ps = byPredicate.get(t.getPredicate());
            if (ps != null) for (Triple p : ps) if (p.matches(t)) return true;
            for (Triple p : anyPredicate) if (p.matches(t)) return true;
            return false;
        }

        @Override public void triple(Triple t) { if (matches(t)) out.add(t); }
    }

    /**
     * Stock-Jena early stop: at checkpoints growing by a factor of 1.25 (1, 2, 3, ... 10, 12, 15 ...), run every still-open bounded query
     * (ASK, or SELECT with LIMIT) on the graph built so far; stop parsing once all queries are answered. Both
     * kinds are monotone, so an answer on a subset holds for the whole document. Geometric growth keeps the total
     * checking cost within about five times one query on the final graph. If any query is unbounded, nothing can
     * stop early and the whole file is read.
     */
    static final class Collector extends StreamRDFBase {
        private final List<Query> qs;
        private final Graph graph;
        private final PatternFilter filter; // null: keep everything
        private final boolean[] done;
        private final boolean allBounded;
        long seen;
        private long kept, nextCheck = 1;
        /** Checkpoints grow by this factor, so the parser overshoots the first answer by at most 25%. */
        static final double GROWTH = 1.25;

        Collector(List<Query> qs, Graph graph, PatternFilter filter) {
            this.qs = qs; this.graph = graph; this.filter = filter;
            this.done = new boolean[qs.size()];
            this.allBounded = qs.stream().allMatch(q -> q.isAskType() || q.hasLimit());
        }

        @Override public void triple(Triple t) {
            seen++;
            if (filter != null && !filter.matches(t)) return;
            graph.add(t);
            if (allBounded && ++kept >= nextCheck) {
                nextCheck = Math.max(kept + 1, (long) (kept * GROWTH));
                checkOpen();
            }
        }

        private void checkOpen() {
            Model m = ModelFactory.createModelForGraph(graph);
            boolean open = false;
            for (int i = 0; i < done.length; i++) {
                if (done[i]) continue;
                Query q = qs.get(i);
                Result r = JenaBaseline.evaluate(m, q);
                done[i] = q.isAskType() ? r.rows().equals(List.of("true")) : r.size() >= q.getLimit();
                open |= !done[i];
            }
            if (!open) throw StopParsing.INSTANCE;
        }
    }
}
