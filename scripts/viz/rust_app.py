"""Viewer for the Rust (qruster) cold-start results, in the look of the Quarser results viewer (same palette idea: Quarser in blues,
baselines in warm greys and one accent each, controls in a light blue-grey). Reads step-*.csv written by scripts/coldrun.py.

    streamlit run scripts/viz/rust_app.py --server.address 127.0.0.1 --server.port 8502
    QRUSTER_RESULTS=/path/to/folder (default: ./bench-results, else ./results/vm377)
"""
import glob, os, statistics as st
from pathlib import Path
import altair as alt
import pandas as pd
import streamlit as st_

ROOT = Path(__file__).resolve().parents[2]
RES = Path(os.environ.get("QRUSTER_RESULTS") or next((p for p in (ROOT / "bench-results", ROOT / "results" / "vm377") if p.exists()), ROOT / "results"))
st_.set_page_config(page_title="Quarser in Rust: results", layout="wide")
st_.markdown("<style>.block-container{max-width:1250px;padding-top:2rem}</style>", unsafe_allow_html=True)

COLOR = {"quarser-multi-skip-stream": "#021f40", "quarser-skip-stream": "#073b73", "quarser-skip": "#0b5cad", "quarser-push-stream": "#3b8bd9", "quarser-push": "#7fb2e8", "control-push-crate": "#9fb3c8",
         "baseline-filter-store-skip-stream": "#a0612a", "baseline-filter-store": "#c68642",
         "baseline-jsonld-store": "#8a8a8a", "baseline-jsonld-bulk": "#b5b5b5", "baseline-nt-store": "#e08a1e", "baseline-nt-bulk": "#f0c27b",
         "baseline-parse-only": "#c0392b", "baseline-expand-only": "#d98880", "baseline-tokenise-only": "#e6b0aa", "baseline-read-only": "#f2d7d5"}
ORDER = list(COLOR)
KIND = lambda v: v.split("-")[0]


def t(ms):
    return f"{ms / 1000:.2f} s" if ms >= 1000 else f"{ms:.0f} ms"


@st_.cache_data
def load(paths):
    frames = []
    for p in paths:
        d = pd.read_csv(p, comment="#")
        d["file"] = Path(p).name
        frames.append(d)
    d = pd.concat(frames, ignore_index=True) if frames else pd.DataFrame()
    if d.empty:
        return d
    d = d[d["error"].isna()].copy()
    if "dataset" not in d: d["dataset"] = "watdiv"
    d["dataset"] = d["dataset"].fillna("watdiv")
    d["scale"] = d["dataset"] + " " + d["scale"].astype(int).astype(str)   # label such as "watdiv 10" or "lubm 50"
    d["ms"] = d.get("wall_pc_s", d["wall_s"]).fillna(d["wall_s"]) * 1000
    d["rows_n"] = d["rows"].fillna("").map(lambda s: sum(int(x) for x in str(s).split(";") if x.isdigit()))
    d["qms"] = d["query_ms"].map(lambda s: sum(float(x) for x in str(s).split(";") if x not in ("", "nan")) if isinstance(s, str) else 0.0)
    return d


def agg(d):
    g = d.groupby(["scale", "variant", "workload"])
    a = g.agg(ms=("ms", "median"), lo=("ms", "min"), hi=("ms", "max"), rss=("max_rss_mb", "median"), n=("ms", "size"),
              qms=("qms", "median"), parse=("parse_ms", "median"), load=("load_ms", "median"), rows=("rows_n", "median")).reset_index()
    a["kind"] = a.variant.map(KIND)
    return a


st_.title("Quarser in Rust: results")
st_.caption("Time to answer a query over a JSON-LD (or N-Triples) file in a fresh process, parse included. Lower is better. Blue is Quarser, "
            "warm greys and oranges are baselines to beat, light blue-grey is the control to match, reds are pipeline floors.")
files = sorted(glob.glob(str(RES / "step-*.csv")) + glob.glob(str(RES / "floors-*.csv")))
with st_.sidebar:
    st_.header("Data")
    sel = st_.multiselect("Result files", files, default=[f for f in files if "step-" in f] or files, format_func=lambda p: Path(p).name)
    st_.caption(f"{RES} · {len(files)} files")
d = load(tuple(sel)) if sel else pd.DataFrame()
if d.empty:
    st_.info(f"No result files in {RES}. Run scripts/coldrun.py (or scripts/vm/run.sh)."); st_.stop()
a = agg(d)
hdr = [l for p in sel[:1] for l in open(p) if l.startswith("# machine")]
if hdr:
    st_.caption(hdr[0][2:].strip())

tab_c, tab_sc, tab_f, tab_m, tab_b, tab_n, tab_r = st_.tabs(["Compare", "Scaling", "Pipeline floors", "Memory", "Break-even", "Numbers", "Running now"])
scales = sorted(a.scale.unique(), key=lambda x: (x.split()[0], int(x.split()[1])))
SEL = {"watdiv": ["S2", "L2", "F3"], "lubm": ["Q1", "Q2", "Q9"]}   # the selective workloads of each dataset
def sel(sc): return SEL[sc.split()[0]]

with tab_c:
    c1, c2, c3 = st_.columns([1, 2, 1])
    sc = c1.selectbox("Dataset and scale", scales, index=len(scales) - 1, key="c_sc")
    wls = sorted([w for w in a[a.scale == sc].workload.unique() if w != "none"], key=lambda w: (w == "ALL", len(w), w))   # Q1, Q2, ..., Q14, ALL
    allc = c2.checkbox("All queries", False, key="c_all")
    wsel = wls if allc else c2.multiselect("Query", wls, default=[w for w in wls if w != "ALL"] or wls)
    logy = c3.checkbox("Log axis", False)
    vs = [v for v in ORDER if v in set(a.variant) and a[(a.scale == sc) & (a.variant == v) & (a.workload != "none")].shape[0]]
    pick = st_.multiselect("Variants", vs, default=vs)
    x = a[(a.scale == sc) & a.workload.isin(wsel) & a.variant.isin(pick)].copy()
    if x.empty:
        st_.info("Nothing to show.")
    else:
        x["label"] = x.ms.map(t)
        base = alt.Chart(x).encode(x=alt.X("variant:N", sort=ORDER, title=None, axis=alt.Axis(labels=False, ticks=False)),
                                   color=alt.Color("variant:N", scale=alt.Scale(domain=ORDER, range=[COLOR[v] for v in ORDER]), legend=alt.Legend(title=None, orient="bottom", columns=4)))
        y = alt.Y("ms:Q", title="median wall time (ms)", scale=alt.Scale(type="log" if logy else "linear"))
        bars = base.mark_bar().encode(y=y, tooltip=["variant", "workload", "label", alt.Tooltip("lo:Q", title="min ms", format=".0f"), alt.Tooltip("hi:Q", title="max ms", format=".0f"), "n"])
        rule = base.mark_rule(color="#333333").encode(y="lo:Q", y2="hi:Q")
        text = base.mark_text(baseline="bottom", dy=-4, fontSize=10, fontWeight="bold").encode(y="ms:Q", text="label:N")
        st_.altair_chart(alt.layer(bars, rule, text).properties(width=300, height=220).facet(facet=alt.Facet("workload:N", title=None, sort=wsel), columns=3), width="content")
        st_.caption("Bar = median of the repetitions, whisker = min to max. Each run is a fresh process (parse or load included).")
        ref = st_.selectbox("Speed-up against", [v for v in pick] or pick, index=pick.index("baseline-jsonld-store") if "baseline-jsonld-store" in pick else 0)
        r = x.pivot_table(index="workload", columns="variant", values="ms", aggfunc="first")
        if ref in r:
            st_.dataframe((r[ref].values[:, None] / r).round(2).rename_axis(None), width="stretch")
            st_.caption(f"How many times faster than {ref} (above 1 = faster). Ratios under about 1.2 are within noise and should not be claimed.")

with tab_sc:
    s1, s2, s3 = st_.columns([1, 2, 1])
    dsets = sorted({x.split()[0] for x in scales})
    ds = s1.selectbox("Dataset", dsets, index=len(dsets) - 1, key="s_ds")
    dscales = [x for x in scales if x.startswith(ds + " ")]
    sel_ds = SEL[ds]
    wl_all = sorted({w for w in a[a.scale.isin(dscales)].workload.unique() if w != "none"}, key=lambda w: (w == "ALL", len(w), w))
    SELM = f"selective: median of {', '.join(sel_ds)}"
    allq = s2.checkbox("All queries", False, key="s_allq")
    choices = [SELM] + wl_all if allq else s2.multiselect("Queries", [SELM] + wl_all, default=[SELM], key="s_q")
    logy_s = s3.checkbox("Log axis", True, key="s_log")
    floors = st_.checkbox("Include the pipeline floors (read, tokenise, expand, parse)", False, key="s_fl")
    z = a[a.scale.isin(dscales)].copy()
    cols = ["scale", "variant", "ms", "lo", "hi", "rss", "n"]
    parts = []
    for choice in choices:
        if choice == SELM:
            part = z[z.workload.isin(sel_ds)].groupby(["scale", "variant"]).agg(ms=("ms", "median"), lo=("lo", "min"), hi=("hi", "max"), rss=("rss", "median"), n=("n", "sum")).reset_index()
        else:
            part = z[z.workload == choice][cols].copy()
        parts.append(part.assign(panel="selective (median)" if choice == SELM else choice))
    q = pd.concat(parts, ignore_index=True) if parts else pd.DataFrame(columns=cols + ["panel"])
    if floors and not q.empty:
        q = pd.concat([q, z[z.workload == "none"][cols].assign(panel="floors (no query)")], ignore_index=True)
    pv = [v for v in ORDER if v in set(q.variant) and (floors or not v.endswith("-only"))]
    pick_s = st_.multiselect("Variants", pv, default=pv, key="s_v")
    q = q[q.variant.isin(pick_s)].copy()
    if q.empty:
        st_.info("Nothing to show.")
    else:
        q["size"] = q.scale.map(lambda x: int(x.split()[1]))
        q["label"] = q.ms.map(t)
        order = [str(x) for x in sorted(q["size"].unique())]
        q["size"] = q["size"].astype(str)
        xt = {"watdiv": "WatDiv scale", "lubm": "LUBM universities"}[ds]
        npan = q.panel.nunique()
        ch = alt.Chart(q).mark_bar().encode(
            x=alt.X("size:O", sort=order, title=xt, axis=alt.Axis(labelAngle=0)),
            xOffset=alt.XOffset("variant:N", sort=ORDER),
            y=alt.Y("ms:Q", title="median wall time (ms)", scale=alt.Scale(type="log" if logy_s else "linear")),
            color=alt.Color("variant:N", scale=alt.Scale(domain=ORDER, range=[COLOR[v] for v in ORDER]), legend=alt.Legend(title=None, orient="bottom", columns=4)),
            tooltip=["variant", "panel", "size", "label", alt.Tooltip("lo:Q", title="min ms", format=".0f"), alt.Tooltip("hi:Q", title="max ms", format=".0f"),
                     alt.Tooltip("rss:Q", title="peak MB", format=".0f"), "n"])
        if npan == 1:
            ch = ch.properties(width=900, height=420)
        else:   # small multiples, three panels per row
            ch = ch.properties(width=300, height=220).facet(facet=alt.Facet("panel:N", title=None, sort=list(q.panel.unique())), columns=3)
        st_.altair_chart(ch, width="content")
        st_.caption("One bar per variant and scale: median wall time of a fresh process (parse or load included). Scales with fewer bars lack a variant "
                    "(the bulk-loader variants were run only at the smaller scales). Repetitions: 30 at the small scales, 3 to 5 at the largest. "
                    "Where several result files cover one scale the runs are pooled. Hover for min, max and peak memory.")
        tb = q.pivot_table(index=["panel", "variant"], columns="size", values="ms", aggfunc="first").reindex(columns=order).round(0)
        st_.dataframe(tb, width="stretch")

with tab_f:
    sc = st_.selectbox("Dataset and scale", scales, index=len(scales) - 1, key="f_sc")
    f = a[(a.scale == sc) & a.variant.isin(["baseline-read-only", "baseline-tokenise-only", "baseline-expand-only", "baseline-parse-only"])]
    if f.empty:
        st_.info("No floor runs in these files.")
    else:
        m = dict(zip(f.variant, f.ms))
        tk = m.get("baseline-tokenise-only", 0); ex = m.get("baseline-expand-only", 0); pa = m.get("baseline-parse-only", 0); rd = m.get("baseline-read-only", 0)
        stages = pd.DataFrame([("read the bytes", rd), ("tokenise (JSON syntax)", max(tk - rd, 0)), ("expand (JSON-LD)", max(ex - tk, 0)), ("build quads", max(pa - ex, 0))], columns=["stage", "ms"])
        sk = a[(a.scale == sc) & (a.variant == "quarser-skip") & a.workload.isin(sel(sc))].ms.median()
        st_.altair_chart(alt.Chart(stages).mark_bar().encode(x=alt.X("ms:Q", title="ms (stacked, cumulative stages of the stock parse)"), y=alt.Y("sum(ms):Q", stack=None, axis=None),
                         color=alt.Color("stage:N", sort=list(stages.stage), scale=alt.Scale(range=["#f2d7d5", "#e6b0aa", "#d98880", "#c0392b"]), legend=alt.Legend(title=None, orient="bottom")),
                         order=alt.Order("stage:N")).properties(height=60, width=900), width="content")
        st_.dataframe(stages.assign(share=(stages.ms / stages.ms.sum() * 100).round(0).astype(int).astype(str) + " %", ms=stages.ms.round(0)), hide_index=True, width="stretch")
        st_.caption(f"Stages are differences of cumulative runs (read, read+tokenise, +expand, full parse). `quarser-skip` answers a selective query in about "
                    f"{t(sk) if sk == sk else 'n/a'}: it cannot go below the tokenise line ({t(tk)}) because JSON syntax is still checked everywhere.")

with tab_m:
    sc = st_.selectbox("Dataset and scale", scales, index=len(scales) - 1, key="m_sc")
    q = a[(a.scale == sc) & a.workload.isin([sel(sc)[0], "none"])].copy()
    q["variant"] = pd.Categorical(q.variant, ORDER, ordered=True)
    st_.altair_chart(alt.Chart(q).mark_bar().encode(x=alt.X("variant:N", sort=ORDER, title=None), y=alt.Y("rss:Q", title="peak memory (MB)"),
                     color=alt.Color("variant:N", scale=alt.Scale(domain=ORDER, range=[COLOR[v] for v in ORDER]), legend=None), tooltip=["variant", "rss"]).properties(width=900, height=300), width="content")
    st_.caption("Peak resident memory of the process (S2 query for the query variants). The default JSON-LD profile buffers the document during expansion; tokenising alone streams.")

with tab_b:
    sc = st_.selectbox("Dataset and scale", scales, index=len(scales) - 1, key="b_sc")
    st_.write("Total time for **k queries over one file**. A store variant pays the load once, then each query costs its query time; "
              "a pushdown variant re-reads the file for every query.")
    ks = list(range(1, 51))
    rows = []
    for v in ["baseline-jsonld-store", "baseline-nt-store", "quarser-push", "quarser-skip", "quarser-skip-stream"]:
        s_ = a[(a.scale == sc) & (a.variant == v) & a.workload.isin(sel(sc))]
        if s_.empty: continue
        wall, qms = s_.ms.median(), s_.qms.median()
        for k in ks:
            rows.append(dict(variant=v, k=k, total=(wall + (k - 1) * qms) if v.startswith("baseline") else k * wall))
    if rows:
        b = pd.DataFrame(rows)
        st_.altair_chart(alt.Chart(b).mark_line().encode(x=alt.X("k:Q", title="queries per file"), y=alt.Y("total:Q", title="total ms"),
                         color=alt.Color("variant:N", scale=alt.Scale(domain=ORDER, range=[COLOR[v] for v in ORDER]), legend=alt.Legend(title=None, orient="bottom"))).properties(width=900, height=300), width="content")
        cross = {}
        for v in ["quarser-push", "quarser-skip", "quarser-skip-stream"]:
            for ref in ["baseline-jsonld-store", "baseline-nt-store"]:
                x_ = b[(b.variant == v)].set_index("k").total; y_ = b[(b.variant == ref)].set_index("k").total
                if len(x_) and len(y_):
                    over = [k for k in ks if x_[k] > y_[k]]
                    cross[f"{v} vs {ref}"] = f"the store wins from {over[0]} queries" if over else "never within 50 queries"
        st_.table(pd.Series(cross, name="break-even"))
        st_.caption("Computed from the medians of S2, L2 and F3 (selective queries): load or one-pass wall time and in-process query time. A model, not a measurement of k-query runs; it ignores caching (the NoDB positional map and cache are meant to change this).")

with tab_n:
    sc = st_.selectbox("Dataset and scale", scales, index=len(scales) - 1, key="n_sc")
    n = a[a.scale == sc].copy()
    n["variant"] = pd.Categorical(n.variant, ORDER, ordered=True)
    tab = n.sort_values(["variant", "workload"]).assign(median=n.ms.round(1), min=n.lo.round(1), max=n.hi.round(1), rss_mb=n.rss.round(0))[["variant", "kind", "workload", "n", "median", "min", "max", "rss_mb", "rows"]]
    st_.dataframe(tab, hide_index=True, width="stretch", height=520)
    st_.download_button("Download as CSV", tab.to_csv(index=False), f"qruster-results-{sc.replace(' ', '-')}.csv")

with tab_r:
    import time
    logs = sorted(glob.glob(str(RES / "log-*.txt")), key=os.path.getmtime, reverse=True)
    out = []
    for p in logs:
        text = open(p, errors="replace").read(); name = Path(p).name[4:-4]; tag, _, stage = name.partition("-")
        reps = [l for l in text.splitlines() if " done" in l and l.startswith("rep ")]
        pct = 100.0 * int(reps[-1].split()[1].split("/")[0]) / int(reps[-1].split()[1].split("/")[1]) if reps else 0.0
        done = (RES / f".done-{stage}-{tag}").exists()
        age = time.time() - os.path.getmtime(p)
        out.append(dict(experiment=name, progress=100.0 if done else pct, state="done" if done else "running" if age < 900 else "stopped?",
                        errors=text.count("DIFFER") + text.count("panicked"), updated=pd.Timestamp(os.path.getmtime(p), unit="s")))
    if out:
        st_.dataframe(pd.DataFrame(out), hide_index=True, width="stretch", column_config={"progress": st_.column_config.ProgressColumn("Completion", min_value=0, max_value=100, format="%.0f%%")})
        p = st_.selectbox("Log", logs, format_func=lambda p: Path(p).name)
        st_.code("".join(open(p, errors="replace").readlines()[-30:]))
    else:
        st_.info("No logs in the results folder.")
    mf = sorted(glob.glob(str(RES / "manifest-*.txt")))
    if mf:
        st_.subheader("Machine"); st_.code(open(mf[-1]).read())
