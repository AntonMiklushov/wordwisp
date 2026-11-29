#!/usr/bin/env python3
"""usage: python3 -B -s expert_dense.py N > out/expert_dense.txt
Does S1 Expert become dense if 3-letter words are allowed (min_len 3, s3max 0.25)?
Patches S1 TIERS in memory only; S1 files unchanged."""
import os, sys
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, "..", "proto"))
import gen
from validate import validate, metrics

N = int(sys.argv[1])
lex, roots = gen.load(os.path.join(HERE, "..", "data", "built"))


def blocks(rows):
    return sum(1 for r in range(len(rows) - 1) for c in range(len(rows[0]) - 1)
               if all(rows[r + a][c + b] != "." for a in (0, 1) for b in (0, 1)))


for label, patch in (("expert as designed (min_len 4, s3max 0)", {}),
                     ("expert min_len 3, s3max 0.25", dict(min_len=3, s3max=0.25))):
    saved = dict(gen.TIERS["expert"])
    gen.TIERS["expert"].update(patch)
    roots.update(gen.build_roots(lex))
    ok = b = err = 0
    cyc, ch = [], []
    for s in range(1, N + 1):
        lv = gen.generate(lex, roots, "expert", s)
        if lv.get("ok"):
            ok += 1
            b += blocks(lv["grid"]) > 0
            cyc.append(metrics(lv["grid"])["cyc"])
            err += bool(validate(lv, lex.size, lex.bonus, lv["box"], gen.TIERS["expert"]["min_len"]))
        ch.append(lv["checks"])
    gen.TIERS["expert"].clear()
    gen.TIERS["expert"].update(saved)
    cyc.sort(); ch.sort()
    print(f"{label}: pass {ok}/{N}; levels with a 2x2 block {b}/{ok}; cyc p50 {cyc[len(cyc) // 2] if cyc else '-'}; "
          f"checks p50 {ch[len(ch) // 2]}; validator errors {err}")
