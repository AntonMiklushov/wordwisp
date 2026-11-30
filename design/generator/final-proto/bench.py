#!/usr/bin/env python3
"""500 endless levels per tier in the tier box through the full fallback chain.
usage: python3 -I bench.py N [tier...] [--rev] [--off gate,gate] [--json path]
Prints pass/fallback steps, op counts, metric distributions, oracle errors and
a digest over every delivered level (determinism check)."""
import hashlib, json, os, sys, time
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gen, oracle
from statistics import mean
from multiprocessing import Pool

LEX = None
RL = {}


def init():
    global LEX
    LEX = gen.Lexicon()
    for t in gen.TIERS:
        RL[t] = gen.viable(t)


def one(a):
    tier, i, off = a
    t0 = time.perf_counter()
    try:
        lv = gen.endless(LEX, tier, i, RL[tier], off)
    except RuntimeError:
        lv = None
    ms = (time.perf_counter() - t0) * 1000
    if lv is None:
        return tier, i, None, ms, ["EMPTY"], ""
    t = gen.TIERS[tier]
    errs = oracle.check(lv, LEX, t)
    grid = {w[0] for w in lv["words"]}
    common = {w for w in LEX.spell(lv["wheel"], t["min_len"]) if gen.obvious(LEX, t, w)}
    bonus = set(LEX.spell(lv["wheel"], 3, LEX.bonus_key)) - grid
    if i < 50:   # bonus set by full scan (slow), first 50 levels per tier
        if not oracle.bonus_ok(lv, LEX, bonus):
            errs.append("bonus set")
    if lv["ops"] > 4 * (gen.TIERS[tier]["budget"] + 5000):
        errs.append("op bound")
    rec = dict(i=i, root=lv["root"], wheel=lv["wheel"], grid=lv["grid"], words=lv["words"], reveal=lv["reveal"],
               step=lv["step"], ops=lv["ops"], m=lv["metrics"], D=round(lv["difficulty"], 3),
               coverage=len(common & grid) / len(common) if common else 1.0, bonus=len(bonus),
               missed_long=any(len(w) >= 5 for w in common - grid))
    dig = json.dumps([lv["wheel"], lv["grid"], lv["words"], lv["reveal"]], sort_keys=True)
    return tier, i, rec, ms, errs, dig


def q(a, p):
    a = sorted(a)
    return a[min(len(a) - 1, int(p * len(a)))]


def fmt(v):
    return f"{v:.2f}" if isinstance(v, float) else str(v)


if __name__ == "__main__":
    args = sys.argv[1:]
    off = ()
    if "--off" in args:
        k = args.index("--off")
        off = tuple(args[k + 1].split(","))
        del args[k:k + 2]
    jpath = None
    if "--json" in args:
        k = args.index("--json")
        jpath = args[k + 1]
        del args[k:k + 2]
    rev = "--rev" in args
    args = [a for a in args if a != "--rev"]
    n = int(args[0])
    tiers = args[1:] or list(gen.TIERS)
    jobs = [(t, i, off) for t in tiers for i in range(n)]
    if rev:
        jobs.reverse()
    with Pool(16, init) as p:
        res = p.map(one, jobs, chunksize=1)
    res.sort(key=lambda r: (list(gen.TIERS).index(r[0]), r[1]))
    out = {}
    for tier in tiers:
        rr = [r for r in res if r[0] == tier]
        recs = [r[2] for r in rr if r[2]]
        out[tier] = recs
        steps = [x["step"] for x in recs]
        errs = sum(1 for r in rr if r[4])
        dig = hashlib.sha256("".join(r[5] for r in rr).encode()).hexdigest()[:16]
        ops = [x["ops"] for x in recs]
        ms = [r[3] for r in rr]
        print(f"== {tier} N={len(rr)} delivered={len(recs)} empty={len(rr) - len(recs)} oracle-errors={errs} digest={dig}")
        print(f"  common coverage {mean(x['coverage'] for x in recs):.2%}, "
              f"bonus {mean(x['bonus'] for x in recs):.2f}, "
              f"missed common 5+ {sum(x['missed_long'] for x in recs)}/{len(recs)}")
        print("  fallback step: " + " ".join(f"{s}:{steps.count(s)}" for s in range(gen.RETRY_SEEDS + 2))
              + f"  (0 = first seed, {gen.RETRY_SEEDS + 1} = certified probe seed)")
        print(f"  ops p50/p95/max {q(ops, .5)}/{q(ops, .95)}/{max(ops)}   python ms p50/p95/max {q(ms, .5):.0f}/{q(ms, .95):.0f}/{max(ms):.0f}")
        print(f"  distinct roots {len({x['root'] for x in recs})}  distinct levels {len({json.dumps(x['grid']) for x in recs})}")
        keys = ["n", "neff", "fullx", "cells", "W", "H", "X", "blocks", "loops", "elbow", "hang", "leaves4",
                "s3", "family", "ndup", "mean_len", "lrank", "fill"]
        for k in keys:
            v = [x["m"][k] for x in recs]
            print(f"  {k:9s} p10 {fmt(q(v, .1)):>6} p50 {fmt(q(v, .5)):>6} p90 {fmt(q(v, .9)):>6} max {fmt(max(v)):>6}")
        D = [x["D"] for x in recs]
        print(f"  D         p10 {q(D, .1):6.2f} p50 {q(D, .5):6.2f} p90 {q(D, .9):6.2f}")
        bad = [(r[1], r[4]) for r in rr if r[4]][:5]
        if bad:
            print("  oracle examples:", bad)
    if jpath:
        json.dump(out, open(jpath, "w"))
