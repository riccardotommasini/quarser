//! Positional map for a flattened, context-free JSON-LD file `{"@graph": [ node, node, ... ]}`.
//!
//! One scan over the bytes (no JSON tokenising, no allocation per token) records, for every top-level node, its byte range, and
//! for every property key the list of nodes that contain it. A later query reads only the nodes that hold one of its
//! predicates (byte ranges, positioned reads) and parses just those, with the skipping parser.
//!
//! The scan refuses what it cannot index soundly: another top-level key than `@graph` (e.g. `@context`), keys that look like
//! other JSON-LD keywords at node level, nested node objects (keys other than @id/@value/@type/@language below node level),
//! nesting deeper than node → array → value object, escapes inside property keys.
use std::collections::HashMap;
use std::io::{Read, Write};

pub struct PosMap {
    pub nodes: Vec<(u64, u64)>,           // [start, end) byte range of each node object
    pub keys: Vec<Vec<u8>>,               // distinct node-level keys (property IRIs, "@id", "@type")
    pub by_key: Vec<Vec<u32>>,            // per key: ids of the nodes that contain it, ascending
}

impl PosMap {
    pub fn key_nodes(&self, key: &[u8]) -> Option<&Vec<u32>> {
        self.keys.iter().position(|k| k == key).map(|i| &self.by_key[i])
    }

    /// Scan `r` once. `Err` carries the reason for a refusal.
    pub fn build<R: Read>(mut r: R) -> Result<PosMap, String> {
        let mut buf = vec![0u8; 1 << 20];
        let mut off: u64 = 0;
        let (mut depth, mut in_str, mut esc) = (0usize, false, false);
        let mut cur: Vec<u8> = Vec::new();          // current string content (kept only at depths 1, 3..5)
        let mut keep = false;
        let mut str_depth = 0usize;
        let mut pending: Option<(usize, Vec<u8>, bool)> = None; // a string just closed: (depth, content, had_escape)
        let mut had_esc = false;
        let mut node_start = 0u64;
        let mut node_keys: Vec<usize> = Vec::new();
        let mut key_ix: HashMap<Vec<u8>, usize> = HashMap::new();
        let mut m = PosMap { nodes: Vec::new(), keys: Vec::new(), by_key: Vec::new() };
        let mut seen_graph = false;
        loop {
            let n = r.read(&mut buf).map_err(|e| e.to_string())?;
            if n == 0 { break; }
            for (i, &b) in buf[..n].iter().enumerate() {
                let pos = off + i as u64;
                if in_str {
                    if esc { esc = false; if keep { cur.push(b); } continue; }
                    match b {
                        b'\\' => { esc = true; had_esc = true; if keep { cur.push(b); } }
                        b'"' => {
                            in_str = false;
                            pending = if keep { Some((str_depth, std::mem::take(&mut cur), had_esc)) } else { None };
                        }
                        _ => if keep { cur.push(b); },
                    }
                    continue;
                }
                if b.is_ascii_whitespace() { continue; }
                if let Some((d, s, e)) = pending.take() {
                    if b == b':' {
                        // `s` was a key at depth d
                        match d {
                            1 => { if s != b"@graph" { return Err(format!("refused: top-level key {}", String::from_utf8_lossy(&s))); } seen_graph = true; }
                            3 => {
                                if e { return Err("refused: escape in a property key".into()); }
                                if s.first() == Some(&b'@') && s != b"@id" && s != b"@type" { return Err(format!("refused: node-level keyword {}", String::from_utf8_lossy(&s))); }
                                let k = match key_ix.get(&s) { Some(&k) => k, None => { let k = m.keys.len(); key_ix.insert(s.clone(), k); m.keys.push(s); m.by_key.push(Vec::new()); k } };
                                node_keys.push(k);
                            }
                            _ => { if !matches!(&s[..], b"@id" | b"@value" | b"@type" | b"@language") { return Err(format!("refused: nested key {} (nested node objects)", String::from_utf8_lossy(&s))); } }
                        }
                    }
                }
                match b {
                    b'"' => {
                        in_str = true; had_esc = false; str_depth = depth; cur.clear();
                        keep = matches!(depth, 1 | 3 | 4 | 5);
                    }
                    b'{' | b'[' => {
                        depth += 1;
                        if depth > 5 { return Err("refused: nesting deeper than node / array / value object".into()); }
                        if depth == 3 && b == b'{' { node_start = pos; node_keys.clear(); }
                        if depth == 3 && b == b'[' { return Err("refused: array inside @graph".into()); }
                    }
                    b'}' | b']' => {
                        if depth == 0 { return Err("refused: unbalanced".into()); }
                        if depth == 3 {
                            let id = m.nodes.len() as u32;
                            m.nodes.push((node_start, pos + 1));
                            node_keys.sort_unstable(); node_keys.dedup();
                            for &k in &node_keys { m.by_key[k].push(id); }
                        }
                        depth -= 1;
                    }
                    _ => {}
                }
            }
            off += n as u64;
        }
        if !seen_graph || depth != 0 { return Err("refused: not a {\"@graph\": [...]} document".into()); }
        Ok(m)
    }

    pub fn write<W: Write>(&self, mut w: W) -> std::io::Result<()> {
        w.write_all(b"POSMAP1\n")?;
        w.write_all(&(self.nodes.len() as u64).to_le_bytes())?;
        for &(a, b) in &self.nodes { w.write_all(&a.to_le_bytes())?; w.write_all(&b.to_le_bytes())?; }
        w.write_all(&(self.keys.len() as u64).to_le_bytes())?;
        for (k, v) in self.keys.iter().zip(&self.by_key) {
            w.write_all(&(k.len() as u32).to_le_bytes())?; w.write_all(k)?;
            w.write_all(&(v.len() as u64).to_le_bytes())?;
            for &x in v { w.write_all(&x.to_le_bytes())?; }
        }
        Ok(())
    }

    pub fn read<R: Read>(mut r: R) -> std::io::Result<PosMap> {
        let mut all = Vec::new();
        r.read_to_end(&mut all)?;
        let bad = || std::io::Error::new(std::io::ErrorKind::InvalidData, "bad posmap");
        if all.get(..8) != Some(b"POSMAP1\n") { return Err(bad()); }
        let mut p = 8usize;
        let u64at = |p: &mut usize| -> std::io::Result<u64> { let v = all.get(*p..*p + 8).ok_or_else(bad)?; *p += 8; Ok(u64::from_le_bytes(v.try_into().unwrap())) };
        let n = u64at(&mut p)? as usize;
        let mut nodes = Vec::with_capacity(n);
        for _ in 0..n { let a = u64at(&mut p)?; let b = u64at(&mut p)?; nodes.push((a, b)); }
        let nk = u64at(&mut p)? as usize;
        let (mut keys, mut by_key) = (Vec::with_capacity(nk), Vec::with_capacity(nk));
        for _ in 0..nk {
            let l = u32::from_le_bytes(all.get(p..p + 4).ok_or_else(bad)?.try_into().unwrap()) as usize; p += 4;
            keys.push(all.get(p..p + l).ok_or_else(bad)?.to_vec()); p += l;
            let c = u64at(&mut p)? as usize;
            let raw = all.get(p..p + 4 * c).ok_or_else(bad)?; p += 4 * c;
            by_key.push(raw.chunks_exact(4).map(|x| u32::from_le_bytes(x.try_into().unwrap())).collect());
        }
        Ok(PosMap { nodes, keys, by_key })
    }

    /// Bytes `[ n1 , n2 , ... ]` of the given nodes (ids ascending, deduplicated): a JSON array of node objects.
    /// Nodes that touch are read together in one positioned read.
    pub fn read_nodes(&self, file: &std::fs::File, ids: &[u32]) -> std::io::Result<Vec<u8>> {
        use std::os::unix::fs::FileExt;
        let mut out = Vec::new();
        out.push(b'[');
        let mut i = 0;
        let mut first = true;
        while i < ids.len() {
            let start = self.nodes[ids[i] as usize].0;
            let mut end = self.nodes[ids[i] as usize].1;
            let mut j = i + 1;
            while j < ids.len() && self.nodes[ids[j] as usize].0 - end <= 8 { end = self.nodes[ids[j] as usize].1; j += 1; }
            if !first { out.push(b','); }
            first = false;
            let at = out.len();
            out.resize(at + (end - start) as usize, 0);
            file.read_exact_at(&mut out[at..], start)?;
            i = j;
        }
        out.push(b']');
        Ok(out)
    }
}
