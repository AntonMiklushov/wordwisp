#!/usr/bin/env python3
"""S2 v4: do runs enter the closed 6-key swap cluster left by SWAP_MIN 3,
and what precedes the long-run resets? usage: trap_v4.py PROTO"""
import sys
from multiprocessing import Pool
sys.path.insert(0, sys.argv[1])
import gen, bloom
LEX = gen.Lexicon(); G = bloom.grow_keys(LEX)
TRAP = {'cdeffisu', 'ceffissu', 'ddeffisu', 'deffissu', 'deffisux', 'effissux'}
PARENTS = sorted(p for p in G[7] if any(gen.key(p + ch) in TRAP for ch in "abcdefghijklmnopqrstuvwxyz"))
def f(a):
    s, n = a
    log = bloom.run(LEX, G, s, n)
    return s, [e["stage"] for e in log if e["wheel"] in TRAP], [(e["stage"], log[e["stage"] - 2]["wheel"], e["wheel"]) for e in log if e["kind"] == "reset"]
if __name__ == "__main__":
    print("7-key parents of the cluster:", PARENTS)
    with Pool(16) as p:
        for label, jobs in (("1000x12", [(s, 12) for s in range(1000)]), ("64x600", [(s, 600) for s in range(64)])):
            res = p.map(f, jobs, chunksize=1)
            print(label, "runs entering the cluster:", [(s, t[:3], len(t)) for s, t, _ in res if t])
            print(label, "resets (stage, wheel before, wheel after):", [(s, r) for s, _, r in res if r])
