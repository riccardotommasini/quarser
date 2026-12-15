package org.quarser.bind;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Maps the variable names of one query to dense ids, so rows are arrays, not maps. */
public final class VarTable {
    private final Map<String, Integer> ids = new HashMap<>();
    private final List<String> names = new ArrayList<>();

    public int id(String name) {
        return ids.computeIfAbsent(name, n -> { names.add(n); return names.size() - 1; });
    }

    /** The id of a variable, or -1 if no pattern mentions it. */
    public int idOrAbsent(String name) { return ids.getOrDefault(name, -1); }

    public int size() { return names.size(); }
}
