#!/usr/bin/env python3
"""Cold-start timing, Java-protocol style: repetitions are the OUTER loop, each measurement is a fresh process
(`/usr/bin/time -l`), wall time and peak RSS come from outside, in-process phase times from the bench line.
usage: coldrun.py SCALE(001|010) REPS OUT.csv [VARIANT ...] [--workloads S2,L2,...]
Workloads are single frozen queries (the first of a template), or ALL (every frozen query of the scale).
Header comments record machine, load average and settings. A failed run keeps its row with an error text."""
import csv, os, platform, re, subprocess, sys, time
here = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
Q = os.environ.get("QUARSER", os.path.expanduser("~/_Code/quarser"))
args = sys.argv[1:]
scale, reps, out = args[0], int(args[1]), args[2]
if os.path.exists(out + ".reps"):   # a file OUT.csv.reps with one number overrides the repetition count (used to trim a stage of a run already under way)
    reps = int(open(out + ".reps").read().split()[0]); print(f"repetitions set to {reps} by {out}.reps", flush=True)
rest = args[3:]
workloads = ["S2", "L2", "F3", "C3", "ALL"]
if "--workloads" in rest:
    i = rest.index("--workloads"); workloads = rest[i + 1].split(","); rest = rest[:i] + rest[i + 2:]
NOQ = {"baseline-parse-only", "baseline-read-only", "baseline-tokenise-only", "baseline-expand-only"}   # variants that take no query
variants = rest or ["baseline-parse-only", "baseline-jsonld-store", "baseline-nt-store", "baseline-jsonld-bulk", "baseline-nt-bulk"]
DS = os.environ.get("DATASET", "watdiv")   # watdiv | lubm (materialised "inferred" files; one query set for every scale)
d = f"{Q}/data/lubm/scale_{scale}/inferred" if DS == "lubm" else f"{Q}/data/watdiv/scale_{scale}/jsonld"
if not os.path.isdir(d): d = f"{here}/data-extra/{DS}/scale_{scale}/" + ("inferred" if DS == "lubm" else "jsonld")   # data generated here (not in the Quarser tree), e.g. WatDiv 50
qdir = f"{here}/queries/lubm" if DS == "lubm" else f"{here}/queries/watdiv/s{scale}"
files = sorted(f for f in os.listdir(qdir) if f.endswith(".sparql"))
def first(t): return [f"{qdir}/{f}" for f in files if f.startswith(t + "-")][:1]
wl = {w: (sorted(f"{qdir}/{f}" for f in files) if w == "ALL" else first(w)) for w in workloads}
wl = {w: q for w, q in wl.items() if q}
bench = f"{here}/target/release/bench"
def data(v): return f"{d}/dataset_docorder.nt" if v.startswith("baseline-nt") else f"{d}/dataset_flattened.jsonld"
def load1(): return os.getloadavg()[0]
LINUX = platform.system() == "Linux"   # GNU time (-v) on Linux, BSD time (-l) on macOS
cpu = (next((l.split(":", 1)[1].strip() for l in open("/proc/cpuinfo") if l.startswith("model name")), "") if LINUX else
       subprocess.run(["sysctl", "-n", "machdep.cpu.brand_string"], capture_output=True, text=True).stdout.strip())
with open(out, "w", newline="") as fh:
    fh.write(f"# machine: {platform.node()} {cpu}; {platform.platform()}; reps={reps}; dataset={DS}; scale={scale}; build: release, lto\n")
    fh.write(f"# file cache: warm (the data file is read once before the first repetition); load average at start: {load1():.2f}\n")
    w = csv.writer(fh)
    w.writerow(["dataset", "scale", "rep", "variant", "workload", "queries", "wall_s", "wall_pc_s", "user_s", "sys_s", "max_rss_mb", "triples", "parse_ms", "load_ms", "query_ms", "rows", "inproc_ms", "load1", "error"])
    for v in variants:
        subprocess.run(["cat", data(v)], stdout=subprocess.DEVNULL)   # warm the file cache
    for rep in range(reps):
        for v in variants:
            for name, qs in wl.items():
                if v in NOQ and name != list(wl)[0]: continue   # no queries: one workload is enough
                cmd = ["/usr/bin/time", "-v" if LINUX else "-l", bench, v, data(v)] + ([] if v in NOQ else qs)
                l1 = load1(); t = time.perf_counter()
                p = subprocess.run(cmd, capture_output=True, text=True)
                wall = time.perf_counter() - t
                err = "" if p.returncode == 0 else f"exit {p.returncode}: {p.stderr.strip().splitlines()[-1][:80] if p.stderr.strip() else ''}"
                if LINUX:
                    u = re.search(r"User time \(seconds\): ([\d.]+)", p.stderr); sy = re.search(r"System time \(seconds\): ([\d.]+)", p.stderr)
                    r = re.search(r"Maximum resident set size \(kbytes\): (\d+)", p.stderr)
                    real_s, user_s, sys_s = f"{wall:.3f}", (u.group(1) if u else ""), (sy.group(1) if sy else "")
                    rss_mb = f"{int(r.group(1)) / 1024:.1f}" if r else ""
                else:
                    m = re.search(r"([\d.]+)\s+real\s+([\d.]+)\s+user\s+([\d.]+)\s+sys", p.stderr)
                    r = re.search(r"(\d+)\s+maximum resident set size", p.stderr)
                    real_s, user_s, sys_s = (m.groups() if m else (f"{wall:.3f}", "", ""))
                    rss_mb = f"{int(r.group(1)) / 1048576:.1f}" if r else ""
                line = p.stdout.strip().splitlines()[-1].split(",") if p.stdout.strip() else [""] * 7
                line += [""] * (7 - len(line))
                w.writerow([DS, scale, rep, v, "none" if v in NOQ else name, 0 if v in NOQ else len(qs),
                            real_s, f"{wall:.4f}", user_s, sys_s, rss_mb, *line[1:7], f"{l1:.2f}", err])
                fh.flush()
        print(f"rep {rep + 1}/{reps} done", flush=True)   # the viewer's run-status panel reads this line
