package org.quarser;

import org.apache.jena.query.Query;

import java.nio.file.Path;

/** Contract every query engine (baseline or parser-pushdown) must satisfy. */
public interface Engine {
    String id();

    /** Evaluate a SELECT query over one JSON-LD file. */
    Result run(Path jsonLdFile, Query query) throws Exception;
}
