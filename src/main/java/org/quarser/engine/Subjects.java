package org.quarser.engine;

/** What the engine may assume about how subjects appear in the document. */
public enum Subjects {
    /** Nothing: a subject may be described in several places. Patterns are matched one by one and joined after the parse. */
    ANY,
    /**
     * Each subject is described in one place (true for flattened JSON-LD). Patterns that share a subject variable are
     * joined as soon as that node ends. If the assumption is false, results can silently miss solutions.
     */
    UNIQUE,
    /** As {@link #UNIQUE}, and a subject that returns after its node ended throws {@link IllegalStateException}. Costs memory. */
    UNIQUE_CHECKED
}
