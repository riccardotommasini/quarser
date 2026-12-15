package org.quarser.parse;

/** Thrown by a {@link TripleSink} to end parsing early. Carries no stack trace; the caller of the reader catches it. */
public final class StopParsing extends RuntimeException {
    public static final StopParsing INSTANCE = new StopParsing();
    private StopParsing() { super("stop parsing", null, false, false); }
}
