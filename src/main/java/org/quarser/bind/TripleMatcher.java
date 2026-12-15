package org.quarser.bind;

import org.apache.jena.graph.Node;

/** Something the {@link TripleRouter} can offer triples to. */
public interface TripleMatcher {
    /** The constant predicate this matcher needs, or null if it must see every triple. */
    Node constantPredicate();

    /** Returns true if the triple matches. */
    boolean offer(Node s, Node p, Node o);

    /** Number of bindings kept so far; the router watches it to know when something new was found. */
    int size();
}
