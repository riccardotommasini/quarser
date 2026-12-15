# Motivation: agents and short-lived data

Recorded 2026-12-15 from the project owner's framing. Nothing here is measured yet; see [BENCHMARKS.md](BENCHMARKS.md) for what is.

## Claim to test

LLM agents write small, targeted queries over data they meet once: a tool response, a fetched page, an API payload. They create many small, short-lived databases. Loading each into an indexed store costs more than the question is worth. Evaluating the query directly while the document is parsed avoids the load, the graph and most of the memory.

## Supporting reference (to verify before citing)

The owner reports that a keynote at VLDB (speaker from Databricks) said agents create a lot of small, short-lived databases. Not yet checked against a source: find the talk, speaker and date, and cite it properly, or drop the reference.

## Consequences for the evaluation

- Regime: a fresh process, a small or medium document (1 KB to 1 MB), 1 to 3 queries, latency measured end to end. The warm-JVM JMH runs on large LUBM files do not cover this.
- Honest limit: when many queries run over the same data, indexing wins (first estimate: break-even near 17 queries at LUBM 25, extrapolated, unmeasured). The paper must state the regime.
- Result shape for agents: `MATCHED` retention returns the supporting triples, usable as provenance in a prompt.
- `ASK` and `LIMIT` allow early exit: stop parsing once the answer is complete. Indexing cannot do this. Measure bytes of input avoided.
- `LIMIT` without `ORDER BY` is nondeterministic, so the oracle check is: the count equals min(limit, full result size) and every row is in the full result.
- Real-data route 1 (Common Crawl schema.org: many small messy documents) is the matching input.
