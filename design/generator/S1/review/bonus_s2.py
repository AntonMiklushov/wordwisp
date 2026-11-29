#!/usr/bin/env python3
"""usage: python3 -B -s bonus_s2.py N > out/bonus_s2.txt
S2 bonus completeness: S2 bonus list vs an independent recount from raw
ENABLE (3-8 letters, spellable from the wheel) minus S2's blocked list minus
grid words, for seeds 0..N-1 per tier."""
import os, sys, importlib.util
from collections import Counter
HERE = os.path.dirname(os.path.abspath(__file__))
S2 = os.path.join(HERE, "..", "..", "S2")
sys.path.insert(0, os.path.join(S2, "proto"))
spec = importlib.util.spec_from_file_location("s2gen", os.path.join(S2, "proto", "gen.py"))
g = importlib.util.module_from_spec(spec); spec.loader.exec_module(g)
lex = g.Lexicon()
enable = [w for w in open(os.path.join(HERE, "..", "data", "dl_enable", "enable1.txt")).read().split() if 3 <= len(w) <= 8]
blocked = set(open(os.path.join(S2, "data", "blocked.txt")).read().split())
N = int(sys.argv[1]); bad = 0; tot = 0
for t in ("easy", "medium", "hard", "expert"):
    for s in range(N):
        lv = g.generate(lex, t, s)
        if not lv["ok"]:
            continue
        tot += 1
        wc = Counter(lv["root"])
        grid = {w for w, *_ in lv["words"]}
        want = sorted(w for w in enable if w not in blocked and w not in grid and not (Counter(w) - wc))
        if sorted(lv["bonus"]) != want:
            bad += 1
            print(t, s, "missing", sorted(set(want) - set(lv["bonus"]))[:5], "extra", sorted(set(lv["bonus"]) - set(want))[:5])
print(f"S2 bonus lists checked: {tot}, mismatches: {bad}")
