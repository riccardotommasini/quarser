package org.quarser.bind;

import org.apache.jena.graph.Node;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Matches one pattern against the triples offered to it and keeps the matching bindings.
 * Rows are de-duplicated: the reader emits a bag, an RDF graph is a set, and one row plus the
 * pattern's constants determines the triple, so a row set is exactly the match set over the set graph.
 * Work for a non-matching triple: a few equality tests, no allocation.
 */
public final class PatternMatcher {
    private final Node cs, cp, co;                       // constants, or null for a variable position
    private final int idxS, idxP, idxO;                  // row index of each variable position, or -1
    private final boolean eqSP, eqSO, eqPO;              // the same variable at two positions
    private final int[] rowVars;                         // variable id of each row column
    private final List<Node[]> rows = new ArrayList<>();
    private final Set<Row> seen = new HashSet<>();

    public PatternMatcher(CompiledPattern c) {
        cs = c.sVar() < 0 ? c.s() : null;
        cp = c.pVar() < 0 ? c.p() : null;
        co = c.oVar() < 0 ? c.o() : null;
        int[] vars = new int[3]; int n = 0;
        idxS = c.sVar() < 0 ? -1 : column(vars, n, c.sVar()); if (idxS == n) n++;
        idxP = c.pVar() < 0 ? -1 : column(vars, n, c.pVar()); if (idxP == n) n++;
        idxO = c.oVar() < 0 ? -1 : column(vars, n, c.oVar()); if (idxO == n) n++;
        rowVars = Arrays.copyOf(vars, n);
        eqSP = c.sVar() >= 0 && c.sVar() == c.pVar();
        eqSO = c.sVar() >= 0 && c.sVar() == c.oVar();
        eqPO = c.pVar() >= 0 && c.pVar() == c.oVar();
    }

    /** Index of {@code var} among the first {@code n} columns, or n if it is new (and then it is recorded). */
    private static int column(int[] vars, int n, int var) {
        for (int i = 0; i < n; i++) if (vars[i] == var) return i;
        vars[n] = var;
        return n;
    }

    /** Returns true if the triple matches this pattern (even if its binding was already present). */
    public boolean offer(Node s, Node p, Node o) {
        if (cs != null && !cs.equals(s)) return false;
        if (cp != null && !cp.equals(p)) return false;
        if (co != null && !co.equals(o)) return false;
        if (eqSP && !s.equals(p)) return false;
        if (eqSO && !s.equals(o)) return false;
        if (eqPO && !p.equals(o)) return false;
        Node[] row = new Node[rowVars.length];
        if (idxS >= 0) row[idxS] = s;
        if (idxP >= 0) row[idxP] = p;
        if (idxO >= 0) row[idxO] = o;
        if (seen.add(new Row(row))) rows.add(row);
        return true;
    }

    /** The constant predicate, or null if the predicate is a variable (used for routing). */
    public Node constantPredicate() { return cp; }

    /** Number of distinct bindings kept so far. */
    public int size() { return rows.size(); }

    public Relation relation() { return new Relation(rowVars, rows); }

    private record Row(Node[] values) {
        @Override public boolean equals(Object o) { return o instanceof Row r && Arrays.equals(values, r.values); }
        @Override public int hashCode() { return Arrays.hashCode(values); }
    }
}
