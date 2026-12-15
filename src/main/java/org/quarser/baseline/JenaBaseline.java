package org.quarser.baseline;

import org.apache.jena.graph.Node;
import org.apache.jena.query.*;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.riot.RDFDataMgr;
import org.apache.jena.riot.Lang;
import org.quarser.Engine;
import org.quarser.Result;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Load-then-query with stock Jena. It is both the correctness oracle and the performance competitor. */
public final class JenaBaseline implements Engine {
    @Override public String id() { return "jena-baseline"; }

    @Override
    public Result run(Path file, Query query) {
        Model model = org.apache.jena.rdf.model.ModelFactory.createDefaultModel();
        RDFDataMgr.read(model, file.toUri().toString(), Lang.JSONLD);
        return evaluate(model, query);
    }

    public static Result evaluate(Model model, Query query) {
        List<String> vars = query.getResultVars();
        List<String> rows = new ArrayList<>();
        try (QueryExecution qe = QueryExecutionFactory.create(query, model)) {
            ResultSet rs = qe.execSelect();
            while (rs.hasNext()) {
                QuerySolution qs = rs.next();
                StringBuilder sb = new StringBuilder();
                for (String v : vars) {
                    if (sb.length() > 0) sb.append('\t');
                    var n = qs.get(v);
                    sb.append(n == null ? "" : render(n.asNode()));
                }
                rows.add(sb.toString());
            }
        }
        Collections.sort(rows);
        return new Result(vars, rows);
    }

    private static String render(Node n) { return n.isBlank() ? "_:b" : n.toString(); }
}
