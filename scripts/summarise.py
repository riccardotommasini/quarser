#!/usr/bin/env python3
"""Median and range per (variant, workload) from coldrun.py CSVs. usage: summarise.py results/step1-s001.csv [...]"""
import csv, statistics as st, sys, collections
for path in sys.argv[1:]:
    rows = [r for r in csv.DictReader(l for l in open(path) if not l.startswith("#"))]
    print(f"\n{path}: {len(rows)} runs, errors: {sum(1 for r in rows if r['error'])}, load1 {min(float(r['load1']) for r in rows):.1f}-{max(float(r['load1']) for r in rows):.1f}")
    g = collections.OrderedDict()
    for r in rows:
        if r["error"]: continue
        g.setdefault((r["variant"], r["workload"]), []).append(r)
    def col(rs, k): return [float(r[k]) for r in rs if r[k] not in ("", "NaN")]
    def f(xs, scale=1): return f"{st.median(xs)*scale:8.1f} [{min(xs)*scale:.1f}-{max(xs)*scale:.1f}]" if xs else "       -"
    print(f"{'variant':14}{'workload':9}{'n':>3}  {'wall ms median [min-max]':>28}  {'peak RSS MB':>22}  {'load ms':>12}  {'parse ms':>12}")
    for (v, w), rs in g.items():
        print(f"{v:14}{w:9}{len(rs):3}  {f(col(rs,'wall_pc_s' if 'wall_pc_s' in rs[0] and rs[0]['wall_pc_s'] else 'wall_s'),1000):>28}  {f(col(rs,'max_rss_mb')):>22}  {f(col(rs,'load_ms')):>12}  {f(col(rs,'parse_ms')):>12}")
