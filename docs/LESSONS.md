# Lessons learnt from the unified Quarser/Marser variants

Inspected 2026-12-15 by static reading of `quarser-java/` (variants v1–v7, runner, test, README) and the benchmark scripts/results under `benchmark/`. **Nothing was compiled or executed.** Result counts quoted below (99 / 86 / 0 on `SELECT * { ?s ?p ?o }`) come from the existing `quarser-java/README.md`, not from a new run. Git history was not available (the worktree's gitdir is missing), so nothing here is derived from commits.

Purpose: input to a clean rewrite. See [PROGRESS.md](../PROGRESS.md) if/when it exists.

## 1. Lessons about the idea

1. **Prove the saving before building the engine.**
   Every variant still adds each triple to a Jena graph while parsing (e.g. `defaultModel.add(nodeS, nodeP, nodeO)` in `variants/v6/MarserV6.java`), and the runner reports `modelSize` for every engine. So no variant can show that pushing BGP matching into the parser beats load-then-query, and the repo holds no such comparison.
   *Do:* first build a spike that parses JSON-LD without building a graph, matches one pattern, and is timed against Jena on the same file. If it shows no win, reframe the project before writing more.

2. **Define "correct" up front, with Jena as the oracle.**
   The README reports three different answers for the same query across engines (99 for `v3, v5_incremental, v51, v5join, v6`; 86 for `v5, v7`; 0 for `v2, v4_fullin, v4`). Compare result sets as multisets of bindings per query, not row counts, and make that the gate before any benchmark.

3. **Declare the supported subset and reject the rest loudly.**
   OPTIONAL was added in some variants and absent in others (`v3`, `v4_fullin`, `v7`). Lists are a "temp fix" (`//TODO: temp fix for lists` in `MarserV6.java`). `@context` is handled only where it appears before use. Write down the supported JSON-LD forms (expanded, flattened were benchmarked; compacted was not) and SPARQL features, and fail with a clear error outside them rather than returning wrong results.

4. **What is worth keeping from the design.**
   - One binder per triple pattern, specialised by which positions are constant (`SPO`, `SPVar`, `SVarO`, `SVarVar`, `VarPO`, `VarPVar`, `VarVarO`, `VarVarVar`).
   - Dispatch indexes keyed by subject, predicate or object, plus a catch-all list for all-variable patterns.
   - Wrapping merged bindings in a Jena `ResultSet`.
   - Joining during parsing (`JoinPB`, `JoinNaivePB`, `ChainVarPB` in `v5_incremental`). It is the only feature that could make the idea matter, and it exists only in the least mature variant.

## 2. Lessons about the engineering

5. **Do not keep every attempt side by side.**
   Nine variants total about 9,500 lines. Pairwise diffs between neighbours were 300–600 changed lines, much of it near-identical code, which hid real behavioural differences (v5 vs v6 give different results). `v1` is 496 lines with zero live lines. `v5_incremental` contains a third copy of the v2 binders used only by an unreferenced `JustParserV5`.
   *Do:* keep one live implementation; use git tags/branches for history. If strategies must coexist, use an interface with small differing classes, not copied packages.

6. **No global mutable state.**
   `MarserV6` holds its stacks, binder maps and blank-node map in `public static` fields reset by `preprocessQuery()`. That prevents concurrent queries, makes tests order-dependent, and is consistent with the benchmark launching a fresh JVM per query. Build an engine object per query with instance state.

7. **Split the parse loop.**
   `getBindings` is one very long `switch` over JSON tokens with the binding logic repeated across branches. Separate: token reader, node/property stack, binder dispatch, join/merge. Each part should be unit-testable alone.

8. **Do not time inside the hot loop.**
   `MarserV6.java` calls `System.currentTimeMillis()` 22 times, including around per-token binder calls. That adds per-token overhead at millisecond granularity, so "binding time" is largely noise. Time whole phases with `System.nanoTime()`, or use JMH or a profiler.

9. **Keep the engine/runner contract tight.**
   `Engines.java` re-implements each variant's original `run()` by hand, so adapters differ subtly. Define one interface (`Result run(Path data, Query q)`) and make every implementation satisfy it.

10. **Make documented inputs match the code.**
    - `init(String)` in `MarserV6` iterates a *directory* of `.jsonld` files, while the README quick start passes `data.jsonld`.
    - `TestV41` reads `src/test/resources/25/`, which is not present.
    - The benchmark scripts run the earlier `org.apache.jena.ldparser.Main` jar, not the unified variants, and use hardcoded absolute home-directory paths.
    Every command in a README should be exercised by CI.

11. **Do not commit generated or vendored material.**
    The tree contains `target/`, several prebuilt jars, generated LUBM data and IDE `.iml` files. Keep source, queries and scripts; fetch or generate the rest.

12. **Make experiments reproducible.**
    The recorded results have no Jena baseline, machine, JVM, heap, commit or dataset checksum. Each run should write a manifest: commit, JVM and heap, dataset and scale, query IDs, repetitions.

## 3. Variant disposition (from the static comparison)

| Variant | Disposition | Reason |
|---|---|---|
| `v1` | drop | all code commented out; not registered |
| `v2` | keep as baseline | simplest per-pattern binders; OPTIONAL merge present; returned 0 on `?s ?p ?o` per README |
| `v3` | drop | no OPTIONAL merge; superseded |
| `v4_fullin` | drop | no OPTIONAL merge; 0 results per README; carries a nested v2 copy |
| `v4` | keep as candidate | only non-incremental design (hashed binders, `Node2`); 0 results per README, cause unknown |
| `v5` | drop/fold | 86 results per README; superseded by v6 |
| `v5_incremental` `MarserV5`, `MarserV51` | drop | near-copy of `v5`; v51's `init()` split is a feature to port |
| `v5_incremental` `MarserV5Join` | port the join binders only | the only in-parse join |
| `v5_incremental` `JustParserV5` + nested `v2/bindings` | drop | referenced nowhere else |
| `v6` | reference engine | 99 results per README; OPTIONAL merge present |
| `v7` | park | `MultiBP` (several binders per subject) is the one new idea; no OPTIONAL merge; 86 results per README |

Open risks before deleting anything: (a) the counts above are from a 99-triple sample and are unreproduced; (b) v6's `PatternBinder` has no `evalFilters` or `reset()` that v5's has, so FILTER handling may have regressed; (c) confirm the original branches still exist in the parent repository.

## 4. Proposed shape for the rewrite

```
quarser/
  core/        Engine interface, Result, supported-subset checks
  parse/       JSON-LD token reader + node stack (no SPARQL knowledge)
  bind/        PatternBinder (8 shapes), dispatch index, filters
  join/        merge strategies: post-parse first, then in-parse
  baseline/    Jena load-then-query (oracle and competitor)
  test/        oracle comparison on small fixtures and LUBM Q1–Q14
  bench/       one runner, manifest output, plotting scripts
docs/          supported subset, decisions, results
```

Build order, each step gated on the previous:

1. Baseline, oracle test, fixtures.
2. Parser that emits triples and tracks nodes.
3. Single-pattern binding without building a graph.
4. Spike benchmark against the baseline. **Stop and rethink if there is no win.**
5. Post-parse joins and OPTIONAL.
6. In-parse joins.

Port from the old code only: v6's binder shapes and dispatch maps, v5join's join binders, and the per-query SPARQL-to-patterns step (`queryToParsedQuery`).
