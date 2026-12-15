package org.quarser.bench;

import org.apache.jena.query.Query;
import org.apache.jena.query.QueryFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** The LUBM queries and data files the benchmarks and probes run the contenders on. */
public final class Workloads {
    private Workloads() {}

    /**
     * Workload names: a single LUBM query ("Q9") or all fourteen in one pass over the data ("ALL14"), with an
     * optional bound: "-ASK" turns every query into an ASK, "-L5" adds LIMIT 5. Example: "Q9-L1", "ALL14-ASK".
     */
    public static List<Query> workload(String name) {
        String base = name, bound = "";
        int dash = name.indexOf('-');
        if (dash >= 0) { base = name.substring(0, dash); bound = name.substring(dash + 1); }
        List<Query> qs = new ArrayList<>();
        if (base.equals("ALL14")) for (int i = 1; i <= 14; i++) qs.add(lubm(i));
        else qs.add(lubm(Integer.parseInt(base.substring(1))));
        for (int i = 0; i < qs.size(); i++) {
            Query q = qs.get(i);
            if (bound.equals("ASK")) q.setQueryAskType();
            else if (bound.startsWith("L")) q.setLimit(Long.parseLong(bound.substring(1)));
            else if (!bound.isEmpty()) throw new IllegalArgumentException(name);
        }
        return qs;
    }

    public static Query lubm(int n) {
        try { return QueryFactory.create(Files.readString(Path.of("queries/lubm/Q" + n + ".sparql"))); }
        catch (IOException e) { throw new IllegalStateException(e); }
    }

    public static Path file(String scale) {
        return Path.of(String.format("data/lubm/scale_%03d/inferred/dataset_flattened.jsonld", Integer.parseInt(scale)));
    }
}
