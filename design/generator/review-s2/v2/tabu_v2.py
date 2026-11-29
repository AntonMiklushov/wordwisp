#!/usr/bin/env python3
"""Is every tabu-wheel reuse in v2 Bloom legitimate (all candidates of that mode
tabu)? Also: resume from a minimal {stage, wheel, words, tabu} record.
usage: python3 -I tabu_v2.py RUNS STAGES"""
import json, os, sys
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "final-proto"))
import gen, bloom
from multiprocessing import Pool
LEX = gen.Lexicon(); G = bloom.grow_keys(LEX)
R, S = int(sys.argv[1]), int(sys.argv[2])
mode = {"grow": "grow", "dissolve": "grow", "bridge": "bridge", "swap": "swap", "swap8": "swap"}


def one(seed):
    log = bloom.run(LEX, G, seed, S)
    bad = legit = 0
    for a, b in zip(log, log[1:]):
        if b["kind"] != "reset" and b["wheel"] in a["tabu"]:
            allc = bloom.next_wheels(G, a["wheel"], [], mode[b["kind"]])
            if all(k in a["tabu"] for k, _ in allc): legit += 1
            else: bad += 1
    mid = log[S // 2 - 1]
    tail = [{k: json.loads(json.dumps(mid[k])) for k in ("stage", "wheel", "words", "tabu")}]
    while len(tail) < S - S // 2 + 1:
        tail.append(bloom.next_stage(LEX, G, seed, tail[-1]))
    return bad, legit, json.dumps(tail[1:]) == json.dumps(log[S // 2:])


with Pool(16) as p:
    res = p.map(one, range(R))
print(f"{R}x{S}: tabu reuses legit (all candidates tabu) {sum(r[1] for r in res)}, illegit {sum(r[0] for r in res)}; "
      f"resume from minimal {{stage,wheel,words,tabu}} record equal: {sum(r[2] for r in res)}/{R}")
