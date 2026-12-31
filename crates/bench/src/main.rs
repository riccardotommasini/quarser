//! Step 1 driver: how long do off-the-shelf libraries take to answer a query over a JSON-LD (or N-Triples) file?
//! One process per run (wall time and peak RSS are measured from outside); phase timers go to stdout as one CSV line.
//!
//! usage: bench VARIANT DATA [--rows] [Q.sparql ...]
//!   VARIANT: baseline-read-only | baseline-tokenise-only | baseline-expand-only (floors; `triples` column then counts bytes / JSON events / expanded events) | baseline-parse-only | baseline-jsonld-store | baseline-nt-store (sequential inserts) | baseline-jsonld-bulk | baseline-nt-bulk (Oxigraph's bulk loader)
//!   --rows : print the sorted, rendered solutions of each query instead of the timing line (the correctness check)

use oxigraph::io::RdfFormat;
use oxigraph::sparql::QueryResults;
use oxigraph::store::Store;
use oxjsonld::JsonLdParser;
mod pushdown;
mod shared;
mod posmap;
mod cc;
use std::fs::File;
use std::io::BufReader;
use std::time::Instant;

fn ms(t: Instant) -> f64 { t.elapsed().as_secs_f64() * 1000.0 }

fn render(v: &Option<oxrdf::Term>) -> String {
    match v {
        None => String::new(),
        Some(oxrdf::Term::BlankNode(_)) => "_:b".to_string(),
        Some(t) => t.to_string(),
    }
}

/// Run a query to the end; returns the number of solutions (ASK: 0 or 1) and, if asked, the sorted rendered rows.
#[allow(deprecated)]
pub(crate) fn run_query(store: &Store, text: &str, rows: bool) -> Result<(usize, Vec<String>), String> {
    match store.query(text).map_err(|e| e.to_string())? {
        QueryResults::Solutions(it) => {
            let (mut n, mut out) = (0usize, Vec::new());
            for s in it {
                let s = s.map_err(|e| e.to_string())?;
                n += 1;
                if rows { out.push(s.values().iter().map(render).collect::<Vec<_>>().join("\t")); }
            }
            out.sort();
            Ok((n, out))
        }
        QueryResults::Boolean(b) => Ok((b as usize, if rows { vec![b.to_string()] } else { vec![] })),
        QueryResults::Graph(_) => Err("CONSTRUCT/DESCRIBE not supported".into()),
    }
}

/// Number of solutions, counting stops at cap+1 (the result is then "too big").
#[allow(deprecated)]
fn count_capped(store: &Store, text: &str, cap: usize) -> Result<usize, String> {
    match store.query(text).map_err(|e| e.to_string())? {
        QueryResults::Solutions(it) => {
            let mut n = 0;
            for s in it { s.map_err(|e| e.to_string())?; n += 1; if n > cap { break; } }
            Ok(n)
        }
        QueryResults::Boolean(b) => Ok(b as usize),
        QueryResults::Graph(_) => Err("graph".into()),
    }
}

/// `bench select DATA.nt CANDIDATES_DIR OUTDIR [MAX_PER_TEMPLATE] [ROW_CAP]`: load the N-Triples file once, run every candidate query
/// (`CANDIDATES_DIR/<template>/<nnn>.sparql`, in name order) and freeze the first MAX (default 3) non-empty ones per
/// template (skipping duplicate query texts and queries with more than ROW_CAP rows, default 100000) into OUTDIR as `<template>-<nnn>.sparql`, with `manifest.tsv` (template, candidate, rows, file).
#[allow(deprecated)]
fn select(data: &str, cands: &str, out: &str, max: usize, row_cap: usize) {
    let s = Store::new().expect("store");
    s.load_from_reader(RdfFormat::NTriples, BufReader::new(File::open(data).expect("open data"))).expect("load");
    std::fs::create_dir_all(out).expect("outdir");
    let mut templates: Vec<_> = std::fs::read_dir(cands).expect("candidates").map(|e| e.unwrap().path()).filter(|p| p.is_dir()).collect();
    templates.sort();
    let mut seen = std::collections::HashSet::new();
    let mut manifest = String::from("template\tcandidate\trows\tfile\n");
    for t in templates {
        let name = t.file_name().unwrap().to_string_lossy().to_string();
        let mut files: Vec<_> = std::fs::read_dir(&t).unwrap().map(|e| e.unwrap().path()).collect();
        files.sort();
        let (mut kept, mut empty, mut failed, mut big, mut dup) = (0, 0, 0, 0, 0);
        for f in files {
            if kept >= max { break; }
            let text = std::fs::read_to_string(&f).unwrap();
            if !seen.insert(text.split_whitespace().collect::<Vec<_>>().join(" ")) { dup += 1; continue; }
            match count_capped(&s, &text, row_cap) {
                Ok(0) => empty += 1,
                Ok(n) if n > row_cap => big += 1,
                Ok(n) => {
                    let cand = f.file_stem().unwrap().to_string_lossy().to_string();
                    let file = format!("{name}-{cand}.sparql");
                    std::fs::write(format!("{out}/{file}"), &text).unwrap();
                    manifest.push_str(&format!("{name}\t{cand}\t{n}\t{file}\n"));
                    kept += 1;
                }
                Err(_) => failed += 1,
            }
        }
        eprintln!("{name}: kept {kept}, empty {empty}, too big {big}, duplicate {dup}, failed {failed}");
    }
    std::fs::write(format!("{out}/manifest.tsv"), manifest).unwrap();
}

fn main() {
    let args: Vec<String> = std::env::args().skip(1).collect();
    if args.first().map(String::as_str) == Some("select") {
        select(&args[1], &args[2], &args[3], args.get(4).map_or(3, |m| m.parse().unwrap()), args.get(5).map_or(100_000, |m| m.parse().unwrap()));
        return;
    }
    if args.len() >= 5 && args[0] == "cc" { cc::run(&args[1], &args[2], &args[3], &args[4], args.get(5).map_or(usize::MAX, |m| m.parse().unwrap())); return; }
    let rows = args.iter().any(|a| a == "--rows");
    let args: Vec<&String> = args.iter().filter(|a| *a != "--rows").collect();
    if args.len() < 2 { eprintln!("usage: bench VARIANT DATA [--rows] [Q.sparql ...]"); std::process::exit(2); }
    let (variant, data, queries) = (args[0].as_str(), args[1].as_str(), &args[2..]);
    let t0 = Instant::now();
    let open = || BufReader::with_capacity(1 << 20, File::open(data).expect("open data"));

    let (mut triples, mut parse_ms, mut load_ms) = (0u64, f64::NAN, f64::NAN);
    let mut store = None;
    match variant {
        "baseline-parse-only" => {
            let t = Instant::now();
            for q in JsonLdParser::new().for_reader(open()) { q.expect("parse"); triples += 1; }
            parse_ms = ms(t);
        }
        "baseline-read-only" | "baseline-tokenise-only" | "baseline-expand-only" => {
            // pipeline floors on the vendored parser: how far does each stage of read -> tokenise -> expand get, and at what cost
            let t = Instant::now();
            triples = match variant {
                "baseline-read-only" => { // read the bytes, nothing else (count them)
                    use std::io::Read;
                    let (mut r, mut buf, mut n) = (open(), vec![0u8; 1 << 20], 0u64);
                    loop { let k = r.read(&mut buf).expect("read"); if k == 0 { break; } n += k as u64; }
                    n
                }
                "baseline-tokenise-only" => oxjsonld_nodb::JsonLdParser::new().count_stage(open(), 1).expect("tokenise"),
                _ => oxjsonld_nodb::JsonLdParser::new().count_stage(open(), 2).expect("expand"),
            };
            parse_ms = ms(t);
        }
        "baseline-jsonld-store" | "baseline-nt-store" | "baseline-jsonld-bulk" | "baseline-nt-bulk" => {
            #[allow(unused_mut)]
            let mut s = Store::new().expect("store");
            let format = if variant.starts_with("baseline-nt") { RdfFormat::NTriples } else { RdfFormat::JsonLd { profile: Default::default() } };
            let t = Instant::now();
            if variant.ends_with("-bulk") {
                // Oxigraph's bulk loader (may use several threads); committed at the end
                let mut l = s.bulk_loader();
                l.load_from_reader(format, open()).expect("load");
                l.commit().expect("commit");
            } else {
                s.load_from_reader(format, open()).expect("load"); // sequential inserts, the documented simple path
            }
            load_ms = ms(t);
            triples = s.len().expect("len") as u64;
            store = Some(s);
        }
        "baseline-filter-store" | "baseline-filter-store-skip-stream" => {
            // step 3: keep only the triples that match some pattern of the query, load those into Oxigraph, let Oxigraph answer.
            // baseline-filter-store: unmodified crate parser (compare with baseline-jsonld-store and control-push-crate);
            // baseline-filter-store-skip-stream: the parser of quarser-skip-stream (compare with it: same parse, other evaluation).
            let (mut qms, mut cnt) = (Vec::new(), Vec::new());
            for q in queries {
                let text = std::fs::read_to_string(q).expect("read query");
                let t = Instant::now();
                let Ok(c) = pushdown::Compiled::compile(&text) else { eprintln!("query error {q}: refused"); cnt.push("error".to_string()); qms.push(format!("{:.2}", ms(t))); continue };
                let s = Store::new().expect("store");
                let mut n = 0u64;
                let mut failed = None;
                if variant == "baseline-filter-store" {
                    for quad in JsonLdParser::new().for_reader(open()) {
                        let quad = quad.expect("parse"); n += 1;
                        if c.matches(&quad) { s.insert(&quad).expect("insert"); }
                    }
                } else {
                    let parser = oxjsonld_nodb::JsonLdParser::new().with_profile(oxjsonld_nodb::JsonLdProfile::Streaming).with_late_type().with_property_filter(c.predicates());
                    for quad in parser.for_reader(open()) {
                        match quad { Ok(quad) => { n += 1; if c.matches(&quad) { s.insert(&quad).expect("insert"); } } Err(e) => { failed = Some(e.to_string()); break; } }
                    }
                }
                if let Some(e) = failed { eprintln!("query error {q}: {e}"); cnt.push("error".to_string()); qms.push(format!("{:.2}", ms(t))); continue; }
                triples = n;
                match run_query(&s, &text, rows) {
                    Ok((k, r)) => {
                        if rows { if qms.is_empty() { println!("# triples {n}"); } println!("# {q} {k}"); for l in r { println!("{l}"); } }
                        cnt.push(k.to_string());
                    }
                    Err(e) => { eprintln!("query error {q}: {e}"); cnt.push("error".to_string()); }
                }
                qms.push(format!("{:.2}", ms(t)));
            }
            if !rows { println!("{variant},{triples},NaN,NaN,{},{},{:.2}", qms.join(";"), cnt.join(";"), ms(t0)); }
            return;
        }
        "quarser-multi-skip-stream" => {
            // all queries in ONE pass: the property filter is the union of the queries' predicates, every parsed quad is routed to the
            // queries that read its predicate. Same parser as quarser-skip-stream; with one query it is the same run.
            let t = Instant::now();
            let mut cs: Vec<Option<pushdown::Compiled>> = Vec::new();
            let mut route: std::collections::HashMap<String, Vec<usize>> = std::collections::HashMap::new();
            let mut union: std::collections::HashSet<String> = std::collections::HashSet::new();
            for (i, q) in queries.iter().enumerate() {
                let text = std::fs::read_to_string(q).expect("read query");
                match pushdown::Compiled::compile(&text) {
                    Ok(c) => { for p in c.predicates() { route.entry(p.clone()).or_default().push(i); union.insert(p); } cs.push(Some(c)); }
                    Err(e) => { eprintln!("query error {q}: {e}"); cs.push(None); }
                }
            }
            let parser = oxjsonld_nodb::JsonLdParser::new().with_profile(oxjsonld_nodb::JsonLdProfile::Streaming).with_late_type().with_property_filter(union);
            let mut failed = None;
            let mut n = 0u64;
            for quad in parser.for_reader(open()) {
                match quad {
                    Ok(quad) => { n += 1; if let Some(ix) = route.get(quad.predicate.as_str()) { for &i in ix { if let Some(c) = cs[i].as_mut() { c.push(&quad); } } } }
                    Err(e) => { failed = Some(e.to_string()); break; }
                }
            }
            let pass_ms = ms(t);
            triples = n;
            let (mut qms, mut cnt) = (Vec::new(), Vec::new());
            for (i, c) in cs.into_iter().enumerate() {
                let tq = Instant::now();
                match (c, &failed) {
                    (Some(_), Some(e)) => { eprintln!("query error {}: {e}", queries[i]); cnt.push("error".to_string()); }
                    (None, _) => cnt.push("error".to_string()),
                    (Some(c), None) => {
                        let mut out: Vec<String> = c.finish().iter().map(|r| r.iter().map(render).collect::<Vec<_>>().join("\t")).collect();
                        out.sort();
                        if rows { if i == 0 { println!("# triples {n}"); } println!("# {} {}", queries[i], out.len()); for l in &out { println!("{l}"); } }
                        cnt.push(out.len().to_string());
                    }
                }
                // the first query carries the shared pass, the others only their own join
                qms.push(format!("{:.2}", ms(tq) + if i == 0 { pass_ms } else { 0.0 }));
            }
            if !rows { println!("{variant},{triples},NaN,NaN,{},{},{:.2}", qms.join(";"), cnt.join(";"), ms(t0)); }
            return;
        }
        "quarser-multi-store-skip-stream" => {
            // all queries in ONE pass into a shared per-property store (interned terms, one sorted deduplicated pair list per
            // property); every query is then answered from the shared lists. Same parser as quarser-multi-skip-stream.
            let t = Instant::now();
            let mut cs: Vec<Option<pushdown::Compiled>> = Vec::new();
            let mut union: std::collections::HashSet<String> = std::collections::HashSet::new();
            for q in queries.iter() {
                let text = std::fs::read_to_string(q).expect("read query");
                match pushdown::Compiled::compile(&text) {
                    Ok(c) => { for p in c.predicates() { union.insert(p); } cs.push(Some(c)); }
                    Err(e) => { eprintln!("query error {q}: {e}"); cs.push(None); }
                }
            }
            let mut store = shared::Shared::new(union.iter().cloned());
            let parser = oxjsonld_nodb::JsonLdParser::new().with_profile(oxjsonld_nodb::JsonLdProfile::Streaming).with_late_type().with_property_filter(union);
            let mut failed = None;
            let mut n = 0u64;
            for quad in parser.for_reader(open()) {
                match quad {
                    Ok(quad) => { n += 1; store.push(&quad); }
                    Err(e) => { failed = Some(e.to_string()); break; }
                }
            }
            store.seal();
            let pass_ms = ms(t);
            triples = n;
            let (mut qms, mut cnt) = (Vec::new(), Vec::new());
            for (i, c) in cs.into_iter().enumerate() {
                let tq = Instant::now();
                match (c, &failed) {
                    (Some(_), Some(e)) => { eprintln!("query error {}: {e}", queries[i]); cnt.push("error".to_string()); }
                    (None, _) => cnt.push("error".to_string()),
                    (Some(c), None) => {
                        let mut out: Vec<String> = store.answer(&c).iter().map(|r| r.iter().map(render).collect::<Vec<_>>().join("\t")).collect();
                        out.sort();
                        if rows { if i == 0 { println!("# triples {n}"); } println!("# {} {}", queries[i], out.len()); for l in &out { println!("{l}"); } }
                        cnt.push(out.len().to_string());
                    }
                }
                qms.push(format!("{:.2}", ms(tq) + if i == 0 { pass_ms } else { 0.0 }));
            }
            if !rows { println!("{variant},{triples},NaN,NaN,{},{},{:.2}", qms.join(";"), cnt.join(";"), ms(t0)); }
            return;
        }
        "quarser-posmap-build" | "quarser-posmap-skip-stream" => {
            // positional map: one byte scan records every node's byte range and, per property key, the nodes containing it (sidecar file).
            // The query variant reads only the nodes that hold one of the queries' predicates, parses just those with the skipping
            // parser into the shared per-property store, and answers every query from it.
            let dir = std::env::var("QRUSTER_POSMAP_DIR").unwrap_or_else(|_| "posmap-cache".to_string());
            std::fs::create_dir_all(&dir).expect("posmap dir");
            let len = std::fs::metadata(data).expect("stat").len();
            let side = format!("{dir}/{}-{len}.pm", data.trim_start_matches('/').replace('/', "_"));
            if variant == "quarser-posmap-build" {
                let m = match posmap::PosMap::build(open()) { Ok(m) => m, Err(e) => { eprintln!("{e}"); println!("{variant},0,NaN,NaN,{},{},{:.2}", vec!["0"; queries.len()].join(";"), vec!["error"; queries.len()].join(";"), ms(t0)); return; } };
                m.write(std::io::BufWriter::new(File::create(&side).expect("write posmap"))).expect("write posmap");
                eprintln!("posmap: {} nodes, {} keys, {} bytes", m.nodes.len(), m.keys.len(), std::fs::metadata(&side).unwrap().len());
                println!("{variant},{},NaN,NaN,{},{},{:.2}", m.nodes.len(), vec!["0"; queries.len()].join(";"), vec!["0"; queries.len()].join(";"), ms(t0));
                return;
            }
            let t = Instant::now();
            let m = posmap::PosMap::read(File::open(&side).expect("posmap sidecar missing: run quarser-posmap-build first")).expect("read posmap");
            let mut cs: Vec<Option<pushdown::Compiled>> = Vec::new();
            let mut union: std::collections::HashSet<String> = std::collections::HashSet::new();
            for q in queries.iter() {
                let text = std::fs::read_to_string(q).expect("read query");
                match pushdown::Compiled::compile(&text) {
                    Ok(c) => { for p in c.predicates() { union.insert(p); } cs.push(Some(c)); }
                    Err(e) => { eprintln!("query error {q}: {e}"); cs.push(None); }
                }
            }
            let mut ids: Vec<u32> = Vec::new();
            for p in &union {
                if let Some(v) = m.key_nodes(p.as_bytes()) { ids.extend_from_slice(v); }
                if p == "http://www.w3.org/1999/02/22-rdf-syntax-ns#type" { if let Some(v) = m.key_nodes(b"@type") { ids.extend_from_slice(v); } }
            }
            ids.sort_unstable(); ids.dedup();
            let bytes = m.read_nodes(&File::open(data).expect("open data"), &ids).expect("read nodes");
            let mut store = shared::Shared::new(union.iter().cloned());
            let parser = oxjsonld_nodb::JsonLdParser::new().with_profile(oxjsonld_nodb::JsonLdProfile::Streaming).with_late_type().with_property_filter(union);
            let mut failed = None;
            let mut n = 0u64;
            for quad in parser.for_reader(&bytes[..]) {
                match quad {
                    Ok(quad) => { n += 1; store.push(&quad); }
                    Err(e) => { failed = Some(e.to_string()); break; }
                }
            }
            store.seal();
            let pass_ms = ms(t);
            triples = n;
            let (mut qms, mut cnt) = (Vec::new(), Vec::new());
            for (i, c) in cs.into_iter().enumerate() {
                let tq = Instant::now();
                match (c, &failed) {
                    (Some(_), Some(e)) => { eprintln!("query error {}: {e}", queries[i]); cnt.push("error".to_string()); }
                    (None, _) => cnt.push("error".to_string()),
                    (Some(c), None) => {
                        let mut out: Vec<String> = store.answer(&c).iter().map(|r| r.iter().map(render).collect::<Vec<_>>().join("\t")).collect();
                        out.sort();
                        if rows { if i == 0 { println!("# triples {n}"); } println!("# {} {}", queries[i], out.len()); for l in &out { println!("{l}"); } }
                        cnt.push(out.len().to_string());
                    }
                }
                qms.push(format!("{:.2}", ms(tq) + if i == 0 { pass_ms } else { 0.0 }));
            }
            if !rows { println!("{variant},{triples},NaN,NaN,{},{},{:.2}", qms.join(";"), cnt.join(";"), ms(t0)); }
            return;
        }
        "quarser-push" | "quarser-skip" | "quarser-push-stream" | "quarser-skip-stream" | "control-push-crate" => {
            // step 2.1: no store; every query makes its own pass over the file, the pass answers it
            let (mut qms, mut cnt) = (Vec::new(), Vec::new());
            for q in queries {
                let text = std::fs::read_to_string(q).expect("read query");
                let t = Instant::now();
                match pushdown::Compiled::compile(&text) {
                    Err(e) => { eprintln!("query error {q}: {e}"); cnt.push("error".to_string()); }
                    Ok(mut c) => {
                        let mut n = 0u64;
                        if variant == "control-push-crate" {
                            for quad in JsonLdParser::new().for_reader(open()) { c.push(&quad.expect("parse")); n += 1; }
                        } else {
                            // quarser variants on the vendored parser: -skip filters properties, -stream uses the streaming profile
                            let mut parser = oxjsonld_nodb::JsonLdParser::new();
                            if variant.ends_with("-stream") { parser = parser.with_profile(oxjsonld_nodb::JsonLdProfile::Streaming).with_late_type(); }
                            if variant.starts_with("quarser-skip") { parser = parser.with_property_filter(c.predicates()); }
                            let mut failed = None;
                            for quad in parser.for_reader(open()) {
                                match quad { Ok(q) => { c.push(&q); n += 1; } Err(e) => { failed = Some(e.to_string()); break; } }
                            }
                            if let Some(e) = failed { eprintln!("query error {q}: {e}"); cnt.push("error".to_string()); qms.push(format!("{:.2}", ms(t))); continue; }
                        }
                        triples = n;
                        let mut out: Vec<String> = c.finish().iter().map(|r| r.iter().map(render).collect::<Vec<_>>().join("\t")).collect();
                        out.sort();
                        if rows { if qms.is_empty() { println!("# triples {n}"); } println!("# {q} {}", out.len()); for l in &out { println!("{l}"); } }
                        cnt.push(out.len().to_string());
                    }
                }
                qms.push(format!("{:.2}", ms(t)));
            }
            if !rows { println!("{variant},{triples},NaN,NaN,{},{},{:.2}", qms.join(";"), cnt.join(";"), ms(t0)); }
            return;
        }
        v => { eprintln!("unknown variant {v}"); std::process::exit(2); }
    }

    if rows { println!("# triples {triples}"); }
    let mut query_ms = Vec::new();
    let mut counts = Vec::new();
    if let Some(s) = &store {
        for q in queries {
            let text = std::fs::read_to_string(q).expect("read query");
            let t = Instant::now();
            match run_query(s, &text, rows) {
                Ok((n, r)) => {
                    if rows { println!("# {q} {n}"); for l in r { println!("{l}"); } }
                    counts.push(n.to_string());
                }
                Err(e) => { eprintln!("query error {q}: {e}"); counts.push("error".into()); }
            }
            query_ms.push(format!("{:.2}", ms(t)));
        }
    }
    if !rows {
        // variant, triples (parsed or stored), parse_ms, load_ms, query_ms per query, rows per query, total in-process ms
        println!("{variant},{triples},{parse_ms:.2},{load_ms:.2},{},{},{:.2}", query_ms.join(";"), counts.join(";"), ms(t0));
    }
}
