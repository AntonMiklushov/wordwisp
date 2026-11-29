#!/usr/bin/env python3
"""Certify roots with a patched generator (stand-in for :tools certify).
usage: python3 -I -B certify2.py OUTDIR TIERS PATCHSPEC [--tier-json JSON] [--box WxH]
Writes OUTDIR/viable_<tier>.txt; prints yield."""
import json, os, sys, time
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import patched
from multiprocessing import Pool
A = sys.argv[1:]
def opt(k, d=None):
    if k in A:
        i = A.index(k); v = A[i + 1]; del A[i:i + 2]; return v
    return d
TJ, BOX = opt("--tier-json"), opt("--box")
OUTD, TIERS, SPEC = A[0], A[1].split(","), A[2]
gen = patched.load(patched.spec(SPEC))
if TJ:
    for t, ov in json.loads(TJ).items():
        gen.TIERS[t].update({k: tuple(v) if isinstance(v, list) else v for k, v in ov.items()})
if BOX:
    gen.BOX_W, gen.BOX_H = map(int, BOX.split("x"))
LEX = None
def init():
    global LEX
    LEX = gen.Lexicon()
def one(a):
    t, r = a
    lv, ops, _ = gen.generate(LEX, t, r, gen.PROBE_SEED)
    return lv is not None
if __name__ == "__main__":
    os.makedirs(OUTD, exist_ok=True)
    lex = gen.Lexicon()
    for t in TIERS:
        rl = gen.roots(lex, t)
        t0 = time.time()
        with Pool(16, init) as p:
            ok = p.map(one, [(t, r) for r in rl], chunksize=2)
        v = [r for r, o in zip(rl, ok) if o]
        open(os.path.join(OUTD, f"viable_{t}.txt"), "w").write("".join(x + "\n" for x in v))
        by = {}
        for r in v:
            by[len(r)] = by.get(len(r), 0) + 1
        print(f"{t} {SPEC} {TJ or ''} box {gen.BOX_W}x{gen.BOX_H}: {len(v)}/{len(rl)} certified {by} ({time.time() - t0:.0f} s)", flush=True)
