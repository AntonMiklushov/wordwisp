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
    common = {w for w in LEX.spell(root, t["min_len"]) if gen.obvious(LEX, t, w)}
    placed = sum(w in common for w, *_ in lv["words"])
    return (placed / len(common) if common else 1.0, lv["difficulty"], root), ops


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
        ok = [w for _, _, w in sorted(ranked[:count], key=lambda fit: (fit[1], fit[2]))]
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
