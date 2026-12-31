//! Shared per-property store: the cache of the NoDB design, built during one streaming pass.
//!
//! * every distinct term is interned once in a dictionary and referred to by a `u32` id;
//! * each property in the union of the queries' predicates keeps ONE list of (subject id, object id) pairs, sorted and
//!   deduplicated (the graph is a set), shared by all queries;
//! * a query applies its own constants and joins over ids when it runs (`answer`); binary search on the sorted lists gives
//!   subject lookups for free, a second ordering by object is built on demand.
//!
//! Same semantics as `pushdown::Compiled` (default graph only, set graph, bag solutions).
use crate::pushdown::{Compiled, Slot};
use oxrdf::{GraphName, Quad, Term};
use std::borrow::Cow;
use std::collections::HashMap;

const NONE: u32 = u32::MAX;

pub struct Shared {
    preds: HashMap<String, usize>,
    pairs: Vec<Vec<(u32, u32)>>,
    ids: HashMap<Term, u32>,
    terms: Vec<Term>,
}

impl Shared {
    pub fn new(preds: impl IntoIterator<Item = String>) -> Shared {
        let mut m = HashMap::new();
        for p in preds { let n = m.len(); m.entry(p).or_insert(n); }
        let k = m.len();
        Shared { preds: m, pairs: vec![Vec::new(); k], ids: HashMap::new(), terms: Vec::new() }
    }

    fn intern(&mut self, t: Term) -> u32 {
        if let Some(&i) = self.ids.get(&t) { return i; }
        let i = self.terms.len() as u32;
        self.terms.push(t.clone());
        self.ids.insert(t, i);
        i
    }

    pub fn push(&mut self, q: &Quad) {
        if q.graph_name != GraphName::DefaultGraph { return; }
        let Some(&k) = self.preds.get(q.predicate.as_str()) else { return };
        let s = self.intern(q.subject.clone().into());
        let o = self.intern(q.object.clone());
        self.pairs[k].push((s, o));
    }

    /// Sort and deduplicate every property list (the graph is a set). Call once after the pass.
    pub fn seal(&mut self) {
        for v in &mut self.pairs { v.sort_unstable(); v.dedup(); v.shrink_to_fit(); }
    }

    /// Pairs of one pattern after its constants and repeated variable are applied (borrowed when nothing applies).
    fn candidates(&self, k: usize, s: &Slot, o: &Slot) -> Option<Cow<'_, [(u32, u32)]>> {
        let all = &self.pairs[k][..];
        let cid = |t: &Term| self.ids.get(t).copied();
        let mut cur: Cow<[(u32, u32)]> = Cow::Borrowed(all);
        if let Slot::Const(t) = s {
            let id = cid(t)?; // unknown constant: no match at all
            cur = Cow::Borrowed(range_first(all, id));
        }
        if let Slot::Const(t) = o {
            let id = cid(t)?;
            cur = Cow::Owned(cur.iter().copied().filter(|p| p.1 == id).collect());
        }
        if let (Slot::Var(a), Slot::Var(b)) = (s, o) {
            if a == b { cur = Cow::Owned(cur.iter().copied().filter(|p| p.0 == p.1).collect()); }
        }
        Some(cur)
    }

    /// Evaluate one compiled query over the shared lists; rows are projected, None = unbound.
    pub fn answer(&self, c: &Compiled) -> Vec<Vec<Option<Term>>> {
        let (n, project, pats) = c.plan();
        let mut cands: Vec<Cow<[(u32, u32)]>> = Vec::new();
        for (p, s, o) in &pats {
            let Some(&k) = self.preds.get(p.as_str()) else { return Vec::new() };
            match self.candidates(k, s, o) { Some(c) if !c.is_empty() => cands.push(c), _ => return Vec::new() }
        }
        let mut todo: Vec<usize> = (0..pats.len()).collect();
        let mut bound = vec![false; n];
        let mut sols: Vec<u32> = vec![NONE; n]; // flat, stride n; one empty solution
        let mut count = 1usize;
        while !todo.is_empty() && count > 0 {
            let (k, _) = todo.iter().enumerate().min_by_key(|(_, &i)| {
                let (_, s, o) = pats[i];
                let shared = [s, o].iter().filter(|x| matches!(x, Slot::Var(v) if bound[*v])).count();
                (std::cmp::Reverse(shared), cands[i].len())
            }).unwrap();
            let i = todo.swap_remove(k);
            let (_, s, o) = pats[i];
            let (sv, ov) = (if let Slot::Var(v) = s { Some(*v) } else { None }, if let Slot::Var(v) = o { Some(*v) } else { None });
            let (sb, ob) = (sv.is_some_and(|v| bound[v]), ov.is_some_and(|v| bound[v]));
            let cand = &cands[i][..];
            // for "only the object is bound" we need the pairs ordered by object
            let by_o: Vec<(u32, u32)> = if ob && !sb { let mut v: Vec<(u32, u32)> = cand.iter().map(|p| (p.1, p.0)).collect(); v.sort_unstable(); v } else { Vec::new() };
            let mut next: Vec<u32> = Vec::new();
            let mut m = 0usize;
            for r in 0..count {
                let sol = &sols[r * n..(r + 1) * n];
                let mut emit = |a: u32, b: u32| {
                    let at = next.len();
                    next.extend_from_slice(sol);
                    if let Some(v) = sv { next[at + v] = a; }
                    if let Some(v) = ov { next[at + v] = b; }
                    m += 1;
                };
                match (sb, ob) {
                    (true, true) => { let (a, b) = (sol[sv.unwrap()], sol[ov.unwrap()]); if cand.binary_search(&(a, b)).is_ok() { emit(a, b); } }
                    (true, false) => { let a = sol[sv.unwrap()]; for p in range_first(cand, a) { emit(p.0, p.1); } }
                    (false, true) => { let b = sol[ov.unwrap()]; for p in range_first(&by_o, b) { emit(p.1, p.0); } }
                    (false, false) => { for p in cand { emit(p.0, p.1); } }
                }
            }
            if let Some(v) = sv { bound[v] = true; }
            if let Some(v) = ov { bound[v] = true; }
            sols = next;
            count = m;
        }
        if !todo.is_empty() { return Vec::new(); }
        (0..count).map(|r| project.iter().map(|&v| if v == usize::MAX { None } else { Some(self.terms[sols[r * n + v] as usize].clone()) }).collect()).collect()
    }
}

/// The run of pairs whose first component is `key`, in a list sorted by (first, second).
fn range_first(v: &[(u32, u32)], key: u32) -> &[(u32, u32)] {
    let lo = v.partition_point(|p| p.0 < key);
    let hi = lo + v[lo..].partition_point(|p| p.0 == key);
    &v[lo..hi]
}
