#!/usr/bin/env python3
"""usage: python3 -I bench.py DATA_DIR OUT_JSONL N_SEEDS [tier ...]

Generates N seeds per tier, validates each level with the independent
validator, writes one JSON line per level and prints a summary.
"""
import json, os, sys, statistics as stt

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gen
from validate import validate


def pct(xs, q):
    xs = sorted(xs)
    return xs[min(len(xs) - 1, int(q * len(xs)))]


def main():
    data, out, n = sys.argv[1], sys.argv[2], int(sys.argv[3])
    tiers = sys.argv[4:] or list(gen.TIERS)
    lex, roots = gen.load(data)
    with open(out, "w") as f:
        for t in tiers:
            rows = []
            for seed in range(1, n + 1):
                lv = gen.generate(lex, roots, t, seed)
                if "grid" in lv:
                    lv["errors"] = validate(lv, lex.size, lex.bonus, lv["box"], gen.TIERS[t]["min_len"])
                else:
                    lv["errors"] = ["no level"]
                f.write(json.dumps(lv) + "\n")
                rows.append(lv)
            summarize(t, rows)


def summarize(t, rows):
    n = len(rows)
    ok1 = sum(1 for r in rows if r["ok"] and r["attempts"] == 1)
    ok = sum(1 for r in rows if r["ok"])
    inval = sum(1 for r in rows if r["errors"] and "grid" in r)
    nolevel = sum(1 for r in rows if "grid" not in r)
    ms = [r["ms"] for r in rows]
    ch = [r["checks"] for r in rows]
    print(f"== {t}: n={n} pass_1st={ok1/n:.1%} pass_any={ok/n:.1%} invalid={inval} no_level={nolevel} "
          f"ms p50={pct(ms,.5):.0f} p95={pct(ms,.95):.0f} max={max(ms):.0f} "
          f"checks p50={pct(ch,.5)} p95={pct(ch,.95)} max={max(ch)}")
    good = [r for r in rows if "metrics" in r]
    for k in ["n", "X", "X2", "cyc", "F", "leaves4", "hang", "tail", "s3", "Lbar"]:
        v = [r["metrics"][k] for r in good]
        print(f"   {k:8s} p10={pct(v,.1):.2f} p50={pct(v,.5):.2f} p90={pct(v,.9):.2f} mean={stt.mean(v):.2f}")
    for k in ["ndup", "plural", "infl", "anag_max", "div", "rarity"]:
        v = [r["lex"][k] for r in good]
        print(f"   {k:8s} p10={pct(v,.1):.2f} p50={pct(v,.5):.2f} p90={pct(v,.9):.2f} mean={stt.mean(v):.2f}")
    for k in ["score", "difficulty"]:
        v = [r[k] for r in good]
        print(f"   {k:8s} p10={pct(v,.1):.2f} p50={pct(v,.5):.2f} p90={pct(v,.9):.2f}")
    b = [len(r["bonus"]) for r in good]
    print(f"   bonus    p10={pct(b,.1)} p50={pct(b,.5)} p90={pct(b,.9)}")
    fails = {}
    for r in rows:
        for x in r.get("fails", []):
            fails[x] = fails.get(x, 0) + 1
    print("   gate fails of final pick:", dict(sorted(fails.items())))
    wl = {}
    for r in rows:
        wl.setdefault(r["wheel_len"], [0, 0])
        wl[r["wheel_len"]][0] += 1
        wl[r["wheel_len"]][1] += r["ok"]
    print("   pass by wheel:", {k: f"{v[1]}/{v[0]}" for k, v in sorted(wl.items())})
    sys.stdout.flush()


if __name__ == "__main__":
    main()
