package org.quarser.parse;

import org.apache.jena.graph.Node;

/** Receives each triple as soon as the parser has completed it. */
@FunctionalInterface
public interface TripleSink {
    void triple(Node s, Node p, Node o);
}
