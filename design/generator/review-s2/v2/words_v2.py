#!/usr/bin/env python3
"""v2 word-policy audit (S2 M2, M3, director decisions). Reads S1's built files only.
usage: python3 -I words_v2.py"""
import collections, os
FP = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "final-proto", "data", "built")
lex = {}
for ln in open(os.path.join(FP, "lexicon.tsv")):
    w, sc, cnt, rk, fl = ln.rstrip("\n").split("\t")
    lex[w] = (int(sc), int(rk), fl)
blk = {l.split("\t")[0]: l.split("\t")[1] for l in open(os.path.join(FP, "blocked.tsv"))}
v1 = {}
for ln in open(os.path.join(FP, "v1", "lexicon.tsv")):
    w, sc, cnt, rk, fl = ln.rstrip("\n").split("\t")
    v1[w] = fl
print("flag combos:", sorted(collections.Counter("".join(sorted(f[2])) for f in lex.values()).items()))
print("rows: v2", len(lex), "v1", len(v1), "; v1 rows dropped:", len(set(v1) - set(lex)),
      "of which v1 'S' rows:", sum("S" in v1[w] for w in set(v1) - set(lex)))
print("blocked (any class) with flag B:", [w for w in blk if w in lex and "B" in lex[w][2]])
print("blocked with flag A:", [w for w in blk if w in lex and "A" in lex[w][2]])
print("slur-class words present in lexicon:", [w for w, c in blk.items() if c == "slur" and w in lex])
print("block-class words in v1 with B (ENABLE) but not H in v2:",
      [w for w, c in blk.items() if c == "block" and "B" in v1.get(w, "") and "H" not in lex.get(w, ("", "", ""))[2]])
print("H words not in blocked.tsv:", [w for w in lex if "H" in lex[w][2] and w not in blk])
print("H count", sum("H" in f[2] for f in lex.values()), "B count", sum("B" in f[2] for f in lex.values()),
      "A count", sum("A" in f[2] for f in lex.values()), "G count", sum("G" in f[2] for f in lex.values()))
for w in ("peer peers heroine heroines jape japes spicer spicers titer titers crape crapes heller hellers "
          "chink chinks chinking gypsy gypsies anally anal ere sucked bloodied breasted craps").split():
    print(f"  {w:10s} v1={v1.get(w, '-'):4s} v2={lex[w][2] if w in lex else '-':4s} class={blk.get(w, '-')}")
