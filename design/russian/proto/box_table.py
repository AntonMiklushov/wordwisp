#!/usr/bin/env python3
"""Dense box study: per root (certification probe, seed 0), which effective-word
floors are reachable with all other gates on, per box and wheel length.
usage: python3 -I box_table.py TIER NROOTS 'json overrides' BOX [BOX...]"""
import json, os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gen
from multiprocessing import Pool
LEX = None


def init(tier, ov, box):
    global LEX
    LEX = gen.Lexicon()
    gen.TIERS[tier].update(ov)
    gen.TIERS[tier]["box"] = box


def one(a):
    tier, i, floor = a
    rl = gen.roots(LEX, tier)
    root = rl[gen.perm_index(len(rl), i, gen.mix(77, 0))]
    t = gen.TIERS[tier]
    lo = t["n"][0]
    t["n"] = (floor, t["n"][1])
    _, ops, log = gen.generate(LEX, tier, root, 0)
    t["n"] = (lo, t["n"][1])
    best = {}
    mx = 0
    for neff, f in log:
        f = [x for x in f if x != "n"]
        mx = max(mx, neff)
        if not f:
            for fl in range(floor, neff + 1):
                best[fl] = 1
    return len(root), mx, sorted(best), ops


if __name__ == "__main__":
    tier, n = sys.argv[1], int(sys.argv[2])
    ov = json.loads(sys.argv[3])
    floors = ov.pop("floors", [8, 9, 10])
    for b in sys.argv[4:]:
        box = tuple(int(x) for x in b.split("x"))
        with Pool(16, init, (tier, ov, box)) as p:
            res = p.map(one, [(tier, i, floors[0]) for i in range(n)], chunksize=1)
        for L in sorted({r[0] for r in res}):
            rr = [r for r in res if r[0] == L]
            cells = " ".join(f"floor{f}:{sum(f in r[2] for r in rr)}/{len(rr)}" for f in floors)
            mx = sorted(r[1] for r in rr)
            print(f"{tier} box {b} wheel {L}: {cells}  max-neff p50 {mx[len(mx)//2]} p90 {mx[int(.9*len(mx))]}  ops p50 {sorted(r[3] for r in rr)[len(rr)//2]}", flush=True)
