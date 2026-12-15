package org.quarser.parse;

import org.apache.jena.graph.Node;

/** Receives each triple as soon as the parser has completed it. */
@FunctionalInterface
public interface TripleSink {
    void triple(Node s, Node p, Node o);

    /**
     * The node object with this subject has ended, after all its triples (and its types) were emitted.
     * Not called for a bare reference such as {@code {"@id": "..."}}, which describes nothing. Embedded nodes end before the node that contains them. A subject described in several places ends
     * several times.
     */
    default void endNode(Node subject) {}
}
