package org.quarser;

import java.util.List;

/**
 * Canonical, comparable query result: one string per solution, sorted, so two engines
 * agree iff their rows are equal as multisets. Blank nodes are rendered as "_:b" (labels
 * differ across parsers); a stricter comparison is an open item, see PROGRESS.md.
 */
public record Result(List<String> vars, List<String> rows) {
    public int size() { return rows.size(); }
}
