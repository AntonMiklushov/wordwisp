#!/usr/bin/env python3
"""Regression test of the v2 generator refactor (m5: search() gained start/must/
max_words, check() takes the tier, plural cap deleted). Runs S1's unmodified v2
gen.py on the v1 lexicon with S2's round-1 joint certified lists and prints the
digest in S2's bench2.py format. Equal digests to review-s2/out/joint.txt and
joint108.txt mean v2 tiers = v1 + S2's deltas, byte for byte.
usage: python3 -I regress_v2.py N"""
import hashlib, json, os, sys
HERE = os.path.dirname(os.path.abspath(__file__))
FP = os.path.join(HERE, "..", "..", "final-proto")
sys.path.insert(0, FP)
import gen, oracle
from multiprocessing import Pool
LEXV1 = os.path.join(FP, "data", "built", "v1", "lexicon.tsv")
VIA = {t: os.path.join(HERE, "..", "out", "v_joint108" if t == "expert" else "v_joint", f"viable_{t}.txt") for t in gen.TIERS}
LEX, RL = None, {}


def init():
    global LEX
    LEX = gen.Lexicon(LEXV1)
    for t in gen.TIERS:
        RL[t] = [l.strip() for l in open(VIA[t]) if l.strip()]


def one(a):
    t, i = a
    lv = gen.endless(LEX, t, i, RL[t])
    errs = oracle.check(lv, LEX, gen.TIERS[t]) if lv else ["EMPTY"]
    return t, i, lv and [lv["wheel"], lv["grid"], lv["words"], lv["reveal"]], errs


if __name__ == "__main__":
    N = int(sys.argv[1])
    with Pool(16, init) as p:
        res = p.map(one, [(t, i) for t in gen.TIERS for i in range(N)], chunksize=1)
    for t in gen.TIERS:
        rr = [r for r in res if r[0] == t]
        dig = hashlib.sha256(json.dumps([r[2] for r in rr]).encode()).hexdigest()[:12]
        print(f"== {t} v2 code, v1 lexicon, S2 joint lists: N={len(rr)} delivered={sum(1 for r in rr if r[2])} "
              f"oracle-errors={sum(1 for r in rr if r[3])} digest={dig}")
