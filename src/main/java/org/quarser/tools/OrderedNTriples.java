package org.quarser.tools;

import org.apache.jena.graph.Triple;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.system.StreamRDF;
import org.apache.jena.riot.system.StreamRDFWriter;
import org.quarser.parse.JsonLdTripleReader;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Writes a JSON-LD file as N-Triples in the order the streaming reader emits the triples, so that an
 * N-Triples contender and a JSON-LD contender see the same triple at every position. Used by the early-exit
 * benchmarks, where the position of the first answer decides the cost. Usage: {@code OrderedNTriples in.jsonld out.nt}.
 */
public final class OrderedNTriples {
    private OrderedNTriples() {}

    public static long convert(Path jsonld, Path nt) throws IOException {
        try (InputStream in = Files.newInputStream(jsonld); OutputStream out = Files.newOutputStream(nt)) {
            StreamRDF writer = StreamRDFWriter.getWriterStream(out, Lang.NTRIPLES);
            writer.start();
            long n = JsonLdTripleReader.read(in, (s, p, o) -> writer.triple(Triple.create(s, p, o)));
            writer.finish();
            return n;
        }
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 2) throw new IllegalArgumentException("usage: OrderedNTriples in.jsonld out.nt");
        System.out.println(convert(Path.of(args[0]), Path.of(args[1])) + " triples");
    }
}
