#!/usr/bin/env python3
"""usage: python3 -I measure_extra.py DATA_DIR
(a) Medium wheel picking, max-of-8 vs first-above-median, with the fixed seeding.
(b) Peak scored states kept per search, Expert, 50 seeds."""
import json, os, sys
from collections import Counter
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gen

lex, roots = gen.load(sys.argv[1])
N = 300
cur = Counter()
for seed in range(1, N + 1):
    lv = gen.generate(lex, roots, "medium", seed)
    cur["".join(sorted(lv["root"]))] += 1
orig = gen.pick_wheel


def max_of_8(lex_, tier, rng, L, rb):
    roots_ = rb[(tier["root_cap"], tier["min_len"], L)]
    best = None
    for _ in range(8):
        r = roots_[rng.below(len(roots_))]
        pool, ncls, R = gen.richness(lex_, r, tier)
        if best is None or R > best[3]:
            best = (r, pool, ncls, R)
    return best


gen.pick_wheel = max_of_8
mx = Counter()
for seed in range(1, N + 1):
    lv = gen.generate(lex, roots, "medium", seed)
    mx["".join(sorted(lv["root"]))] += 1
gen.pick_wheel = orig
print(f"medium {N} seeds: first-above-median distinct {len(cur)}, top {cur.most_common(3)}")
print(f"medium {N} seeds: max-of-8            distinct {len(mx)}, top {mx.most_common(3)}")
peaks = []
for seed in range(1, 51):
    peaks.append(gen.generate(lex, roots, "expert", seed)["states"])
peaks.sort()
print(f"expert 50 seeds: scored states kept per search p50 {peaks[25]} max {peaks[-1]}")
