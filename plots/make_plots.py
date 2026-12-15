#!/usr/bin/env python3
"""
Paper figures in PVLDB / ACM sigconf style, from the benchmark results.

  plots/make_plots.py --jmh bench-results/jmh-*.json --minheap bench-results/minheap-*.csv --out plots/out

Output: one vector PDF (and its standalone .tex, data inline) per figure, in pgfplots with Libertine
fonts, sized for the ACM column (3.33 in) or the page (7 in), colour-blind-safe palette (Okabe-Ito)
plus distinct markers, dashes and hatch patterns so the figures also read in grayscale.
Python standard library and pdflatex only. --selftest renders synthetic numbers, watermarked.
"""
import argparse, csv, glob, json, math, shutil, subprocess, sys, tempfile
from pathlib import Path

CONTENDERS = ["jena", "streamGraph", "pushNone", "pushMatched", "pushAll"]
LABEL = {"jena": "Jena", "streamGraph": "Stream+graph", "pushNone": "Quarser (none)",
         "pushMatched": "Quarser (matched)", "pushAll": "Quarser (all)"}
# pgfplots style per contender: Quarser in a heavy solid line, baselines lighter and dashed
STYLE = {"jena": "color=oiVermillion, dashed, mark=square*, mark options={solid}",
         "streamGraph": "color=oiBlue, dash pattern=on 3pt off 1.5pt on 1pt off 1.5pt, mark=triangle*, mark options={solid}",
         "pushNone": "color=black, line width=1.1pt, mark=*, mark size=2pt",
         "pushMatched": "color=oiGreen, densely dotted, mark=diamond*, mark options={solid}",
         "pushAll": "color=oiSky, solid, mark=o, mark options={solid, fill=white}"}
BAR = {"jena": "fill=oiVermillion!70, draw=oiVermillion",
       "streamGraph": "fill=oiBlue!60, draw=oiBlue",
       "pushNone": "fill=black!80, draw=black",
       "pushMatched": "pattern=north east lines, pattern color=oiGreen, draw=oiGreen",
       "pushAll": "pattern=crosshatch dots, pattern color=oiSky, draw=oiSky"}
WORKLOADS = [("Q1", "Q1 (selective)"), ("Q9", "Q9 (3-way join)"), ("Q14", "Q14 (one bulk pattern)"),
             ("ALL14", "Q1--Q14 in one pass")]
WL_STYLE = {"Q1": "color=oiBlue, mark=square*", "Q9": "color=oiOrange, mark=triangle*",
            "Q14": "color=oiGreen, mark=diamond*", "ALL14": "color=black, line width=1.1pt, mark=*"}

PREAMBLE = r"""\documentclass[border=2pt]{standalone}
\usepackage[T1]{fontenc}
\usepackage{libertine}
\usepackage[libertine]{newtxmath}
\usepackage{pgfplots}
\usepgfplotslibrary{groupplots}
\usetikzlibrary{calc,patterns}
\pgfplotsset{compat=1.18}
\definecolor{oiOrange}{HTML}{E69F00}\definecolor{oiSky}{HTML}{56B4E9}\definecolor{oiGreen}{HTML}{009E73}
\definecolor{oiBlue}{HTML}{0072B2}\definecolor{oiVermillion}{HTML}{D55E00}\definecolor{oiPurple}{HTML}{CC79A7}
\pgfplotsset{vldb/.style={
  font=\footnotesize, tick label style={font=\footnotesize}, label style={font=\footnotesize},
  title style={font=\footnotesize, yshift=-3pt},
  legend cell align=left,
  legend style={font=\scriptsize, draw=none, fill=none, inner sep=1pt,
                /tikz/every even column/.append style={column sep=5pt}, /tikz/every odd column/.append style={column sep=0pt}},
  axis line style={line width=0.4pt}, tick style={line width=0.4pt}, major tick length=2pt, minor tick num=0,
  grid=major, grid style={line width=0.2pt, draw=black!15}, scaled ticks=false,
  every axis plot/.append style={line width=0.7pt, mark size=1.5pt},
  error bars/error bar style={line width=0.4pt}, error bars/error mark options={mark size=1pt, line width=0.4pt}}}
\begin{document}
"""
END = "\\end{document}\n"


def load_jmh(paths):
    """(scale, workload, contender) -> (ms, error in ms); later files override earlier ones."""
    out = {}
    for p in paths:
        for e in json.load(open(p)):
            name = e["benchmark"].rsplit(".", 1)[1]
            if name not in CONTENDERS:
                continue
            m = e["primaryMetric"]
            unit = {"ms/op": 1.0, "s/op": 1000.0, "us/op": 0.001}[m["scoreUnit"]]
            err = m.get("scoreError")
            err = 0.0 if err is None or err != err else err * unit
            out[(int(e["params"]["scale"]), e["params"]["workload"], name)] = (m["score"] * unit, err)
    return out


def load_minheap(paths):
    """(scale, workload) -> {contender: (xmx_mb, ms)}"""
    out = {}
    for p in paths:
        for r in csv.DictReader(open(p)):
            out.setdefault((int(r["scale"]), r["workload"]), {})[r["contender"]] = (int(r["xmx_mb"]), float(r["ms"]))
    return out


def fmt(x):
    return f"{x:.6g}"


def watermark(on):
    return ("\\node[rotate=20, gray!45, font=\\LARGE\\bfseries] at (rel axis cs:0.5,0.5) {SYNTHETIC};\n" if on else "")


# ---------------------------------------------------------------- figures

def fig_latency(data, scales, mark):
    """Time vs scale, one panel per workload, five contenders. Double column."""
    vals = [v[0] for v in data.values()]
    lo, hi = 10 ** math.floor(math.log10(min(vals) * 0.8)), 10 ** math.ceil(math.log10(max(vals) * 1.3))
    ticks = ",".join(str(s) for s in scales)
    body = [PREAMBLE, "\\begin{tikzpicture}\n\\begin{groupplot}[vldb, group style={group size=4 by 1, horizontal sep=0.55cm, "
            "y descriptions at=edge left}, width=1.9in, height=1.55in, xmode=log, ymode=log, "
            f"xtick={{{ticks}}}, xticklabels={{{ticks}}}, ymin={fmt(lo)}, ymax={fmt(hi)}]\n"]
    for i, (wl, title) in enumerate(WORKLOADS):
        extra = "legend to name=latleg, legend columns=5, ylabel={Time (ms)}," if i == 0 else ""
        body.append(f"\\nextgroupplot[{extra} title={{{title}}}]\n")
        for c in CONTENDERS:
            pts = [(s, *data[(s, wl, c)]) for s in scales if (s, wl, c) in data]
            if not pts:
                continue
            coords = " ".join(f"({s},{fmt(t)}) +- (0,{fmt(min(e, 0.9 * t))})" for s, t, e in pts)
            body.append(f"\\addplot[{STYLE[c]}, error bars/.cd, y dir=both, y explicit] coordinates {{{coords}}};\n")
            if i == 0:
                body.append(f"\\addlegendentry{{{LABEL[c]}}}\n")
    body.append("\\end{groupplot}\n\\path (group c1r1.north west) -- (group c4r1.north east) coordinate[midway] (top);\n"
                "\\node[anchor=south] at ($(top)+(0,1.9em)$) {\\ref{latleg}};\n"
                "\\path (group c1r1.south west) -- (group c4r1.south east) coordinate[midway] (bot);\n"
                "\\node[anchor=north, font=\\footnotesize] at ($(bot)+(0,-1.5em)$) {LUBM scale (number of universities)};\n")
    if mark:
        body.append("\\node[rotate=8, gray!45, font=\\LARGE\\bfseries] at (bot |- group c1r1.center) {SYNTHETIC};\n")
    body.append("\\end{tikzpicture}\n" + END)
    return "".join(body)


def fig_speedup(data, scales, mark):
    """Quarser (none) vs stream+graph, per workload, across scales. Single column. >1 means Quarser is faster."""
    ticks = ",".join(str(s) for s in scales)
    body = [PREAMBLE, f"\\begin{{tikzpicture}}\n\\begin{{axis}}[vldb, width=3.25in, height=2.05in, xmode=log, "
            f"xtick={{{ticks}}}, xticklabels={{{ticks}}}, ymin=0, extra y ticks=1, "
            "extra y tick style={grid=major, grid style={black!60, dashed, line width=0.5pt}}, "
            "xlabel={LUBM scale (universities)}, ylabel={Speed-up over stream+graph}, "
            "legend columns=2, legend to name=spdleg]\n"]
    for wl, title in WORKLOADS:
        pts = [(s, data[(s, wl, "streamGraph")][0] / data[(s, wl, "pushNone")][0]) for s in scales
               if (s, wl, "streamGraph") in data and (s, wl, "pushNone") in data]
        if pts:
            coords = " ".join(f"({s},{fmt(v)})" for s, v in pts)
            body.append(f"\\addplot[{WL_STYLE[wl]}, mark options={{solid}}] coordinates {{{coords}}};\n\\addlegendentry{{{title}}}\n")
    body.append(watermark(mark) + "\\end{axis}\n\\node[anchor=south] at (current bounding box.north) {\\ref{spdleg}};\n"
                "\\end{tikzpicture}\n" + END)
    return "".join(body)


def fig_retention(data, scale, mark):
    """Cost of keeping the graph G: Quarser none / matched / all at one scale, per workload. Single column."""
    cs = ["pushNone", "pushMatched", "pushAll"]
    syms = ",".join(w for w, _ in WORKLOADS)
    body = [PREAMBLE, "\\begin{tikzpicture}\n\\begin{axis}[vldb, ybar, bar width=5pt, width=3.25in, height=2.05in, "
            f"symbolic x coords={{{syms}}}, xtick=data, xticklabels={{Q1,Q9,Q14,Q1--Q14}}, enlarge x limits=0.17, "
            "ymin=0, ylabel={Time (s)}, xlabel={Workload}, ymajorgrids=true, xmajorgrids=false, "
            f"legend columns=3, legend to name=retleg, title={{LUBM scale {scale}}}, "
            "legend image code/.code={\\draw[#1] (0cm,-0.1cm) rectangle (0.28cm,0.1cm);}]\n"]
    for c in cs:
        coords = " ".join(f"({w},{fmt(data[(scale, w, c)][0] / 1000)})" for w, _ in WORKLOADS if (scale, w, c) in data)
        body.append(f"\\addplot[{BAR[c]}] coordinates {{{coords}}};\n\\addlegendentry{{{LABEL[c]}}}\n")
    body.append(watermark(mark) + "\\end{axis}\n\\node[anchor=south] at (current bounding box.north) {\\ref{retleg}};\n"
                "\\end{tikzpicture}\n" + END)
    return "".join(body)


def human(mb):
    return f"{mb / 1024:g}\\,GB" if mb >= 1024 else f"{mb:g}\\,MB"


def fig_memory(mh, scale, workload, mark):
    """Smallest heap each contender needs (log scale). Single column. A missing bar means no heap up to the probe's maximum sufficed."""
    row = mh[(scale, workload)]
    cs = [c for c in CONTENDERS if c in row]
    syms = ",".join(cs)
    labels = ",".join("{" + LABEL[c] + "}" for c in cs)
    vals = [row[c][0] for c in cs]
    lo, hi = 2 ** math.floor(math.log2(min(vals) / 1.5)), 2 ** math.ceil(math.log2(max(vals) * 1.8))
    yt = [lo * 4 ** k for k in range(int(math.log(hi / lo, 4)) + 2) if lo * 4 ** k <= hi]
    body = [PREAMBLE, "\\begin{tikzpicture}\n\\begin{axis}[vldb, ybar, bar width=11pt, /pgf/bar shift=0pt, width=3.25in, height=2.15in, ymode=log, "
            f"log origin=infty, symbolic x coords={{{syms}}}, xtick={{{syms}}}, xticklabels={{{labels}}}, "
            "xticklabel style={rotate=25, anchor=east, font=\\scriptsize}, enlarge x limits=0.12, "
            f"ymin={fmt(lo)}, ymax={fmt(hi)}, ytick={{{','.join(fmt(y) for y in yt)}}}, "
            f"yticklabels={{{','.join(human(y) for y in yt)}}}, ylabel={{Smallest heap that works}}, "
            "xmajorgrids=false, nodes near coords, nodes near coords style={font=\\scriptsize, yshift=-1pt}, "
            "point meta=explicit symbolic, every node near coord/.append style={anchor=south}]\n"]
    for c in cs:
        body.append(f"\\addplot[{BAR[c]}] coordinates {{({c},{row[c][0]}) [{human(row[c][0])}]}};\n")
    body.append(watermark(mark) + "\\end{axis}\n\\end{tikzpicture}\n" + END)
    return "".join(body)


# ---------------------------------------------------------------- driver

def render(name, tex, out, tmp):
    (out / "tex").mkdir(parents=True, exist_ok=True)
    src = tmp / f"{name}.tex"
    src.write_text(tex)
    for _ in range(2):          # the second pass resolves the shared legend (\\ref to a "legend to name")
        r = subprocess.run(["pdflatex", "-interaction=nonstopmode", "-halt-on-error", f"{name}.tex"], cwd=tmp,
                           capture_output=True, text=True)
        if r.returncode != 0:
            sys.exit(f"pdflatex failed for {name}:\n" + "\n".join(r.stdout.splitlines()[-25:]))
    shutil.copy(tmp / f"{name}.pdf", out / f"{name}.pdf")
    shutil.copy(src, out / "tex" / f"{name}.tex")
    print(f"  {out / (name + '.pdf')}")


def selftest_data():
    """Smooth fake numbers, only to exercise the layout. Never to be reported."""
    import random
    rnd = random.Random(1)
    base = {"jena": 0.45, "streamGraph": 0.07, "pushNone": 0.025, "pushMatched": 0.03, "pushAll": 0.075}
    wl = {"Q1": 1.0, "Q9": 1.1, "Q14": 1.05, "ALL14": 1.6}
    d = {}
    for s in (1, 10, 25, 50):
        for w, wf in wl.items():
            for c, b in base.items():
                t = b * 1000 * wf * (0.9 + 0.1 * s) * rnd.uniform(0.97, 1.03)
                d[(s, w, c)] = (t, t * 0.02)
    mh = {(25, "ALL14"): {"jena": (16384, 1), "streamGraph": (6144, 1), "pushNone": (512, 1),
                          "pushMatched": (1024, 1), "pushAll": (6144, 1)}}
    return d, mh


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--jmh", nargs="*", default=[], help="JMH JSON result files (globs allowed)")
    ap.add_argument("--minheap", nargs="*", default=[], help="heap-probe CSV files (globs allowed)")
    ap.add_argument("--out", default="plots/out")
    ap.add_argument("--selftest", action="store_true", help="render watermarked synthetic data to test the layout")
    a = ap.parse_args()
    out = Path(a.out)
    if a.selftest:
        data, mh = selftest_data()
    else:
        data = load_jmh([f for g in a.jmh for f in sorted(glob.glob(g))])
        mh = load_minheap([f for g in a.minheap for f in sorted(glob.glob(g))])
    if not data and not mh:
        sys.exit("no results given (use --jmh / --minheap, or --selftest)")
    scales = sorted({k[0] for k in data})
    top = max(scales) if scales else None
    with tempfile.TemporaryDirectory() as t:
        tmp = Path(t)
        print("figures:")
        if data:
            render("latency", fig_latency(data, scales, a.selftest), out, tmp)
            render("speedup", fig_speedup(data, scales, a.selftest), out, tmp)
            render("retention", fig_retention(data, top, a.selftest), out, tmp)
        for (s, w) in sorted(mh):
            render(f"memory-s{s}-{w}", fig_memory(mh, s, w, a.selftest), out, tmp)


if __name__ == "__main__":
    main()
