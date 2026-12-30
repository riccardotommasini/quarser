# Quarser · Working abstract

An application may ask the same question of thousands of JSON-LD documents, each read only once. If we know the SPARQL query in advance, how much of the work of parsing each document can we avoid?

We study *query-driven parsing* of JSON-LD, drawing on in situ query processing in NoDB and projection pushdown in Mison. A SPARQL query can name an RDF predicate without saying where it occurs in the JSON tree. For example, a query for all names may need to look inside `brand`. In a Common Crawl sample of 761 product descriptions sharing the same `@context`, 58 expressed `brand` as a string and 493 as an object containing a `name`.

Quarser answers a SPARQL basic graph pattern with fixed predicates in one pass without materialising the RDF graph. It uses the query’s predicates to avoid expanding irrelevant literals and node references while still tokenising the entire document. If a value selected for skipping embeds a node description, the prototype refuses the input. On flattened WatDiv documents without an explicit context, selective expansion reduced median end-to-end query time by 16.5–53.8% across four query templates at two scales, relative to the same streaming evaluator with full expansion.

For recurring workloads, we propose to specialise parsers to the layouts observed under each context and check those assumptions as documents arrive. Publishers can help by using `@id` references and describing linked nodes separately when queries often request their properties independently of the link.

## What the workload could add

Consider the paper’s Ada and Bob example. Both layouts below use the same context and express the same three triples. The first embeds Bob under Ada’s `knows` property. The second keeps the link and moves Bob’s description alongside Ada’s.

| Query | Bob embedded | Bob described separately |
| --- | --- | --- |
| Return all names | The selective reader refuses the nested value. Full expansion returns Ada and Bob. | The selective reader returns both names and emits two triples. |
| Return the names of people each person knows | The selective reader returns Ada paired with Bob’s name. | The selective reader returns the same pair. |

This distinction suggests a way to generate a specialised parser for a workload. Identify recurring contexts and resolve keys under each active context. For each query, find paths on which a requested predicate occurs below an unrequested one, such as `brand.name` for the names query. Use their frequency to choose which cases to optimise. A generated reader could check each occurrence of `brand`, leave a string or bare reference unexpanded, and descend into an embedded node. A new layout must trigger a check even if every training document had the same shape.

Publishers can use the [W3C Streaming JSON-LD note, §3.2](https://www.w3.org/TR/json-ld11-streaming/) for key order. Where present, put `@context` first and `@type` next. The additional choice is *where to describe a node*. When moving a description, preserve its identifier and the meaning of its terms under the destination context. Check that the two serialisations yield the same RDF graph.

**Test of the guideline.** Hold the graph and context fixed. Compare embedding with linking by `@id` for queries that ask for names alone and queries that also traverse the link. Run full and selective expansion on both layouts. Report refusals separately from timings and check every answer against the same graph. For a generated parser, learn layouts on one set of documents and measure coverage, fallback frequency and end-to-end time on unseen documents, including how many documents repay the cost of generation.

## Future work · From parser events to graph patterns

In ISAC we explored compiling SPARQL graph patterns into complex event processing (CEP) patterns over a stream of RDF triples. Quarser’s parser could also tell the matcher when a JSON-LD node object closes. When can the matcher then discard partial matches? The [W3C Streaming JSON-LD note, §§3–4](https://www.w3.org/TR/json-ld11-streaming/) specifies key ordering for streaming documents and separately recommends ways to group RDF triples for serialisation. Its key ordering alone allows the same subject to be described again. If a publisher guarantees that all triples of interest for a subject occur in one node object, a matcher can complete a star pattern for that subject when the object closes, regardless of property order. An open question is which guarantees let a compiler reduce the number of event orderings it must consider and the state it must retain while preserving SPARQL answer multiplicities.

**Example for the discussion.** Consider `?p :name ?n . ?p :knows ?o`. Ada’s name and her link to Bob can appear in either order in one object, or in two objects with the same `@id`. All three layouts returned the same single binding in the store and both Rust streaming readers. A matcher that discards Ada’s partial match at the first closing brace would miss the answer in the split case. This check illustrates the condition for the proposed optimisation. It does not evaluate a CEP implementation.

## Evidence for revision

- **ISAC.** The [compiler](../isac/src/main/java/fr/liris/insa/isac/ISACCompiler.java) generates Esper EPL patterns for permutations of triple patterns. The [order and replay pilot](../isac/experiments/streaming-model/REPORT.md) compared one-pass execution with replay for selected `SELECT DISTINCT` queries. Preserving multiplicities for ordinary `SELECT` remains an open requirement for the proposed translation.

- **Prior work.** [NoDB, §3.1](https://scholar.harvard.edu/files/stratos/files/nodb-cacm.pdf#page=3) motivates selective conversion over raw data. [Mison, §§3.2 and 5](https://www.microsoft.com/en-us/research/wp-content/uploads/2017/05/mison-vldb17.pdf) projects JSON paths and checks predictions about field positions. [JSON-LD 1.1](https://www.w3.org/TR/json-ld11/) defines node references and scoped contexts.
- **Exploratory observation.** The 18 `schema.org-registered.*.sha` lists in `../quarser/data/cc/CC-MAIN-2026-47/datasets/` contain 28,526 distinct documents sampled by size and nesting depth. Select JSON objects with exactly the string values `"https://schema.org"` for top-level `@context` and `"Product"` for top-level `@type`. Of 761 such objects, 565 have a `brand` key. Its value is a string in 58, an object with a `name` key in 493, another object in 4, and null in 10. These are counts of JSON shapes in this sample. They do not measure parser performance or estimate prevalence on the Web.
- **Prototype.** The Rust [query compiler](crates/bench/src/pushdown.rs) and [expansion code](crates/oxjsonld-nodb/src/expansion.rs) specialise one pass for one query. The selective reader refuses unsupported structures in a value it tries to skip. The two example layouts were checked locally with `baseline-jsonld-store`, `quarser-push-stream` and `quarser-skip-stream`. Parser generation for a workload and automatic layout discovery remain proposals.
- **Timing.** For [scale 1](results/vm377b/step-rust377b-s001.csv) and [scale 10](results/vm377b/step-rust377b-s010.csv), compute `100 × (1 − median(skip) / median(full))` on `wall_pc_s` for `quarser-skip-stream` and `quarser-push-stream` respectively. Each median covers 30 fresh processes with a warm file cache. The reductions for S2, L2, F3 and C3 were 50.6%, 53.8%, 46.7% and 22.6% at scale 1, and 52.4%, 52.3%, 48.1% and 16.5% at scale 10. The [answer checks](results/vm377b/log-rust377b-gate.txt) cover 26 and 93 query instances respectively. These runs compare parsing strategies on a fixed layout. They do not measure the effect of changing the layout.

## Theoretical foundations and reading order

**How much of a JSON tree can we ignore while preserving the answers to a query over its RDF graph?** This is the question that connects Quarser to work on document projection. NoDB and Mison motivate doing less work as we read. Projection gives us a way to state which work we can safely omit. Program specialisation explains how to turn that decision into a reusable parser. Stream processing helps us decide when to release the state of a match.

### 1. Document projection

Start with Benzaken et al., [Type-Based XML Projection](https://usr.lmf.cnrs.fr/~kn/files/vldb2006.pdf) (VLDB 2006), §4. Read Theorems 4.5 and 4.7 together. Which structural assumptions suffice for soundness? Under which restrictions is the analysis also complete? The [extended treatment](https://arxiv.org/abs/1104.2079) also considers projection for several queries.

Then read Marian and Siméon, [Projecting XML Documents](https://www.vldb.org/conf/2003/papers/S08P01.pdf) (VLDB 2003), §§3–5. They analyse the paths a query uses and turn that analysis into four actions on SAX events, `Skip`, `KeepSubtree`, `Keep` and `Move`. Compare the decisions each action makes with `READ`, `CHECK_LEAF`, `VISIT` and `SEMANTIC` in the [proposed parser generator](parser-generator.pdf).

For a document $D$ and a query $Q$, the aim is to find a projection $\pi_Q$ such that

$$
Q(D) = Q(\pi_Q(D)).
$$

For Quarser the query and the parser see different structures. A SPARQL pattern names a predicate in the graph. It gives us no path to that predicate in the tree. For example, a query for names can ignore the edge labelled `brand` and still need the description inside `brand`. This is the reason for `VISIT`.

**What we need to prove.** Let $W$ be a workload of plain `SELECT` queries with fixed-predicate basic graph patterns over the default graph, $K$ the contexts known at generation time and $H$ the layout conditions. Let $\mathcal{L}(H)$ contain the valid documents in the supported JSON-LD fragment that satisfy $H$. For every $J \in \mathcal{L}(H)$ and every $Q \in W$, we want

$$
\mathrm{Eval}(Q,\mathcal{R}(J))
=
\mathrm{Eval}(Q,\mathcal{R}_{W,K,H}(J)).
$$

Here $\mathcal{R}(J)$ is the graph obtained by full JSON-LD processing. $\mathcal{R}_{W,K,H}(J)$ denotes the graph of triples routed to the workload, even when the parser feeds the matchers directly. Both interpretations use the same base IRI and context environment. Equality is equality of solution multisets up to blank node renaming. Repeating an RDF triple adds no match, but two distinct matches can yield the same projected answer. This is a proof obligation for the generator. We should report refusals separately so that we can also assess how much of the intended input the parser accepts.

### 2. Program specialisation

Read Jones, Gomard and Sestoft, [Partial Evaluation and Automatic Program Generation](https://raspi.itu.dk/people/sestoft/pebook/) (1993), chapters 1 and 4 and §5.2 on binding-time analysis. Then read Rompf and Amin, [A SQL to C Compiler in 500 Lines of Code](https://www.cs.purdue.edu/homes/rompf/papers/rompf-icfp15.pdf) (ICFP 2015), for the application of Futamura projections to query compilation.

If we know $x$ in advance, we can specialise a program $P$ so that $P_x(y) = P(x,y)$. For the [generator pseudocode](parser-generator.tex), the corresponding equation is

$$
P_{W,K,H} = \operatorname{specialise}(P,W,K,H).
$$

At generation time we know the patterns, which matchers need each predicate, and any supplied contexts and layout guarantees. At run time we discover the active context $C$ at each key, the shape of the value, the RDF terms and the bindings. The generator can precompute a handler for a known pair $(C,\mathrm{key})$ and build one on demand for a new pair. A table of handlers is one way to represent the specialised program.

### 3. Automata for nested data

Read Jiang et al., [JPStream](https://www.cs.ucr.edu/~ufaro001/assets/pdf/ASPLOS19.pdf) (ASPLOS 2019), alongside NoDB and Mison. Section 3 combines JSON syntax and JSONPath queries in a streaming automaton. Section 5 uses learned constraints to help parallel processing. What can we compile when a query supplies predicate IRIs and shared variables in place of JSON paths?

For the underlying model, read Alur and Madhusudan, [Visibly Pushdown Languages](https://www.cis.upenn.edu/~alur/Stoc04.pdf) (STOC 2004) and [Adding Nesting Structure to Words](https://www.cis.upenn.edu/~alur/Jacm09.pdf) (JACM 2009), §§2–3. Opening and closing delimiters tell the reader when to push and pop a frame. A separate question is how much information about RDF terms must survive a pop so that two descriptions can join on the same identifier.

### 4. Streamability and memory

Koch et al., [Schema-based Scheduling of Event Processors and Buffer Minimization for Queries on Structured Data Streams](https://arxiv.org/abs/cs/0406016) (VLDB 2004), show how FluX uses ordering constraints in a DTD to schedule work. Look at `on-first past`. What tells a processor that it has seen the last event relevant to a computation?

Tucker et al., [Exploiting Punctuation Semantics in Continuous Data Streams](https://dsf.berkeley.edu/cs286/papers/punctuations-tkde2003.pdf) (TKDE 2003), §5, give invariants for what an operator can pass on, what it must keep and which punctuations it can propagate.

Read these against the [W3C Streaming JSON-LD note](https://www.w3.org/TR/json-ld11-streaming/), §§3–4. Key order helps the parser interpret an object. To treat `end_node(s)` as a punctuation, the matcher needs a guarantee that no later description can add a relevant outgoing triple for $s$. Under that guarantee we can finish a star centred on $s$ and release its local bindings. We may still need the resulting rows for joins with other subjects. Checking the guarantee also costs memory if we record the identifiers of closed subjects.

### 5. Conjunctive queries and complex event recognition

For the connection to ISAC, read Pinto and Riveros, [Complex Event Recognition Meets Hierarchical Conjunctive Queries](https://arxiv.org/pdf/2408.01652) (2024), §4, Theorems 4.1 and 4.2. Their results relate parallelized complex event automata to full hierarchical conjunctive queries under bag semantics and identify a boundary within the acyclic queries for that model.

Consider the body of the second query in the generator example, before projecting onto `?n`. Treat each predicate as a binary relation and keep all variables.

```sparql
?p ex:name  ?n .
?p ex:knows ?f .
?f ex:name  ?m .
```

A query is hierarchical if, for every pair of variables, the sets of atoms containing them are disjoint or one contains the other. The first two atoms form a hierarchical star. In the full query, `?p` occurs in atoms $\{1,2\}$ and `?f` in $\{2,3\}$. The sets overlap at the link and neither contains the other. The query is acyclic and non-hierarchical.

This gives us a concrete question for ISAC. Can we complete the first two atoms when the description of `?p` closes, then join the resulting rows with the names of `?f`? The expressiveness result concerns a particular automaton model. It leaves open how much state a one-pass evaluator with a separate join operator needs.

### 6. Schema inference and context discovery

Read Baazizi et al., [Parametric Schema Inference for Massive JSON Datasets](https://arpi.unipi.it/bitstream/11568/1000894/2/main_vj.pdf), §§4–6. For a recurring context, which properties take scalar values, which contain references and which embed descriptions? The active context gives us the meaning of `brand`. The observations above tell us how publishers have represented its values.

Use observed frequencies to choose which cases to specialise. A decision to skip a subtree needs a publisher guarantee or a check on the current document. For example, even if every `brand` in the training data was a string, the next one could contain a name. The generated reader must visit that description or refuse the input before returning answers.

**Suggested reading order.** Start with *Type-Based XML Projection*, *Projecting XML Documents* and *JPStream* to frame the problem. Then read about partial evaluation for the generator, FluX and punctuation for memory, and Pinto and Riveros for ISAC. Return to nested words for the parser model and schema inference for context discovery.
