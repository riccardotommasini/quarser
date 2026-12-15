package org.quarser.engine;

import org.apache.jena.graph.Node;
import org.apache.jena.graph.Triple;
import org.apache.jena.query.Query;
import org.apache.jena.sparql.algebra.Algebra;
import org.apache.jena.sparql.algebra.Op;
import org.apache.jena.sparql.algebra.op.OpBGP;
import org.apache.jena.sparql.algebra.op.OpProject;
import org.apache.jena.sparql.algebra.op.OpSlice;
import org.quarser.bind.CompiledPattern;
import org.quarser.bind.VarTable;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns a SPARQL query into patterns. Accepts a SELECT or ASK over one basic graph pattern, with an
 * optional LIMIT, and nothing else: OPTIONAL, FILTER, UNION, DISTINCT, OFFSET, ORDER BY, GROUP BY, VALUES, property
 * paths and the other query forms throw {@link UnsupportedQueryException}.
 */
final class QueryCompiler {
    private QueryCompiler() {}

    /** {@code limit} is Integer.MAX_VALUE when absent; an ASK is a query with limit 1 whose answer is whether any solution exists. */
    record Compiled(VarTable vars, List<CompiledPattern> patterns, List<String> resultVars, boolean ask, int limit) {
        boolean bounded() { return limit != Integer.MAX_VALUE; }
    }

    static Compiled compile(Query q) {
        if (!q.isSelectType() && !q.isAskType()) throw unsupported("only SELECT and ASK queries");
        if (q.isDistinct() || q.isReduced()) throw unsupported("DISTINCT/REDUCED");
        if (q.hasOffset()) throw unsupported("OFFSET");
        if (q.hasLimit() && q.getLimit() < 0) throw unsupported("a negative LIMIT");
        if (q.hasOrderBy()) throw unsupported("ORDER BY");
        if (q.hasGroupBy() || q.hasHaving() || q.hasAggregators()) throw unsupported("GROUP BY/HAVING/aggregates");
        if (q.hasValues()) throw unsupported("VALUES");

        Op op = Algebra.compile(q);
        if (op instanceof OpSlice sl) op = sl.getSubOp();
        if (op instanceof OpProject pr) op = pr.getSubOp();
        if (!(op instanceof OpBGP bgp)) throw unsupported("anything but a basic graph pattern (found " + op.getName() + ")");
        List<Triple> triples = bgp.getPattern().getList();
        if (triples.isEmpty()) throw unsupported("an empty graph pattern");

        VarTable vars = new VarTable();
        List<CompiledPattern> patterns = new ArrayList<>();
        for (Triple t : triples) patterns.add(pattern(t, vars));
        boolean ask = q.isAskType();
        int limit = ask ? 1 : q.hasLimit() ? (int) Math.min(q.getLimit(), Integer.MAX_VALUE - 1) : Integer.MAX_VALUE;
        return new Compiled(vars, patterns, ask ? List.of("ASK") : q.getResultVars(), ask, limit);
    }

    private static CompiledPattern pattern(Triple t, VarTable vars) {
        Node s = t.getSubject(), p = t.getPredicate(), o = t.getObject();
        return new CompiledPattern(constant(s), constant(p), constant(o), var(s, vars), var(p, vars), var(o, vars));
    }

    /** A blank node in a query pattern is a non-distinguished variable, so it counts as one. */
    private static int var(Node n, VarTable vars) {
        if (n.isVariable()) return vars.id(n.getName());
        if (n.isBlank()) return vars.id("_:" + n.getBlankNodeLabel());
        if (n.isTripleTerm() || n.isNodeGraph()) throw unsupported("quoted triples");
        return -1;
    }

    private static Node constant(Node n) { return n.isVariable() || n.isBlank() ? null : n; }

    private static UnsupportedQueryException unsupported(String what) {
        return new UnsupportedQueryException("not supported: " + what);
    }
}
