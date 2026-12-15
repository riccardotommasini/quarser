package org.quarser.engine;

/** How much of the parsed graph G the engine keeps while it evaluates the query. */
public enum Retention {
    /** Keep nothing: G is empty. Memory holds only the bindings. This is the pushdown case. */
    NONE,
    /** Keep the triples that matched at least one pattern. Re-running the query on G gives the same result. */
    MATCHED,
    /** Keep every triple: G is the graph of the whole document. */
    ALL
}
