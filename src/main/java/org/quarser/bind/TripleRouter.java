package org.quarser.bind;

import org.apache.jena.graph.Node;
import org.quarser.parse.TripleSink;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The sink the reader feeds. One hash lookup on the predicate finds the few patterns that can
 * match; patterns with a variable predicate are always tried. Holds the patterns of any number
 * of queries, so one pass over the document serves them all.
 */
public final class TripleRouter implements TripleSink {
    private final Map<Node, TripleMatcher[]> byPredicate = new HashMap<>();
    private final TripleMatcher[] anyPredicate;
    private final TripleSink matchedSink;
    private long version;                                // grows whenever some pattern gained a new binding

    private final StarMatcher[] stars;

    /** @param matchedSink receives each triple that matched at least one pattern; may be null */
    public TripleRouter(List<? extends TripleMatcher> matchers, TripleSink matchedSink) { this(matchers, List.of(), matchedSink); }

    /** As above; {@code stars} are told when a node is complete (their slots must be among {@code matchers}). */
    public TripleRouter(List<? extends TripleMatcher> matchers, List<StarMatcher> stars, TripleSink matchedSink) {
        this.stars = stars.toArray(new StarMatcher[0]);
        Map<Node, List<TripleMatcher>> idx = new HashMap<>();
        List<TripleMatcher> any = new ArrayList<>();
        for (TripleMatcher m : matchers) {
            if (m.constantPredicate() == null) any.add(m);
            else idx.computeIfAbsent(m.constantPredicate(), k -> new ArrayList<>()).add(m);
        }
        idx.forEach((k, v) -> byPredicate.put(k, v.toArray(new TripleMatcher[0])));
        this.anyPredicate = any.toArray(new TripleMatcher[0]);
        this.matchedSink = matchedSink;
    }

    /** Changes exactly when a triple added a new binding to some pattern. */
    public long version() { return version; }

    @Override
    public void triple(Node s, Node p, Node o) {
        boolean matched = false;
        TripleMatcher[] ms = byPredicate.get(p);
        if (ms != null) for (TripleMatcher m : ms) { int n = m.size(); matched |= m.offer(s, p, o); if (m.size() != n) version++; }
        for (TripleMatcher m : anyPredicate) { int n = m.size(); matched |= m.offer(s, p, o); if (m.size() != n) version++; }
        if (matched && matchedSink != null) matchedSink.triple(s, p, o);
    }

    @Override
    public void endNode(Node subject) {
        for (StarMatcher st : stars) if (st.close(subject)) version++;
    }
}
