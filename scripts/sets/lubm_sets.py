#!/usr/bin/env python3 -I
"""Derive benchmark document sets from a flattened LUBM JSON-LD file (stdlib only).

  lubm_sets.py <scale> [outdir]

Reads data/lubm/scale_NNN/inferred/dataset_flattened.jsonld and writes, under outdir
(default data/sets/lubm-sNNN):
  dept/        one document per department (nodes grouped by the host of their @id), minified
  slice-10/    documents of 10 consecutive nodes (sorted by @id) -- synthetic, agent-sized
  slice-100/   documents of 100 consecutive nodes
  compact/     the whole graph in compacted form: lubm.context.json, lubm-compact.jsonld (context first),
               lubm-compact-nocontext.jsonld (context supplied separately)
  manifest.json  per file: bytes, nodes, sha256

Documents keep references to nodes in other documents as bare {"@id": ...}, as real documents do.
Slices cut at arbitrary node boundaries, so a join partner is often in another document: label them synthetic.
"""
import hashlib, json, os, re, sys
from collections import defaultdict

NS = "http://swat.cse.lehigh.edu/onto/univ-bench.owl#"
RDF_TYPE = "http://www.w3.org/1999/02/22-rdf-syntax-ns#type"

def sha(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""): h.update(b)
    return h.hexdigest()

def write(path, obj):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w") as f: json.dump(obj, f, separators=(",", ":"))

def host(n):
    m = re.match(r"http://([^/]+)/", n.get("@id", ""))
    return m.group(1) if m else "other"

def compact_term(iri):
    assert iri.startswith(NS), iri
    return iri[len(NS):]

def build_context(nodes):
    kind = {}
    for n in nodes:
        for k, v in n.items():
            if k.startswith("@"): continue
            for x in (v if isinstance(v, list) else [v]):
                t = ("ref" if isinstance(x, dict) and set(x) == {"@id"}
                     else "lit" if isinstance(x, str) or (isinstance(x, dict) and set(x) == {"@value"} and isinstance(x["@value"], str))
                     else "other")
                if kind.setdefault(k, t) != t: raise SystemExit(f"mixed value kinds for {k}")
    ctx = {"@vocab": NS}
    for k, t in sorted(kind.items()):
        if t == "other": raise SystemExit(f"values of {k} need a literal form this script does not compact")
        if k.startswith(NS):
            if t == "ref": ctx[compact_term(k)] = {"@type": "@id"}
        else:                                   # a property from another namespace (owl:imports): an explicit term
            name = k.rsplit("#", 1)[-1]
            assert name not in ctx, name
            ctx[name] = {"@id": k, **({"@type": "@id"} if t == "ref" else {})}
    return ctx, kind

def compact_node(n, kind):
    out = {"@id": n["@id"]}
    if "@type" in n:
        ts = n["@type"] if isinstance(n["@type"], list) else [n["@type"]]
        ts = [compact_term(t) if t.startswith(NS) else t for t in ts]   # other namespaces (owl:Ontology) stay absolute
        out["@type"] = ts[0] if len(ts) == 1 else ts
    for k, v in n.items():
        if k.startswith("@"): continue
        vs = v if isinstance(v, list) else [v]
        vs = [x["@id"] if isinstance(x, dict) and "@id" in x else x["@value"] if isinstance(x, dict) else x for x in vs]
        out[compact_term(k) if k.startswith(NS) else k.rsplit("#", 1)[-1]] = vs[0] if len(vs) == 1 else vs
    return out

def main():
    scale = int(sys.argv[1])
    src = f"data/lubm/scale_{scale:03d}/inferred/dataset_flattened.jsonld"
    out = sys.argv[2] if len(sys.argv) > 2 else f"data/sets/lubm-s{scale:03d}"
    with open(src) as f: nodes = json.load(f)["@graph"]
    nodes.sort(key=lambda n: n.get("@id", ""))
    manifest = {"source": src, "source_sha256": sha(src), "nodes": len(nodes), "files": []}

    def emit(rel, doc_nodes):
        p = os.path.join(out, rel)
        write(p, {"@graph": doc_nodes})
        manifest["files"].append({"file": rel, "bytes": os.path.getsize(p), "nodes": len(doc_nodes), "sha256": sha(p)})

    by_host = defaultdict(list)
    for n in nodes: by_host[host(n)].append(n)
    for h, ns in sorted(by_host.items()): emit(f"dept/{h}.jsonld", ns)
    for size in (10, 100):
        for i in range(0, len(nodes), size): emit(f"slice-{size}/{i // size:05d}.jsonld", nodes[i:i + size])

    ctx, kind = build_context(nodes)
    cn = [compact_node(n, kind) for n in nodes]
    write(os.path.join(out, "compact/lubm.context.json"), {"@context": ctx})
    write(os.path.join(out, "compact/lubm-compact.jsonld"), {"@context": ctx, "@graph": cn})
    write(os.path.join(out, "compact/lubm-compact-nocontext.jsonld"), {"@graph": cn})
    for rel in ("compact/lubm.context.json", "compact/lubm-compact.jsonld", "compact/lubm-compact-nocontext.jsonld"):
        manifest["files"].append({"file": rel, "bytes": os.path.getsize(os.path.join(out, rel)), "sha256": sha(os.path.join(out, rel))})
    write(os.path.join(out, "manifest.json"), manifest)
    for d in ("dept", "slice-10", "slice-100"):
        fs = [f["bytes"] for f in manifest["files"] if f["file"].startswith(d + "/")]
        print(f"{d:10s} {len(fs):5d} files, bytes min/median/max = {min(fs)}/{sorted(fs)[len(fs)//2]}/{max(fs)}")
    print("compact context terms:", len(ctx) - 1, "| output:", out)

if __name__ == "__main__": main()
