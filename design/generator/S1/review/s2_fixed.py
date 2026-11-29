#!/usr/bin/env python3
"""usage: python3 -B -s s2_fixed.py N > out/s2_fixed.txt
S2 with S1's corrections patched in memory (S2 files untouched):
  dangle_max 0 in every tier (superset of hang = 0), Easy grid cap 20,
  H = 7 for every tier, Expert roots limited to SCOWL <= 35 (the viable list
  bypasses root_cap, so it is filtered directly). Seeds 0..N-1, `generate`
  (no fallback). Also counts Expert roots above size 35 in the shipped batch."""
import json, os, sys, importlib.util
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, "..", "proto"))
S2 = os.path.join(HERE, "..", "..", "S2", "proto")
sys.path.insert(0, S2)
spec = importlib.util.spec_from_file_location("s2gen", os.path.join(S2, "gen.py"))
g = importlib.util.module_from_spec(spec)
spec.loader.exec_module(g)
from validate import metrics  # S1 scanner
lex = g.Lexicon()
N = int(sys.argv[1])
q = lambda xs, p: sorted(xs)[min(len(xs) - 1, int(p * len(xs)))]

B = [x for x in json.load(open(os.path.join(HERE, "out", "s2_batch500_h11.json")))["levels"]
     if x["ok"] and x["tier"] == "expert"]
print(f"shipped S2 Expert batch: roots above SCOWL 35: {sum(1 for x in B if lex.level[x['root']] > 35)}/{len(B)}")

for t in g.TIERS:
    g.TIERS[t]["dangle_max"] = 0
    g.TIERS[t]["H"] = 7
g.TIERS["easy"]["cap"] = 20
for n in (7, 8):
    k = ("expert", n)
    before = len(lex.viable[k])
    lex.viable[k] = [w for w in lex.viable[k] if lex.level[w] <= 35]
    print(f"expert/{n} viable roots: {before} -> {len(lex.viable[k])} at root cap 35")
for t in g.TIERS:
    R = [g.generate(lex, t, s) for s in range(N)]
    ok = [r for r in R if r["ok"]]
    errs = sum(1 for r in ok if g.validate(r, lex, g.tier_for(t, r["wheel_size"])))
    hang = sum(1 for r in ok if metrics(r["rows"])["hang"])
    ch = [r["checks"] for r in R]
    print(f"{t}: pass {len(ok)}/{N}; levels with hang {hang}; rows max {max(len(r['rows']) for r in ok)}; "
          f"words p50 {q([r['metrics']['n'] for r in ok], .5)}; score p50 {q([r['score'] for r in ok], .5):.1f}; "
          f"checks p50 {q(ch, .5)} max {max(ch)}; validator errors {errs}")
