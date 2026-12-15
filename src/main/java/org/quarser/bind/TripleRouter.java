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
    private final Map<Node, PatternMatcher[]> byPredicate = new HashMap<>();
    private final PatternMatcher[] anyPredicate;
    private final TripleSink matchedSink;

    /** @param matchedSink receives each triple that matched at least one pattern; may be null */
    public TripleRouter(List<PatternMatcher> matchers, TripleSink matchedSink) {
        Map<Node, List<PatternMatcher>> idx = new HashMap<>();
        List<PatternMatcher> any = new ArrayList<>();
        for (PatternMatcher m : matchers) {
            if (m.constantPredicate() == null) any.add(m);
            else idx.computeIfAbsent(m.constantPredicate(), k -> new ArrayList<>()).add(m);
        }
        idx.forEach((k, v) -> byPredicate.put(k, v.toArray(new PatternMatcher[0])));
        this.anyPredicate = any.toArray(new PatternMatcher[0]);
        this.matchedSink = matchedSink;
    }

    @Override
    public void triple(Node s, Node p, Node o) {
        boolean matched = false;
        PatternMatcher[] ms = byPredicate.get(p);
        if (ms != null) for (PatternMatcher m : ms) matched |= m.offer(s, p, o);
        for (PatternMatcher m : anyPredicate) matched |= m.offer(s, p, o);
        if (matched && matchedSink != null) matchedSink.triple(s, p, o);
    }
}
