# Figures for the paper

Vector PDFs in PVLDB / ACM `sigconf` style, generated from the benchmark results. pgfplots with Linux
Libertine (the template's face), 8 pt axis text, 3.33 in single-column and 7 in double-column sizes,
Okabe–Ito colour-blind-safe palette plus distinct markers, dashes and hatch patterns so they also read in
grayscale. Python standard library and `pdflatex` only (TeX Live with `pgfplots`, `libertine`, `newtx`).

```bash
# 1. produce the results (see docs/BENCHMARKS.md)
scripts/bench/run.sh 1,10,25 Q1,Q9,Q14,ALL14
scripts/bench/min-heap.sh 25 ALL14

# 2. render the figures
python3 plots/make_plots.py --jmh 'bench-results/jmh-*.json' --minheap 'bench-results/minheap-*.csv' --out plots/out
```

| figure | file | size | shows |
|---|---|---|---|
| latency | `latency.pdf` | double column | time vs LUBM scale, one panel per workload, five contenders, 99.9% CI error bars |
| speed-up | `speedup.pdf` | single column | Quarser (none) vs stream+graph across scales (the fair comparison; 1 = break-even) |
| retention | `retention.pdf` | single column | cost of keeping the graph: none / matched / all at the largest scale |
| memory | `memory-s<N>-<workload>.pdf` | single column | smallest heap each contender needs (log scale) |

Each PDF has its standalone source in `out/tex/` (data inline) so a figure can be tweaked by hand.

`python3 plots/make_plots.py --selftest --out /tmp/x` renders **watermarked synthetic numbers** to check the
layout. They are not results and the watermark says so.

`preview.tex` compiles the figures inside the real `acmart` `sigconf` template to check they fit:

```bash
cd plots && pdflatex preview.tex
```

Notes for the paper: the memory figure's missing bar, if any, means no heap up to the probe's maximum
sufficed (or the probe's 15-minute limit was hit); say which in the caption. State the data (materialised
LUBM, JSON-LD without a context), the hardware and the JDK in the caption or the setup section.
