package org.quarser.bind;

import org.apache.jena.graph.Node;

/**
 * One triple pattern, resolved: each position is either a constant node or a variable id.
 * A constant position has a non-null node and var id -1; a variable position has a null node.
 */
public record CompiledPattern(Node s, Node p, Node o, int sVar, int pVar, int oVar) {
    /** Which of the eight shapes this is; V marks a variable position. */
    public String shape() {
        return (sVar < 0 ? "S" : "V") + (pVar < 0 ? "P" : "V") + (oVar < 0 ? "O" : "V");
    }
}
