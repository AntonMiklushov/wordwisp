#!/usr/bin/env python3
"""Build-time root table: keep only roots that can reach the tier gates.

usage: python3 -I root_table.py DATA_DIR TIER WHEEL_LEN OUT_TXT

Runs the layout search on every root signature with two fixed seeds and keeps
roots for which any complete layout passes the gates. On device the generator
then samples only from this list (prototype: done for easy/4 only).
"""
import os, sys, time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gen


def main(data, tier_name, L, out):
    L = int(L)
    lex, roots = gen.load(data)
    tier = gen.TIERS[tier_name]
    if L == 4:
        tier = dict(tier, s3max=0.75)
    lst = roots[(tier["root_cap"], tier["min_len"], L)]
    keep = []
    t0 = time.time()
    for root in lst:
        pool, ncls, R = gen.richness(lex, root, tier)
        ok = False
        for s in (1, 2):
            rng = gen.SplitMix64(s)
            res = gen.layout_search(lex, tier, rng, root, pool, gen.box_for(L), [0])
            if any(tier["n"][0] <= m["n"] <= tier["n"][1] and not gen.gate_fail(m, tier) for _, m, _ in res):
                ok = True
                break
        if ok:
            keep.append(root)
    open(out, "w").write("\n".join(keep) + "\n")
    print(f"{tier_name} wheel {L}: kept {len(keep)}/{len(lst)} roots in {time.time()-t0:.0f}s")


if __name__ == "__main__":
    main(*sys.argv[1:5])
