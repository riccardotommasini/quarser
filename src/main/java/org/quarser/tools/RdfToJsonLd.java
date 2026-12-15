package org.quarser.tools;

import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
import org.apache.jena.riot.RDFFormat;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/**
 * Merge every RDF/XML (.owl, .rdf) file in a directory into one graph and write it as
 * N-Triples and one flattened JSON-LD document (node map, full IRIs, no nesting).
 * Note: for data without blank nodes (e.g. LUBM) Jena's "expanded" and "flat" writers emit
 * byte-identical output, so only one is written. A nested/framed form is a separate, open item.
 * The whole graph is held in memory.
 *
 * usage: RdfToJsonLd &lt;inputDir&gt; &lt;outputDir&gt;
 */
public final class RdfToJsonLd {
    private RdfToJsonLd() {}

    public static void main(String[] args) throws IOException {
        if (args.length != 2) { System.err.println("usage: RdfToJsonLd <inputDir> <outputDir>"); System.exit(2); }
        Path in = Path.of(args[0]), out = Path.of(args[1]);
        Files.createDirectories(out);

        Model m = ModelFactory.createDefaultModel();
        List<Path> files;
        try (Stream<Path> s = Files.list(in)) {
            files = s.filter(p -> p.toString().endsWith(".owl") || p.toString().endsWith(".rdf")).sorted().toList();
        }
        for (Path f : files) RDFDataMgr.read(m, f.toUri().toString(), Lang.RDFXML);
        System.out.println("read " + files.size() + " files, " + m.size() + " triples");

        write(m, out.resolve("dataset.nt"), RDFFormat.NTRIPLES);
        write(m, out.resolve("dataset_flattened.jsonld"), RDFFormat.JSONLD11_FLAT);
    }

    private static void write(Model m, Path file, RDFFormat fmt) throws IOException {
        try (OutputStream os = Files.newOutputStream(file)) { RDFDataMgr.write(os, m, fmt); }
        System.out.println("wrote " + file + " (" + Files.size(file) + " bytes)");
    }
}
