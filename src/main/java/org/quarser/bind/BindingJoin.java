package org.quarser.bind;

import org.apache.jena.graph.Node;

import java.util.*;

/**
 * Joins the per-pattern relations of one query after parsing: start from the smallest relation,
 * then repeatedly hash-join the smallest relation that shares a variable with what is joined so
 * far (a cross product only when nothing is connected).
 */
public final class BindingJoin {
    private BindingJoin() {}

    public static Relation join(List<Relation> relations) {
        if (relations.isEmpty()) throw new IllegalArgumentException("no patterns to join");
        List<Relation> rest = new ArrayList<>(relations);
        Relation cur = take(rest, null);
        while (!rest.isEmpty()) {
            Relation next = take(rest, cur);
            cur = hashJoin(cur, next);
            if (cur.rows().isEmpty()) {            // nothing can come back; keep the columns of the rest for projection
                for (Relation r : rest) cur = new Relation(union(cur.vars(), r.vars()), cur.rows());
                break;
            }
        }
        return cur;
    }

    /** Remove and return the smallest relation connected to {@code cur} (the smallest overall if none is). */
    private static Relation take(List<Relation> rest, Relation cur) {
        Relation best = null;
        if (cur != null) for (Relation r : rest) if (shares(cur.vars(), r.vars()) && (best == null || r.size() < best.size())) best = r;
        if (best == null) for (Relation r : rest) if (best == null || r.size() < best.size()) best = r;
        rest.remove(best);
        return best;
    }

    private static boolean shares(int[] a, int[] b) {
        for (int x : a) for (int y : b) if (x == y) return true;
        return false;
    }

    private static int[] union(int[] a, int[] b) {
        LinkedHashSet<Integer> u = new LinkedHashSet<>();
        for (int x : a) u.add(x);
        for (int x : b) u.add(x);
        return u.stream().mapToInt(Integer::intValue).toArray();
    }

    private static int indexOf(int[] vars, int v) {
        for (int i = 0; i < vars.length; i++) if (vars[i] == v) return i;
        return -1;
    }

    /** Build a hash table on {@code b} (the smaller, connected side), probe it with the rows of {@code a}. */
    static Relation hashJoin(Relation a, Relation b) {
        List<int[]> shared = new ArrayList<>();            // {column in a, column in b}
        List<Integer> bOnly = new ArrayList<>();           // columns of b that are new
        for (int j = 0; j < b.vars().length; j++) {
            int i = indexOf(a.vars(), b.vars()[j]);
            if (i >= 0) shared.add(new int[]{i, j}); else bOnly.add(j);
        }
        int[] outVars = Arrays.copyOf(a.vars(), a.vars().length + bOnly.size());
        for (int k = 0; k < bOnly.size(); k++) outVars[a.vars().length + k] = b.vars()[bOnly.get(k)];
        List<Node[]> out = new ArrayList<>();

        if (shared.isEmpty()) {                            // cross product
            for (Node[] ra : a.rows()) for (Node[] rb : b.rows()) out.add(combine(ra, rb, bOnly));
            return new Relation(outVars, out);
        }
        Map<Key, List<Node[]>> table = new HashMap<>();
        for (Node[] rb : b.rows()) {
            Node[] k = new Node[shared.size()];
            for (int x = 0; x < k.length; x++) k[x] = rb[shared.get(x)[1]];
            table.computeIfAbsent(new Key(k), z -> new ArrayList<>(2)).add(rb);
        }
        for (Node[] ra : a.rows()) {
            Node[] k = new Node[shared.size()];
            for (int x = 0; x < k.length; x++) k[x] = ra[shared.get(x)[0]];
            List<Node[]> hits = table.get(new Key(k));
            if (hits != null) for (Node[] rb : hits) out.add(combine(ra, rb, bOnly));
        }
        return new Relation(outVars, out);
    }

    private static Node[] combine(Node[] ra, Node[] rb, List<Integer> bOnly) {
        Node[] r = Arrays.copyOf(ra, ra.length + bOnly.size());
        for (int k = 0; k < bOnly.size(); k++) r[ra.length + k] = rb[bOnly.get(k)];
        return r;
    }

    private record Key(Node[] v) {
        @Override public boolean equals(Object o) { return o instanceof Key k && Arrays.equals(v, k.v); }
        @Override public int hashCode() { return Arrays.hashCode(v); }
    }
}
