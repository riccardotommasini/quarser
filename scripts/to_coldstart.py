#!/usr/bin/env python3
"""Convert a coldrun.py CSV into the column layout of Quarser's coldstart CSVs (bench-results/coldstart-*.csv):
contender,document,bytes,workload,rep,wall_ms,jvm_ms,rss_mb,rows,error
contender = variant; document = data file name; wall_ms = driver clock; jvm_ms = in-process ms (there is no JVM; kept so the columns line up);
rows = sum over the queries of the run. usage: to_coldstart.py IN.csv OUT.csv DATA_ROOT  (DATA_ROOT = the Quarser checkout, read only)"""
import csv, os, sys
src, dst, root = sys.argv[1:4]
rows = [r for r in csv.DictReader(l for l in open(src) if not l.startswith("#"))]
with open(dst, "w", newline="") as fh:
    w = csv.writer(fh); w.writerow(["contender", "document", "bytes", "workload", "rep", "wall_ms", "jvm_ms", "rss_mb", "rows", "error"])
    for r in rows:
        doc = "dataset_docorder.nt" if r["variant"].startswith("baseline-nt") else "dataset_flattened.jsonld"
        ds = r.get("dataset") or "watdiv"
        path = f"{root}/data/lubm/scale_{r['scale']}/inferred/{doc}" if ds == "lubm" else f"{root}/data/watdiv/scale_{r['scale']}/jsonld/{doc}"
        if not os.path.exists(path): path = f"{os.path.dirname(os.path.dirname(os.path.abspath(__file__)))}/data-extra/{ds}/scale_{r['scale']}/jsonld/{doc}"
        size = os.path.getsize(path) if os.path.exists(path) else ""
        n = sum(int(x) for x in r["rows"].split(";") if x.isdigit())
        wall = r.get("wall_pc_s") or r["wall_s"]
        w.writerow([r["variant"], f"{ds}-s{r['scale']}/{doc}", size, r["workload"], r["rep"], f"{float(wall) * 1000:.1f}",
                    r["inproc_ms"], r["max_rss_mb"], n, r["error"]])
