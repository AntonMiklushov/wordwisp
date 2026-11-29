#!/usr/bin/env python3
"""Audit of out/bench500.json: size spread (S2 M1), archaic words (S2 m4),
blocked or hidden words in grids. usage: python3 -I audit.py [json]"""
import json, os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gen
lex = gen.Lexicon()
B = json.load(open(sys.argv[1] if len(sys.argv) > 1 else os.path.join(gen.HERE, "out", "bench500.json")))
blocked = {l.split("\t")[0] for l in open(os.path.join(gen.HERE, "data", "built", "blocked.tsv"))}
ARCH = "ere eta lea rhea sere ides lire tor fer ens pis genii haler redid ecru".split()
for tier, recs in B.items():
    t = gen.TIERS[tier]
    ne = [r["m"]["neff"] for r in recs]
    shapes = {json.dumps([["#" if ch != "." else "." for ch in row] for row in r["grid"]]) for r in recs}
    print(f"{tier}: mean neff {sum(ne) / len(ne):.2f}; at the floor {t['n'][0]}: {ne.count(t['n'][0])}/{len(ne)}; "
          f"neff histogram {dict(sorted((k, ne.count(k)) for k in set(ne)))}; distinct shapes {len(shapes)}; "
          f"distinct grids {len({json.dumps(r['grid']) for r in recs})}; "
          f"mean loops {sum(r['m']['loops'] for r in recs) / len(recs):.2f}; mean cpw {sum(r['m']['cpw'] for r in recs) / len(recs):.2f}; "
          f"mean leaves4 {sum(r['m']['leaves4'] for r in recs) / len(recs):.2f}")
words = [w[0] for recs in B.values() for r in recs for w in r["words"]]
print("archaic-list hits in grids:", {a: words.count(a) for a in ARCH if words.count(a)}, "total", sum(words.count(a) for a in ARCH))
arch = {l.split("\t")[0] for l in open(os.path.join(gen.HERE, "data", "reviewed.tsv")) if l.rstrip("\n").endswith("\tarchaic")}
for tier, recs in B.items():
    hits = [x[0] for r in recs for x in r["words"] if x[0] in arch]
    print(f"{tier}: reviewed-archaic grid answers {len(hits)} of {sum(len(r['words']) for r in recs)} "
          f"in {sum(any(x[0] in arch for x in r['words']) for r in recs)} levels {sorted(set(hits))}")
print("grid words that are blocked:", sum(w in blocked for w in words), "; hidden:", sum(w in lex.hidden for w in words))
