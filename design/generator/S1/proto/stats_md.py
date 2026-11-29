#!/usr/bin/env python3
"""usage: python3 -I stats_md.py OUT_DIR > OUT_DIR/STATS.md
Builds the measured-stats table. Pass rates for the first wheel and within 6
wheels come from bench_*.jsonl (one `generate` call). Everything else comes
from delivered_*.jsonl: the level the device entry point returns, with ms and
checks summed over all fallback steps."""
import json, os, re, sys
from collections import Counter

out = sys.argv[1]
T = ["easy", "medium", "hard", "expert"]
B = {t: [json.loads(l) for l in open(os.path.join(out, f"bench_{t}.jsonl"))] for t in T}
D = {t: [json.loads(l) for l in open(os.path.join(out, f"delivered_{t}.jsonl"))] for t in T}


def pct(xs, q):
    xs = sorted(xs)
    return xs[min(len(xs) - 1, int(q * len(xs)))]


def trio(xs, f="{:.2f}"):
    return " / ".join(f.format(pct(xs, q)) for q in (.1, .5, .9))


def row(name, fn):
    print(f"| {name} | " + " | ".join(fn(t) for t in T) + " |")


fb = {}
for t in T:
    s = open(os.path.join(out, f"fallback_{t}.txt")).read()
    fb[t] = re.search(r"failed (\d+)/(\d+), fixed by fallback (\d+), still failing (\d+), final pass ([\d.]+%), steps used (\{.*\})", s).groups()

print("Delivered = output of `generate_with_fallback` for seeds 1-500. ms are CPython 3.13 on a")
print("shared Ryzen 7 7800X3D with the four tiers running in parallel, so they are noisy.\n")
print("| | " + " | ".join(t.capitalize() for t in T) + " |")
print("|---|" + "---|" * len(T))
row("Wheel sizes", lambda t: ", ".join(str(k) for k in sorted({x["wheel_len"] for x in B[t]})))
row("Pass on first wheel / within 6 wheels / delivered", lambda t:
    f"{sum(x['ok'] and x['attempts'] == 1 for x in B[t])/500:.1%} / {sum(x['ok'] for x in B[t])/500:.1%} / "
    f"{sum(x['ok'] for x in D[t])/500:.1%}")
row("Seeds delivered ungated", lambda t: str(sum(1 for x in D[t] if not x["ok"])))
row("Fallback steps used (step: seeds)", lambda t: fb[t][5])
row("Validator errors, delivered", lambda t: str(sum(1 for x in D[t] if x["errors"])))


def bywheel(t):
    c = {}
    for x in B[t]:
        c.setdefault(x["wheel_len"], [0, 0])
        c[x["wheel_len"]][0] += 1
        c[x["wheel_len"]][1] += x["ok"]
    return ", ".join(f"{k}: {v[1]}/{v[0]}" for k, v in sorted(c.items()))


row("Pass within 6 wheels, by wheel size", bywheel)
row("ms p50 / p95 / max, delivered", lambda t: " / ".join(f"{pct([x['ms'] for x in D[t]], q):.0f}" for q in (.5, .95)) + f" / {max(x['ms'] for x in D[t]):.0f}")
row("Placement checks p50 / p95 / max, delivered", lambda t: " / ".join(f"{pct([x['checks'] for x in D[t]], q)/1000:.0f}k" for q in (.5, .95)) + f" / {max(x['checks'] for x in D[t])/1000:.0f}k")
row("Seeds using all 6 wheels in step 0", lambda t: str(sum(1 for x in B[t] if x["attempts"] == 6)))
for k, f in [("n", "{:.0f}"), ("X", "{:.2f}"), ("X2", "{:.2f}"), ("cyc", "{:.0f}"), ("F", "{:.2f}"),
             ("s3", "{:.2f}"), ("Lbar", "{:.2f}")]:
    row(f"{k} p10 / p50 / p90", lambda t, k=k, f=f: trio([x["metrics"][k] for x in D[t]], f))
for k in ("hang", "leaves4", "tail"):
    row(f"{k} mean", lambda t, k=k: f"{sum(x['metrics'][k] for x in D[t])/500:.2f}")
for k in ("ndup", "plural", "infl", "div"):
    row(f"{k} mean", lambda t, k=k: f"{sum(x['lex'][k] for x in D[t])/500:.2f}")
row("Bonus words p10 / p50 / p90", lambda t: trio([len(x["bonus"]) for x in D[t]], "{:.0f}"))
row("Difficulty D p10 / p50 / p90", lambda t: trio([x["difficulty"] for x in D[t]]))
row("Grids 8-9 rows tall (after transpose)", lambda t: f"{sum(1 for x in D[t] if len(x['grid']) >= 8)/500:.0%}")


def distinct(t):
    c = {}
    for x in D[t]:
        c.setdefault(x["wheel_len"], Counter())["".join(sorted(x["root"]))] += 1
    return ", ".join(f"{k}: {len(v)} of {sum(v.values())}" for k, v in sorted(c.items()))


row("Distinct wheels, by wheel size", distinct)

print("""
## Earlier experiments (configs before the final one)

- Box size, Expert, 40 seeds, before the seed-hash fix and the infl/sameness
  caps: 7-letter wheels passed 2/19 at box 8 and 30/40 at box 9.
- Beam x moves, Expert, 40 seeds, same early config: 6x8 passed 33 (8 on the
  first wheel), 10x6 passed 34 (18 first), 4x12 passed 26 (14 first). 10x6 kept.
- Easy with wheels 4-5 mixed (`bench_easy_mixed45.*`): wheel 4 passed 226/236
  within 6 wheels, but only 8 of 818 four-letter roots survive the root table,
  so those levels used 8 distinct wheels.
- Wheel picking re-measured with the fixed seeding: see `extra.txt`.
""")
