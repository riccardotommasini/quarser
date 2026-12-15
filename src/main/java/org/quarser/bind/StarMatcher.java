package org.quarser.bind;

import org.apache.jena.graph.Node;

import java.util.*;

/**
 * Evaluates several patterns that share their subject variable ("a star") one node at a time.
 * Triples about a subject wait in a small per-node scratch; when the reader reports that the node is
 * complete ({@link #close}), the star is joined over those few rows. A node that cannot satisfy every
 * pattern is dropped, so memory holds the solutions of the star, not the matches of each pattern.
 *
 * <p>Correct only if each subject is described in one place in the document (true for flattened
 * JSON-LD). With {@code check} on, a subject that comes back after its node closed throws
 * {@link IllegalStateException}; the check keeps the closed subjects, which costs memory.
 */
public final class StarMatcher implements RelationSource {
    private static final int HASH_AFTER = 16;

    private final List<PatternMatcher> patterns;
    private final int[][] outCol;                         // outCol[slot][column of that slot's row] = column in the star's rows
    private final int[] outVars;
    private final Map<Node, Scratch> open = new HashMap<>();
    private final Set<Node> closed;                      // null unless checking
    private final List<Node[]> rows = new ArrayList<>();
    private final List<TripleMatcher> slots = new ArrayList<>();

    public StarMatcher(List<CompiledPattern> compiled, boolean check) {
        patterns = compiled.stream().map(PatternMatcher::new).toList();
        LinkedHashMap<Integer, Integer> out = new LinkedHashMap<>();
        outCol = new int[patterns.size()][];
        for (int i = 0; i < patterns.size(); i++) {
            int[] vars = patterns.get(i).relation().vars();
            outCol[i] = new int[vars.length];
            for (int j = 0; j < vars.length; j++) outCol[i][j] = out.computeIfAbsent(vars[j], v -> out.size());
            slots.add(new Slot(i));
        }
        outVars = out.keySet().stream().mapToInt(Integer::intValue).toArray();
        closed = check ? new HashSet<>() : null;
    }

    /** One matcher per pattern, to register with the router. */
    public List<TripleMatcher> slots() { return slots; }

    @Override public Relation relation() { return new Relation(outVars, rows); }
    @Override public int size() { return rows.size(); }

    /** The node with this subject is complete. Returns true if the star produced solutions for it. */
    public boolean close(Node subject) {
        Scratch sc = open.remove(subject);
        if (sc == null) return false;
        if (closed != null) closed.add(subject);
        for (List<Node[]> l : sc.rows) if (l.isEmpty()) return false;
        List<Node[]> partial = new ArrayList<>();
        partial.add(new Node[outVars.length]);
        for (int i = 0; i < sc.rows.length && !partial.isEmpty(); i++) {
            List<Node[]> next = new ArrayList<>();
            int[] map = outCol[i];
            for (Node[] base : partial) {
                for (Node[] r : sc.rows[i]) {
                    Node[] c = base.clone();
                    boolean ok = true;
                    for (int j = 0; j < map.length && ok; j++) {
                        if (c[map[j]] == null) c[map[j]] = r[j];
                        else ok = c[map[j]].equals(r[j]);
                    }
                    if (ok) next.add(c);
                }
            }
            partial = next;
        }
        rows.addAll(partial);
        return !partial.isEmpty();
    }

    private final class Slot implements TripleMatcher {
        private final int i;
        Slot(int i) { this.i = i; }
        @Override public Node constantPredicate() { return patterns.get(i).constantPredicate(); }
        @Override public int size() { return rows.size(); }
        @Override public boolean offer(Node s, Node p, Node o) {
            Node[] row = patterns.get(i).match(s, p, o);
            if (row == null) return false;
            Scratch sc = open.get(s);
            if (sc == null) {
                if (closed != null && closed.contains(s))
                    throw new IllegalStateException("subject " + s + " is described in more than one place; unique subjects were assumed");
                sc = new Scratch(patterns.size());
                open.put(s, sc);
            }
            sc.add(i, row);
            return true;
        }
    }

    private static final class Scratch {
        final List<Node[]>[] rows;
        final Set<Key>[] hashed;

        @SuppressWarnings("unchecked")
        Scratch(int n) {
            rows = new List[n];
            hashed = new Set[n];
            for (int i = 0; i < n; i++) rows[i] = new ArrayList<>(2);
        }

        void add(int slot, Node[] row) {
            List<Node[]> l = rows[slot];
            if (hashed[slot] != null) { if (hashed[slot].add(new Key(row))) l.add(row); return; }
            for (Node[] x : l) if (Arrays.equals(x, row)) return;
            l.add(row);
            if (l.size() > HASH_AFTER) {
                Set<Key> s = new HashSet<>();
                for (Node[] x : l) s.add(new Key(x));
                hashed[slot] = s;
            }
        }
    }

    private record Key(Node[] v) {
        @Override public boolean equals(Object o) { return o instanceof Key k && Arrays.equals(v, k.v); }
        @Override public int hashCode() { return Arrays.hashCode(v); }
    }
}
