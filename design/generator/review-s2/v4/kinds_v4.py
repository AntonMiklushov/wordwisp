#!/usr/bin/env python3
"""S2 v4: (1) stages whose wheel step does not match the kind label (dissolve
retried with bridge/swap candidates, fix B); (2) tabu legitimacy: a stage that
reuses a tabu wheel is legal only if every candidate of its candidate mode was
tabu. usage: kinds_v4.py RUNS STAGES PROTO"""
import collections, sys
from multiprocessing import Pool
sys.path.insert(0, sys.argv[3])
import gen, bloom
LEX = gen.Lexicon(); G = bloom.grow_keys(LEX)
RUNS, STAGES = int(sys.argv[1]), int(sys.argv[2])
one = lambda s: bloom.run(LEX, G, s, STAGES)
def f(s): return s, one(s)
if __name__ == "__main__":
    with Pool(16) as p:
        res = p.map(f, range(RUNS), chunksize=2)
    C = collections.Counter
    out = C()
    for s, log in res:
        for a, b in zip(log, log[1:]):
            if b["kind"] == "reset":
                continue
            plus, minus = C(b["wheel"]) - C(a["wheel"]), C(a["wheel"]) - C(b["wheel"])
            step = (sum(plus.values()), sum(minus.values()))
            cm = {(1, 0): "grow", (2, 1): "bridge", (1, 1): "swap"}[step]
            out[f"{b['kind']} via {cm}"] += 1
            if b["kind"] == "dissolve" and cm != "grow":
                print("dissolve via", cm, "seed", s, "stage", b["stage"], a["wheel"], "->", b["wheel"], "dissolved", b["dissolved"])
            if b["wheel"] in a["tabu"]:
                allc = [x for x, _ in bloom.next_wheels(G, a["wheel"], [], cm)]
                legal = all(x in a["tabu"] for x in allc)
                out["tabu reuse " + ("legal (all candidates tabu)" if legal else "ILLEGAL")] += 1
    print(dict(sorted(out.items())))
