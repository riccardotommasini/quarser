package org.quarser.bind;

import org.apache.jena.graph.Node;

import java.util.List;

/** A set of bindings: the columns are query variable ids, each row has one node per column. */
public record Relation(int[] vars, List<Node[]> rows) {
    public int size() { return rows.size(); }
}
