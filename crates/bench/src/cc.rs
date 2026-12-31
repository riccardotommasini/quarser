//! Real JSON-LD (Common Crawl pages): differential test and coarse timing of the skipping parser against the stock parser into Oxigraph.
//!
//! `bench cc SHA_FILE CC_DIR CTX_FILE QUERY_DIR [LIMIT]`
//!  * documents: `CC_DIR/docs/<2 hex>/<sha>.jsonld`, page IRI (the base) from `CC_DIR/manifest.jsonl`, schema.org context from CTX_FILE,
//!    served to the parser through the document-loader callback (no network);
//!  * oracle per (document, query): stock `oxjsonld` into an in-memory Oxigraph `Store`, then the query (same oracle as everywhere else);
//!  * candidate: the vendored parser with the query's predicates as property filter, answered by `pushdown::Compiled`;
//!    two profiles: `streaming` (no buffering, `@context` and `@type` must come early) and `default` (buffers objects);
//!  * outcomes per pair: AGREE, DIFFER, REFUSED (the candidate says it cannot answer faithfully), ORACLE-ERR (the stock parser fails).
use crate::pushdown::Compiled;
use oxigraph::store::Store;
use std::collections::{BTreeMap, HashMap, HashSet};
use std::sync::Arc;
use std::time::Instant;

fn unescape(s: &str) -> String { s.replace("\\u0026", "&").replace("\\/", "/").replace("\\\"", "\"").replace("\\\\", "\\") }

fn manifest_urls(path: &str, want: &HashSet<String>) -> HashMap<String, String> {
    use std::io::BufRead;
    let mut m = HashMap::new();
    for line in std::io::BufReader::new(std::fs::File::open(path).expect("manifest")).lines() {
        let line = line.unwrap();
        let Some(i) = line.find("\"sha256\": \"") else { continue };
        let sha = &line[i + 11..i + 11 + 64];
        if !want.contains(sha) || m.contains_key(sha) { continue; }
        if let Some(j) = line.find("\"url\": \"") {
            let rest = &line[j + 8..];
            let mut end = 0; let b = rest.as_bytes();
            while end < b.len() && b[end] != b'"' { if b[end] == b'\\' { end += 1; } end += 1; }
            m.insert(sha.to_string(), unescape(&rest[..end.min(rest.len())]));
        }
    }
    m
}

fn render(v: &Option<oxrdf::Term>) -> String {
    match v { None => String::new(), Some(oxrdf::Term::BlankNode(_)) => "_:b".to_string(), Some(t) => t.to_string() }
}

#[allow(deprecated)]
fn oracle(doc: &[u8], base: &str, ctx: &Arc<Vec<u8>>, queries: &[String]) -> Result<Vec<Vec<String>>, String> {
    let c = ctx.clone();
    let parser = oxjsonld::JsonLdParser::new().with_base_iri(base).map_err(|e| e.to_string())?.for_reader(doc)
        .with_load_document_callback(move |url, _| Ok(oxjsonld::JsonLdRemoteDocument { document: (*c).clone(), document_url: url.into() }));
    let store = Store::new().map_err(|e| e.to_string())?;
    for q in parser { store.insert(&q.map_err(|e| e.to_string())?).map_err(|e| e.to_string())?; }
    let mut out = Vec::new();
    for text in queries {
        let (_, rows) = crate::run_query(&store, text, true)?;
        out.push(rows);
    }
    Ok(out)
}

fn candidate(doc: &[u8], base: &str, ctx: &Arc<Vec<u8>>, c: &mut Compiled, streaming: bool, cache: Option<&oxjsonld_nodb::SharedContextCache>) -> Result<Vec<String>, String> {
    let cc = ctx.clone();
    let preds: HashSet<String> = c.predicates().into_iter().collect();
    let mut p = oxjsonld_nodb::JsonLdParser::new().with_base_iri(base).map_err(|e| e.to_string())?;
    if streaming { p = p.with_profile(oxjsonld_nodb::JsonLdProfile::Streaming).with_late_type(); }
    if let Some(k) = cache { p = p.with_shared_context_cache(k.clone()); }
    let p = p.with_property_filter(preds).for_reader(doc)
        .with_load_document_callback(move |url, _| Ok(oxjsonld_nodb::JsonLdRemoteDocument { document: (*cc).clone(), document_url: url.into() }));
    for q in p { c.push(&q.map_err(|e| e.to_string())?); }
    Ok(vec![])
}

/// Where the time goes on small real pages: processing the schema.org context versus the rest of the parse (stock parser, quads counted).
fn cost_split(shas: &[String], urls: &HashMap<String, String>, cc_dir: &str, ctx: &Arc<Vec<u8>>) {
    let count = |doc: &[u8], base: &str| -> usize {
        let c = ctx.clone();
        let p = oxjsonld::JsonLdParser::new().with_base_iri(base).unwrap().for_reader(doc)
            .with_load_document_callback(move |url, _| Ok(oxjsonld::JsonLdRemoteDocument { document: (*c).clone(), document_url: url.into() }));
        p.filter(|q| q.is_ok()).count()
    };
    let (mut full, mut ctx_only, mut bytes, mut n, mut quads) = (0f64, 0f64, 0usize, 0usize, 0usize);
    for sha in shas {
        let Some(base) = urls.get(sha) else { continue };
        let Ok(doc) = std::fs::read(format!("{cc_dir}/docs/{}/{sha}.jsonld", &sha[..2])) else { continue };
        let t = Instant::now(); let q = count(&doc, base); full += t.elapsed().as_secs_f64();
        let t = Instant::now(); count(br#"{"@context":"http://schema.org","@id":"http://e/x"}"#, base); ctx_only += t.elapsed().as_secs_f64();
        bytes += doc.len(); n += 1; quads += q;
    }
    // the vendored parser on the context-only document: private cache per parse vs one cache shared by all parses
    let vend = |cache: Option<&oxjsonld_nodb::SharedContextCache>| {
        let c = ctx.clone();
        let mut p = oxjsonld_nodb::JsonLdParser::new().with_base_iri("http://e/").unwrap();
        if let Some(k) = cache { p = p.with_shared_context_cache(k.clone()); }
        p.for_reader(&br#"{"@context":"http://schema.org","@id":"http://e/x"}"#[..])
            .with_load_document_callback(move |url, _| Ok(oxjsonld_nodb::JsonLdRemoteDocument { document: (*c).clone(), document_url: url.into() })).count()
    };
    let k = oxjsonld_nodb::SharedContextCache::default();
    vend(Some(&k));
    let t = Instant::now(); for _ in 0..n { vend(None); } let private = t.elapsed().as_secs_f64();
    let t = Instant::now(); for _ in 0..n { vend(Some(&k)); } let shared = t.elapsed().as_secs_f64();
    println!("\ncontext-only parse, vendored parser: private cache {:.2} ms, shared cache of the parsed context {:.2} ms", private * 1000.0 / n as f64, shared * 1000.0 / n as f64);
    println!("\ncost split over {n} documents ({} bytes, {quads} quads, stock parser, null sink): whole parse {:.1} ms/doc; the same call on an empty document that only loads the schema.org context {:.1} ms/doc", bytes, full * 1000.0 / n as f64, ctx_only * 1000.0 / n as f64);
}

pub fn run(sha_file: &str, cc_dir: &str, ctx_file: &str, qdir: &str, limit: usize) {
    let shas: Vec<String> = std::fs::read_to_string(sha_file).expect("sha file").lines().take(limit).map(|s| s.trim().to_string()).collect();
    let want: HashSet<String> = shas.iter().cloned().collect();
    let urls = manifest_urls(&format!("{cc_dir}/manifest.jsonl"), &want);
    let ctx = Arc::new(std::fs::read(ctx_file).expect("context"));
    let mut qfiles: Vec<_> = std::fs::read_dir(qdir).expect("query dir").map(|e| e.unwrap().path()).filter(|p| p.extension().is_some_and(|x| x == "sparql")).collect();
    qfiles.sort();
    let texts: Vec<String> = qfiles.iter().map(|p| std::fs::read_to_string(p).unwrap()).collect();
    let names: Vec<String> = qfiles.iter().map(|p| p.file_stem().unwrap().to_string_lossy().to_string()).collect();
    println!("documents {} (urls found {}), queries {}", shas.len(), urls.len(), names.len());
    // outcome counts per (query, mode)
    let shared = if std::env::var("CC_SHARED_CTX").is_ok() { Some(oxjsonld_nodb::SharedContextCache::default()) } else { None };
    cost_split(&shas, &urls, cc_dir, &ctx);
    let mut counts: BTreeMap<(String, &str, String), usize> = BTreeMap::new();
    let mut reasons: BTreeMap<(&str, String), usize> = BTreeMap::new();
    let mut shown = 0;
    let mut agreed: Vec<(usize, usize)> = Vec::new(); // (document index, query index)
    let mut docs_kept: Vec<(Vec<u8>, String)> = Vec::new();
    let (mut t_oracle, mut t_skip) = ([0f64; 2], [0f64; 2]);
    let mut oracle_err: BTreeMap<String, usize> = BTreeMap::new();
    for sha in &shas {
        let Some(base) = urls.get(sha) else { continue };
        let Ok(doc) = std::fs::read(format!("{cc_dir}/docs/{}/{sha}.jsonld", &sha[..2])) else { continue };
        let t = Instant::now();
        let orc = match oracle(&doc, base, &ctx, &texts) {
            Ok(o) => o,
            Err(e) => { *oracle_err.entry(e.chars().take(70).collect()).or_default() += 1; for n in &names { *counts.entry((n.clone(), "both", "ORACLE-ERR".into())).or_default() += 1; } continue; }
        };
        let to = t.elapsed().as_secs_f64();
        docs_kept.push((doc.clone(), base.clone()));
        for (mi, (mode, streaming)) in [("streaming", true)].into_iter().enumerate() {
            t_oracle[mi] += to;
            for (qi, text) in texts.iter().enumerate() {
                let Ok(mut c) = Compiled::compile(text) else { *counts.entry((names[qi].clone(), mode, "COMPILER-REFUSES".into())).or_default() += 1; continue };
                if std::env::var("CC_TRACE").is_ok() { eprintln!("{mode} {} {sha}", names[qi]); }
                let t = Instant::now();
                let r = candidate(&doc, base, &ctx, &mut c, streaming, shared.as_ref());
                let res = match r {
                    Ok(_) => { let mut rows: Vec<String> = c.finish().iter().map(|r| r.iter().map(render).collect::<Vec<_>>().join("\t")).collect(); rows.sort(); Ok(rows) }
                    Err(e) => Err(e),
                };
                t_skip[mi] += t.elapsed().as_secs_f64();
                let outcome = match res {
                    Ok(rows) if rows == orc[qi] => { agreed.push((docs_kept.len() - 1, qi)); "AGREE" }
                    Ok(rows) => { if shown < 6 { shown += 1; println!("DIFFER {mode} {} {sha} oracle {} rows, candidate {} rows", names[qi], orc[qi].len(), rows.len()); } "DIFFER" }
                    Err(e) => { *reasons.entry((mode, e.chars().take(110).collect())).or_default() += 1; "REFUSED" }
                };
                *counts.entry((names[qi].clone(), mode, outcome.into())).or_default() += 1;
            }
        }
    }
    println!("\noutcomes per query and mode:");
    for ((q, m, o), n) in &counts { println!("  {q:16} {m:10} {o:18} {n}"); }
    let mut tot: BTreeMap<(&str, String), usize> = BTreeMap::new();
    for ((_, m, o), n) in &counts { *tot.entry((m, o.clone())).or_default() += n; }
    println!("\ntotals:");
    for ((m, o), n) in &tot { println!("  {m:10} {o:18} {n}"); }
    println!("\nrefusal reasons (candidate):");
    for ((m, r), n) in &reasons { println!("  {n:6} {m:9} {r}"); }
    if !oracle_err.is_empty() { println!("\noracle errors:"); for (r, n) in &oracle_err { println!("  {n:6} {r}"); } }
    println!("\nin-process time over all pairs (single run, indicative only): oracle parse+load+all queries {:.2}s / candidate streaming {:.2}s (oracle counted once per document; the default profile is not supported with the property filter)", t_oracle[0], t_skip[0]);

    // timing on the pairs both accepted (single run, one pair at a time, parse + load + query each time, as a cold start per pair would)
    let reps: usize = std::env::var("CC_REPS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    for rep in 1..=reps { if agreed.is_empty() { break; }
        let cache = oxjsonld_nodb::SharedContextCache::default();
        let (mut ta, mut tb, mut tc, mut td) = (0f64, 0f64, 0f64, 0f64);
        for &(di, qi) in &agreed {
            let (doc, base) = (&docs_kept[di].0, &docs_kept[di].1);
            let t = Instant::now(); let _ = oracle(doc, base, &ctx, &texts[qi..qi + 1]); ta += t.elapsed().as_secs_f64();
            // control: vendored parser, whole document, shared context cache, into a store
            let t = Instant::now();
            {
                let c = ctx.clone();
                let p = oxjsonld_nodb::JsonLdParser::new().with_base_iri(base.as_str()).unwrap().with_shared_context_cache(cache.clone()).for_reader(&doc[..])
                    .with_load_document_callback(move |url, _| Ok(oxjsonld_nodb::JsonLdRemoteDocument { document: (*c).clone(), document_url: url.into() }));
                let store = Store::new().unwrap();
                for q in p { let q = q.unwrap(); let q = oxrdf::Quad::new(q.subject, q.predicate, q.object, q.graph_name); store.insert(&q).unwrap(); }
                let _ = crate::run_query(&store, &texts[qi], false);
            }
            tb += t.elapsed().as_secs_f64();
            let mut c = Compiled::compile(&texts[qi]).unwrap();
            let t = Instant::now(); let _ = candidate(doc, base, &ctx, &mut c, true, Some(&cache)); let _ = c.finish(); tc += t.elapsed().as_secs_f64();
            let mut c = Compiled::compile(&texts[qi]).unwrap();
            let t = Instant::now(); let _ = candidate(doc, base, &ctx, &mut c, true, None); let _ = c.finish(); td += t.elapsed().as_secs_f64();
        }
        let n = agreed.len() as f64;
        println!("\ntiming rep {rep}/{reps} over {} agreed pairs, ms per pair (indicative): stock parser + store {:.2} | vendored parser, whole document, shared context cache, + store {:.2} | skipping parser + pushdown, no context cache {:.2} | skipping parser + pushdown, shared context cache {:.3}",
            agreed.len(), ta * 1000.0 / n, tb * 1000.0 / n, td * 1000.0 / n, tc * 1000.0 / n);
    }
}
