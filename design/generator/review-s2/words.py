#!/usr/bin/env python3
"""Word-policy audit of final-proto's built lexicon (read only).
1. expansion-only blocked words that are common (SCOWL <= 35 or rank <= 12k)
2. the same expansion with standard English inflection rules only
3. delivered levels (S1 bench JSON) against blocked.tsv
4. flags: can a block-class word be told apart from an ordinary bonus word?
5. SCOWL/rank of frequent glue words"""
import json, os, re, sys
FP = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "final-proto")
B = os.path.join(FP, "data", "built")
lex = {}
for ln in open(os.path.join(B, "lexicon.tsv")):
    w, sc, cnt, rk, fl = ln.rstrip("\n").split("\t")
    lex[w] = (int(sc), int(rk), fl)
blocked = {}
for ln in open(os.path.join(B, "blocked.tsv")):
    w, c, o = ln.rstrip("\n").split("\t")
    blocked[w] = (c, o)

print("1. expansion-only blocked words (origin '+infl') that are common:")
common = [(w, c, o, lex.get(w, (99, 0, ""))) for w, (c, o) in sorted(blocked.items()) if o.endswith("+infl")]
for w, c, o, (sc, rk, fl) in common:
    if sc <= 35 or 0 < rk <= 12000:
        print(f"   {w:10s} {c:5s} {o:24s} scowl {sc:2d} rank {rk:6d} flags {fl}")

V = set(lex)
def proper(b):
    """Standard inflections of b only: -s/-es, -ed/-d, -ing, CVC doubling, y->ies/ied."""
    out = {b}
    sib = b.endswith(("s", "x", "z", "ch", "sh"))
    if b.endswith("y") and len(b) > 2 and b[-2] not in "aeiou":
        out |= {b[:-1] + "ies", b[:-1] + "ied", b + "ing"}
    else:
        out.add(b + ("es" if sib else "s"))
    if b.endswith("e"):
        out |= {b + "d", b[:-1] + "ing"}
    elif not b.endswith("y") or b[-2] in "aeiou":
        cvc = len(b) >= 3 and b[-1] not in "aeiouwxy" and b[-2] in "aeiou" and b[-3] not in "aeiou"
        out |= {b + b[-1] + "ed", b + b[-1] + "ing"} if cvc else {b + "ed", b + "ing"}
    return {f for f in out if f in V}

bases = {}
for w, (c, o) in blocked.items():
    if not o.endswith("+infl"):
        bases[w] = c
prop = {}
for b, c in bases.items():
    for f in proper(b):
        prop.setdefault(f, c)
exp_old = {w for w, (c, o) in blocked.items() if o.endswith("+infl")}
exp_new = {f for f in prop if f not in bases}
print(f"\n2. expansion-only words: S1 {len(exp_old)}, standard inflections {len(exp_new)}")
print("   dropped by standard rules:", " ".join(sorted(exp_old - exp_new)))
print("   added by standard rules:  ", " ".join(sorted(exp_new - exp_old)))

if len(sys.argv) > 1:
    d = json.load(open(sys.argv[1]))
    hits = [(t, x[0]) for t, recs in d.items() for r in recs for x in r["words"] if x[0] in blocked]
    print(f"\n3. grid words in {len(sum(d.values(), []))} levels found in blocked.tsv: {len(hits)} {hits[:5]}")

nb_block = sum(1 for w, (c, o) in blocked.items() if c == "block" and w in lex)
flags_of_block = {lex[w][2] for w, (c, o) in blocked.items() if c == "block" and w in lex}
ordinary_B_only = sum(1 for w, v in lex.items() if v[2] == "B" and w not in blocked)
print(f"\n4. block-class words in lexicon: {nb_block}, their flag strings: {flags_of_block}; "
      f"ordinary words with flags exactly 'B': {ordinary_B_only} -> indistinguishable")
print(f"   rows with flag S (slurs) shipped in lexicon.tsv: {sum(1 for v in lex.values() if 'S' in v[2])}")

print("\n5. glue words:", ", ".join(f"{w} scowl {lex[w][0]} rank {lex[w][1]}" for w in
                                  ("ere", "eta", "lea", "ire", "roe", "rhea", "sere", "ides", "pis", "lire", "fer", "genii", "tor", "ens", "ern", "nee", "oes", "ted")
                                  if w in lex))
