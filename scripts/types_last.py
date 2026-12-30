#!/usr/bin/env python3
"""Move the "@type" entry of every node object of a pretty-printed flattened JSON-LD file (Jena layout: top-level "@graph" array,
nodes at 8 spaces, keys at 12) to the end of the node, which is where the WatDiv and LUBM files of the Quarser tree have it.
The graph is unchanged; only the key order. usage: types_last.py IN OUT"""
import sys
src, dst = sys.argv[1:3]
nodes = 0
with open(src) as fi, open(dst, "w") as fo:
    buf = None
    for line in fi:
        if buf is None:
            fo.write(line)
            if line == "        {\n": buf = []
            continue
        if line in ("        }\n", "        },\n"):
            # buf holds the lines between the braces, grouped into entries that start at 12 spaces
            entries, cur = [], None
            for l in buf:
                if l.startswith("            ") and not l.startswith("             ") and l.lstrip().startswith('"'):
                    cur = [l]; entries.append(cur)
                else:
                    cur.append(l)
            typ = [e for e in entries if e[0].lstrip().startswith('"@type"')]
            rest = [e for e in entries if not e[0].lstrip().startswith('"@type"')]
            ordered = rest + typ
            for i, e in enumerate(ordered):          # commas: all but the last entry end with a comma
                e[-1] = e[-1].rstrip("\n").rstrip(",") + ("," if i < len(ordered) - 1 else "") + "\n"
            for e in ordered: fo.writelines(e)
            fo.write(line); buf = None; nodes += 1
        else:
            buf.append(line)
print(f"{nodes} nodes")
