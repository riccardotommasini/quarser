package org.quarser.engine;

/** The query uses something the pushdown engine does not evaluate. Never silently ignored. */
public class UnsupportedQueryException extends RuntimeException {
    public UnsupportedQueryException(String message) { super(message); }
}
