package org.quarser.bench;

import org.quarser.contenders.Contenders;
import org.quarser.Result;

import java.util.List;

/**
 * Runs one contender once on one workload and exits 0 on success; an OutOfMemoryError ends the JVM
 * non-zero. scripts/bench/min-heap.sh runs it with shrinking -Xmx to find the smallest heap each
 * contender needs.
 * usage: MemoryProbe contender scale workload
 */
public final class MemoryProbe {
    public static void main(String[] a) throws Exception {
        var file = Workloads.file(a[1]);
        var queries = Workloads.workload(a[2]);
        long t = System.nanoTime();
        List<Result> rs = Contenders.run(a[0], file, queries);
        long ms = (System.nanoTime() - t) / 1_000_000;
        long rows = 0; for (Result r : rs) rows += r.size();
        System.out.println("ok " + ms + " ms, " + rows + " rows");
    }
}
