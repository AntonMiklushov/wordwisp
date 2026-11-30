#!/usr/bin/env python3
"""Build step (stand-in for `:tools certify`): a root is certified for a tier
when generate(root, PROBE_SEED) passes every gate. Writes
data/built/viable_<tier>.txt in probe-effort order for the five ramp phases."""
import os, sys, time
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gen
from multiprocessing import Pool
LEX = None


def init():
    global LEX
    LEX = gen.Lexicon()


def one(a):
    tier, root = a
    lv, ops, _ = gen.generate(LEX, tier, root, gen.PROBE_SEED)
    if lv is None:
        return None, ops
    t = gen.TIERS[tier]
    return (gen.obvious_coverage(LEX, t, lv), lv["difficulty"], root), ops


if __name__ == "__main__":
    lex = gen.Lexicon()
    rep = []
    for tier in sys.argv[1:] or list(gen.TIERS):
        rl = gen.roots(lex, tier)
        t0 = time.time()
        with Pool(16, init) as p:
            res = p.map(one, [(tier, r) for r in rl], chunksize=4)
        ranked = sorted((fit for fit, _ in res if fit), key=lambda fit: (-fit[0], fit[2]))
        count = len(ranked) // 5 * 5
        assert count >= 5, (tier, len(ranked))
        ordered = sorted(ranked[:count], key=lambda fit: (fit[1], fit[2]))
        opening = [w for coverage, _, w in ordered if coverage == 1.0][:10]
        assert len(opening) == 10, (tier, opening)
        ok = opening + [w for _, _, w in ordered if w not in opening]
        with open(os.path.join(gen.HERE, "data", "built", f"viable_{tier}.txt"), "w") as f:
            f.write("".join(r + "\n" for r in ok))
        by = {}
        for r in ok:
            by[len(r)] = by.get(len(r), 0) + 1
        ops = sum(o for _, o in res)
        line = f"{tier}: {len(ok)}/{len(rl)} roots certified {by}; total ops {ops}; {time.time() - t0:.0f} s wall on 16 procs"
        print(line, flush=True)
        rep.append(line)
    open(os.path.join(gen.HERE, "out", "certify.txt"), "a").write("\n".join(rep) + "\n")
