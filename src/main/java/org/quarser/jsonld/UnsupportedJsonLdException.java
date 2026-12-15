package org.quarser.jsonld;

/** Thrown for valid JSON-LD that lies outside the supported subset (see docs/SUBSET.md). Never silently skipped. */
public class UnsupportedJsonLdException extends RuntimeException {
    public UnsupportedJsonLdException(String message) { super(message); }
}
