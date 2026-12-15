package org.quarser.contenders;

import org.apache.jena.datatypes.TypeMapper;
import org.apache.jena.graph.Node;
import org.apache.jena.graph.NodeFactory;
import org.apache.jena.query.Query;
import org.eclipse.rdf4j.model.BNode;
import org.eclipse.rdf4j.model.IRI;
import org.eclipse.rdf4j.model.Literal;
import org.eclipse.rdf4j.model.Value;
import org.eclipse.rdf4j.query.BindingSet;
import org.eclipse.rdf4j.query.TupleQuery;
import org.eclipse.rdf4j.query.TupleQueryResult;
import org.eclipse.rdf4j.repository.sail.SailRepository;
import org.eclipse.rdf4j.repository.sail.SailRepositoryConnection;
import org.eclipse.rdf4j.rio.RDFFormat;
import org.eclipse.rdf4j.sail.memory.MemoryStore;
import org.quarser.Result;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * RDF4J load-then-query: Rio's JSON-LD parser into a MemoryStore (no inference, no persistence),
 * then RDF4J's SPARQL engine. A second stock engine, so that a result is not specific to Jena.
 * Values are converted to Jena nodes and rendered by {@link Result#row}, so rows compare equal.
 * Benchmark code only: RDF4J is a test-scope dependency.
 */
public final class Rdf4jContender {
    private Rdf4jContender() {}

    public static List<Result> run(Path file, List<Query> qs) throws IOException {
        SailRepository repo = new SailRepository(new MemoryStore());
        try {
            try (SailRepositoryConnection c = repo.getConnection(); InputStream in = Files.newInputStream(file)) {
                c.begin();
                c.add(in, file.toUri().toString(), RDFFormat.JSONLD);
                c.commit();
                List<Result> out = new ArrayList<>();
                for (Query q : qs) out.add(evaluate(c, q));
                return out;
            }
        } finally {
            repo.shutDown();
        }
    }

    static Result evaluate(SailRepositoryConnection c, Query q) {
        String text = q.toString();
        if (q.isAskType()) {
            boolean b = c.prepareBooleanQuery(text).evaluate();
            return Result.of(List.of("ASK"), List.of(Boolean.toString(b)));
        }
        List<String> vars = q.getResultVars();
        List<String> rows = new ArrayList<>();
        TupleQuery tq = c.prepareTupleQuery(text);
        try (TupleQueryResult r = tq.evaluate()) {
            for (BindingSet bs : r) {
                Node[] values = new Node[vars.size()];
                for (int i = 0; i < values.length; i++) {
                    Value v = bs.getValue(vars.get(i));
                    values[i] = v == null ? null : toJena(v);
                }
                rows.add(Result.row(values));
            }
        }
        return Result.of(vars, rows);
    }

    static Node toJena(Value v) {
        if (v instanceof IRI i) return NodeFactory.createURI(i.stringValue());
        if (v instanceof BNode) return NodeFactory.createBlankNode();
        Literal l = (Literal) v;
        if (l.getLanguage().isPresent()) return NodeFactory.createLiteralLang(l.getLabel(), l.getLanguage().get());
        return NodeFactory.createLiteralDT(l.getLabel(), TypeMapper.getInstance().getSafeTypeByName(l.getDatatype().stringValue()));
    }
}
