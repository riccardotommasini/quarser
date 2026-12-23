//! Step 2.1: answer a single-BGP SELECT directly from a stream of quads, with no store.
//!
//! Semantics (decided here, written down in PROGRESS.md):
//! * the graph is a set: per pattern, matching (subject, object) pairs are deduplicated, as a store would;
//! * solutions are a bag, as SPARQL SELECT without DISTINCT (same as Oxigraph);
//! * only the default graph is matched (quads in a named graph are ignored);
//! * blank nodes inside the query act as non-projected variables;
//! * refused: anything but `SELECT ... WHERE { BGP }` (no FILTER, OPTIONAL, UNION, DISTINCT, ORDER, LIMIT, ASK, paths,
//!   variable predicates, quoted triples).
use oxrdf::{NamedNode, Quad, Term, GraphName};
use spargebra::algebra::GraphPattern;
use spargebra::term::{NamedNodePattern, TermPattern, TriplePattern};
use spargebra::Query;
use std::collections::{HashMap, HashSet};

#[derive(Clone)]
enum Slot { Const(Term), Var(usize) }

struct Pat { s: Slot, o: Slot, seen: HashSet<(Term, Term)>, rows: Vec<(Term, Term)> }

pub struct Compiled {
    vars: Vec<String>,
    project: Vec<usize>,
    pats: Vec<Pat>,
    by_pred: HashMap<NamedNode, Vec<usize>>,
}

fn slot(t: &TermPattern, vars: &mut Vec<String>) -> Result<Slot, String> {
    let mut var = |n: String| match vars.iter().position(|v| *v == n) {
        Some(i) => i,
        None => { vars.push(n); vars.len() - 1 }
    };
    match t {
        TermPattern::NamedNode(n) => Ok(Slot::Const(n.clone().into())),
        TermPattern::Literal(l) => Ok(Slot::Const(l.clone().into())),
        TermPattern::Variable(v) => Ok(Slot::Var(var(v.as_str().to_string()))),
        TermPattern::BlankNode(b) => Ok(Slot::Var(var(format!("_:{}", b.as_str())))),
        #[allow(unreachable_patterns)]
        _ => Err("quoted triples are not supported".into()),
    }
}

impl Compiled {
    pub fn compile(text: &str) -> Result<Compiled, String> {
        let q = Query::parse(text, None).map_err(|e| e.to_string())?;
        let Query::Select { pattern, dataset, .. } = q else { return Err("refused: not a SELECT".into()) };
        if dataset.is_some() { return Err("refused: FROM / FROM NAMED".into()); }
        let GraphPattern::Project { inner, variables } = pattern else { return Err("refused: modifiers (DISTINCT, LIMIT, ORDER, ...)".into()) };
        let GraphPattern::Bgp { patterns } = *inner else { return Err("refused: not a single basic graph pattern".into()) };
        let mut vars = Vec::new();
        let mut pats = Vec::new();
        let mut by_pred: HashMap<NamedNode, Vec<usize>> = HashMap::new();
        for TriplePattern { subject, predicate, object } in &patterns {
            let NamedNodePattern::NamedNode(p) = predicate else { return Err("refused: variable predicate".into()) };
            by_pred.entry(p.clone()).or_default().push(pats.len());
            pats.push(Pat { s: slot(subject, &mut vars)?, o: slot(object, &mut vars)?, seen: HashSet::new(), rows: Vec::new() });
        }
        let mut project = Vec::new();
        for v in &variables {
            // a projected variable that no pattern binds stays unbound (index usize::MAX)
            project.push(vars.iter().position(|x| x == v.as_str()).unwrap_or(usize::MAX));
        }
        Ok(Compiled { vars, project, pats, by_pred })
    }

    /// Feed one quad. Returns true if it matched some pattern.
    pub fn push(&mut self, q: &Quad) -> bool {
        if q.graph_name != GraphName::DefaultGraph { return false; }
        let Some(ids) = self.by_pred.get(&q.predicate) else { return false };
        let mut any = false;
        let subj: Term = q.subject.clone().into();
        for &i in ids {
            let p = &mut self.pats[i];
            if let Slot::Const(c) = &p.s { if *c != subj { continue; } }
            if let Slot::Const(c) = &p.o { if *c != q.object { continue; } }
            if let (Slot::Var(a), Slot::Var(b)) = (&p.s, &p.o) { if a == b && subj != q.object { continue; } }
            let pair = (subj.clone(), q.object.clone());
            if p.seen.insert(pair.clone()) { p.rows.push(pair); }
            any = true;
        }
        any
    }

    /// Hash join of the collected pattern rows; returns the projected rows (None = unbound).
    pub fn finish(self) -> Vec<Vec<Option<Term>>> {
        let n = self.vars.len();
        let mut todo: Vec<usize> = (0..self.pats.len()).collect();
        let mut bound = vec![false; n];
        let mut sols: Vec<Vec<Option<Term>>> = vec![vec![None; n]];
        while !todo.is_empty() && !sols.is_empty() {
            // next: the pattern sharing most bound variables, then the smallest
            let (k, _) = todo.iter().enumerate().min_by_key(|(_, &i)| {
                let p = &self.pats[i];
                let shared = [&p.s, &p.o].iter().filter(|s| matches!(s, Slot::Var(v) if bound[*v])).count();
                (std::cmp::Reverse(shared), p.rows.len())
            }).unwrap();
            let p = &self.pats[todo.swap_remove(k)];
            let (sv, ov) = (if let Slot::Var(v) = p.s { Some(v) } else { None }, if let Slot::Var(v) = p.o { Some(v) } else { None });
            let mut next = Vec::new();
            let s_bound = sv.is_some_and(|v| bound[v]);
            let o_bound = ov.is_some_and(|v| bound[v]);
            // index the pattern rows by the bound side(s)
            let mut idx: HashMap<(Option<&Term>, Option<&Term>), Vec<&(Term, Term)>> = HashMap::new();
            for r in &p.rows {
                idx.entry((s_bound.then_some(&r.0), o_bound.then_some(&r.1))).or_default().push(r);
            }
            for sol in &sols {
                let key = (if s_bound { sol[sv.unwrap()].as_ref() } else { None }, if o_bound { sol[ov.unwrap()].as_ref() } else { None });
                if let Some(rs) = idx.get(&key) {
                    for r in rs {
                        let mut ns = sol.clone();
                        if let Some(v) = sv { ns[v] = Some(r.0.clone()); }
                        if let Some(v) = ov { ns[v] = Some(r.1.clone()); }
                        next.push(ns);
                    }
                }
            }
            if let Some(v) = sv { bound[v] = true; }
            if let Some(v) = ov { bound[v] = true; }
            sols = next;
        }
        if !todo.is_empty() { return Vec::new(); } // a join came out empty
        sols.into_iter().map(|s| self.project.iter().map(|&v| if v == usize::MAX { None } else { s[v].clone() }).collect()).collect()
    }
}
