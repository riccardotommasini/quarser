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
        if (query.isAskType()) {
            try (QueryExecution qe = QueryExecutionFactory.create(query, model)) {
                return Result.of(List.of("ASK"), List.of(Boolean.toString(qe.execAsk())));
            }
        }
        List<String> vars = query.getResultVars();
        List<String> rows = new ArrayList<>();
        try (QueryExecution qe = QueryExecutionFactory.create(query, model)) {
            ResultSet rs = qe.execSelect();
            while (rs.hasNext()) {
                QuerySolution qs = rs.next();
                Node[] values = new Node[vars.size()];
                for (int i = 0; i < values.length; i++) {
                    var n = qs.get(vars.get(i));
                    values[i] = n == null ? null : n.asNode();
                }
                rows.add(Result.row(values));
            }
        }
        return Result.of(vars, rows);
    }
}
