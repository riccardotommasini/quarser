#!/usr/bin/env python3
"""Per-workload median wall (ms) and peak RSS (MB) of chosen variants from coldrun.py CSVs, plus speed-up of each variant over a reference.
usage: compare.py REF VARIANT[,VARIANT...] FILE.csv [FILE.csv ...]   (one table per file)"""
import csv, statistics as st, sys
ref, vs, files = sys.argv[1], sys.argv[2].split(","), sys.argv[3:]
for path in files:
    rows = [r for r in csv.DictReader(l for l in open(path) if not l.startswith("#")) if not r["error"]]
    m, rss, n = {}, {}, {}
    for r in rows:
        k = (r["variant"], r["workload"]); m.setdefault(k, []).append(float(r.get("wall_pc_s") or r["wall_s"]) * 1000); rss.setdefault(k, []).append(float(r["max_rss_mb"]))
    ds, sc = rows[0].get("dataset", "watdiv"), rows[0]["scale"]
    print(f"\n{ds} scale {sc}  ({path.split('/')[-1]}; reps {max(len(x) for x in m.values())}; median ms, x = speed-up over {ref})")
    wls = sorted({w for _, w in m if w != "none"}, key=lambda w: (w == "ALL", len(w), w))
    print(f"{'wl':5}" + "".join(f"{v.replace('baseline-','b-').replace('quarser-','q-')[:22]:>24}" for v in [ref] + vs))
    for w in wls:
        if (ref, w) not in m: continue
        b = st.median(m[(ref, w)])
        cells = [f"{b:10.0f} ({st.median(rss[(ref, w)]):5.0f}MB)"]
        for v in vs:
            if (v, w) in m: x = st.median(m[(v, w)]); cells.append(f"{x:8.0f} {b / x:5.1f}x ({st.median(rss[(v, w)]):4.0f}MB)")
            else: cells.append("-")
        print(f"{w:5}" + "".join(f"{c:>24}" for c in cells))
    fl = {v: st.median(m[(v, 'none')]) for v in ["baseline-read-only", "baseline-tokenise-only", "baseline-expand-only", "baseline-parse-only"] if (v, "none") in m}
    if fl: print("floors ms:", {k.replace("baseline-", "").replace("-only", ""): round(x) for k, x in fl.items()})
