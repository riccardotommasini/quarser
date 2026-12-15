package org.quarser;

import org.apache.jena.graph.Node;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Canonical, comparable query result: one string per solution, sorted, so two engines
 * agree iff their rows are equal as multisets. Blank nodes are rendered as "_:b" (labels
 * differ across parsers); a stricter comparison is an open item, see PROGRESS.md.
 * Every engine builds its rows through {@link #row}, so the rendering cannot drift apart.
 */
public record Result(List<String> vars, List<String> rows) {
    public int size() { return rows.size(); }

    /** Sorts a copy of the rows. */
    public static Result of(List<String> vars, List<String> rows) {
        List<String> sorted = new ArrayList<>(rows);
        Collections.sort(sorted);
        return new Result(List.copyOf(vars), Collections.unmodifiableList(sorted));
    }

    /** One solution: values in variable order, null for unbound, tab-separated. */
    public static String row(Node[] values) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < values.length; i++) {
            if (i > 0) sb.append('\t');
            sb.append(render(values[i]));
        }
        return sb.toString();
    }

    public static String render(Node n) { return n == null ? "" : n.isBlank() ? "_:b" : n.toString(); }
}
