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
pub(crate) enum Slot { Const(Term), Var(usize) }

struct Pat { pred: NamedNode, s: Slot, o: Slot, seen: HashSet<(Term, Term)>, rows: Vec<(Term, Term)> }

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
            pats.push(Pat { pred: p.clone(), s: slot(subject, &mut vars)?, o: slot(object, &mut vars)?, seen: HashSet::new(), rows: Vec::new() });
        }
        let mut project = Vec::new();
        for v in &variables {
            // a projected variable that no pattern binds stays unbound (index usize::MAX)
            project.push(vars.iter().position(|x| x == v.as_str()).unwrap_or(usize::MAX));
        }
        Ok(Compiled { vars, project, pats, by_pred })
    }

    /// Compiled shape for the shared store: variable count, projection, and (predicate, subject slot, object slot) per pattern.
    pub(crate) fn plan(&self) -> (usize, &[usize], Vec<(&NamedNode, &Slot, &Slot)>) {
        (self.vars.len(), &self.project, self.pats.iter().map(|p| (&p.pred, &p.s, &p.o)).collect())
    }

    /// Expanded IRIs of the predicates this query reads (what a skipping parser has to keep).
    pub fn predicates(&self) -> Vec<String> { self.by_pred.keys().map(|p| p.as_str().to_string()).collect() }

    /// True if the quad matches some pattern (predicate and constants), without storing anything.
    pub fn matches(&self, q: &Quad) -> bool {
        if q.graph_name != GraphName::DefaultGraph { return false; }
        let Some(ids) = self.by_pred.get(&q.predicate) else { return false };
        let subj: Term = q.subject.clone().into();
        ids.iter().any(|&i| {
            let p = &self.pats[i];
            !(matches!(&p.s, Slot::Const(c) if *c != subj) || matches!(&p.o, Slot::Const(c) if *c != q.object)
              || matches!((&p.s, &p.o), (Slot::Var(a), Slot::Var(b)) if a == b && subj != q.object))
        })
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

#[cfg(test)]
mod tests {
    use super::*;
    use oxrdf::{Literal, NamedOrBlankNode};

    fn nn(s: &str) -> NamedNode { NamedNode::new(format!("http://e/{s}")).unwrap() }
    fn q(s: &str, p: &str, o: Term) -> Quad { Quad::new(NamedOrBlankNode::from(nn(s)), nn(p), o, GraphName::DefaultGraph) }
    fn iri(s: &str) -> Term { nn(s).into() }
    fn run(query: &str, quads: &[Quad]) -> Vec<String> {
        let mut c = Compiled::compile(query).expect("compile");
        for x in quads { c.push(x); }
        let mut out: Vec<String> = c.finish().iter().map(|r| r.iter().map(|t| t.as_ref().map_or("-".into(), |t| t.to_string())).collect::<Vec<_>>().join(" ")).collect();
        out.sort(); out
    }

    #[test]
    fn refuses_everything_but_one_plain_bgp_select() {
        for bad in [
            "ASK { ?s <http://e/p> ?o }",
            "SELECT * WHERE { ?s <http://e/p> ?o } LIMIT 1",
            "SELECT DISTINCT ?s WHERE { ?s <http://e/p> ?o }",
            "SELECT ?s WHERE { ?s <http://e/p> ?o FILTER(?o > 1) }",
            "SELECT ?s WHERE { ?s <http://e/p> ?o OPTIONAL { ?s <http://e/q> ?x } }",
            "SELECT ?s WHERE { { ?s <http://e/p> ?o } UNION { ?s <http://e/q> ?o } }",
            "SELECT ?s WHERE { ?s ?p ?o }",
            "SELECT ?s WHERE { ?s <http://e/p>+ ?o }",
            "SELECT ?s FROM <http://e/g> WHERE { ?s <http://e/p> ?o }",
            "CONSTRUCT { ?s <http://e/p> ?o } WHERE { ?s <http://e/p> ?o }",
        ] { assert!(Compiled::compile(bad).is_err(), "should refuse: {bad}"); }
    }

    #[test]
    fn constants_in_subject_and_object() {
        let quads = [q("a", "p", iri("x")), q("b", "p", iri("y")), q("a", "p", iri("y"))];
        assert_eq!(run("SELECT ?o WHERE { <http://e/a> <http://e/p> ?o }", &quads), ["<http://e/x>", "<http://e/y>"]);
        assert_eq!(run("SELECT ?s WHERE { ?s <http://e/p> <http://e/y> }", &quads), ["<http://e/a>", "<http://e/b>"]);
        assert_eq!(run("SELECT * WHERE { <http://e/b> <http://e/p> <http://e/x> }", &quads), Vec::<String>::new());
    }

    #[test]
    fn literal_constants_compare_by_value_and_datatype() {
        let one = Literal::new_typed_literal("1", oxrdf::vocab::xsd::INTEGER);
        let quads = [q("a", "n", one.clone().into()), q("b", "n", Literal::new_simple_literal("1").into())];
        assert_eq!(run("SELECT ?s WHERE { ?s <http://e/n> 1 }", &quads), ["<http://e/a>"]);
    }

    #[test]
    fn repeated_variable_in_one_pattern() {
        let quads = [q("a", "p", iri("a")), q("a", "p", iri("b"))];
        assert_eq!(run("SELECT ?x WHERE { ?x <http://e/p> ?x }", &quads), ["<http://e/a>"]);
    }

    #[test]
    fn duplicate_triples_count_once_but_solutions_are_a_bag() {
        let quads = [q("a", "p", iri("x")), q("a", "p", iri("x")), q("a", "p", iri("y"))];
        assert_eq!(run("SELECT ?o WHERE { <http://e/a> <http://e/p> ?o }", &quads), ["<http://e/x>", "<http://e/y>"]);
        // projecting only the subject keeps one row per solution (bag), as SPARQL SELECT without DISTINCT does
        assert_eq!(run("SELECT ?s WHERE { ?s <http://e/p> ?o }", &quads), ["<http://e/a>", "<http://e/a>"]);
    }

    #[test]
    fn star_and_chain_joins_and_empty_join() {
        let quads = [q("a", "p", iri("b")), q("b", "q", iri("c")), q("a", "r", iri("z")), q("d", "p", iri("e"))];
        assert_eq!(run("SELECT ?x ?z WHERE { ?x <http://e/p> ?y . ?y <http://e/q> ?z }", &quads), ["<http://e/a> <http://e/c>"]);
        assert_eq!(run("SELECT ?x WHERE { ?x <http://e/p> ?y . ?x <http://e/r> ?w }", &quads), ["<http://e/a>"]);
        assert!(run("SELECT ?x WHERE { ?x <http://e/p> ?y . ?y <http://e/nothing> ?z }", &quads).is_empty());
        // a pattern that matched nothing makes the whole join empty
        assert!(run("SELECT ?x WHERE { ?x <http://e/p> ?y . ?x <http://e/absent> ?w }", &quads).is_empty());
    }

    #[test]
    fn disconnected_patterns_give_the_cross_product_and_unbound_projection_is_none() {
        let quads = [q("a", "p", iri("1")), q("b", "p", iri("2")), q("c", "q", iri("3"))];
        assert_eq!(run("SELECT ?x ?z WHERE { ?x <http://e/p> ?y . ?w <http://e/q> ?z }", &quads).len(), 2);
        assert_eq!(run("SELECT ?x ?nope WHERE { ?x <http://e/q> ?y }", &quads), ["<http://e/c> -"]);
    }

    #[test]
    fn named_graph_quads_are_ignored() {
        let mut g = q("a", "p", iri("x"));
        g.graph_name = GraphName::NamedNode(nn("g"));
        assert!(run("SELECT ?o WHERE { <http://e/a> <http://e/p> ?o }", &[g]).is_empty());
    }

    #[test]
    fn query_blank_nodes_are_non_projected_variables() {
        let quads = [q("a", "p", iri("x")), q("b", "p", iri("x"))];
        assert_eq!(run("SELECT ?o WHERE { _:b <http://e/p> ?o }", &quads), ["<http://e/x>", "<http://e/x>"]);
    }
}
