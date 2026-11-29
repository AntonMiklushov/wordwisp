#!/usr/bin/env python3
"""usage: python3 -B -s s2_h7.py N > out/s2_h7.txt
Phone-fit fix test: S2 with the grid height capped at 7 rows for Hard and
Expert (TIERS patched in memory; S2 files untouched; viable lists as shipped,
which were built for H 9/10). Seeds 0..N-1, S2 `generate` (no fallback)."""
import os, sys, importlib.util
HERE = os.path.dirname(os.path.abspath(__file__))
S2 = os.path.join(HERE, "..", "..", "S2", "proto")
sys.path.insert(0, S2)
spec = importlib.util.spec_from_file_location("s2gen", os.path.join(S2, "gen.py"))
g = importlib.util.module_from_spec(spec)
spec.loader.exec_module(g)
lex = g.Lexicon()
N = int(sys.argv[1])
q = lambda xs, p: sorted(xs)[min(len(xs) - 1, int(p * len(xs)))]
for t in ("hard", "expert"):
    for H in (g.TIERS[t]["H"], 7):
        g.TIERS[t]["H"] = H
        R = [g.generate(lex, t, s) for s in range(N)]
        ok = [r for r in R if r["ok"]]
        errs = sum(1 for r in ok if g.validate(r, lex, g.tier_for(t, r["wheel_size"])))
        ch = [r["checks"] for r in R]
        print(f"{t} H={H}: pass {len(ok)}/{N}; rows max {max(len(r['rows']) for r in ok)}; "
              f"loops mean {sum(r['metrics']['loops'] for r in ok) / len(ok):.2f}; "
              f"score p50 {q([r['score'] for r in ok], .5):.1f}; checks p50 {q(ch, .5)} max {max(ch)}; validator errors {errs}")
    g.TIERS[t]["H"] = 9 if t == "hard" else 10
