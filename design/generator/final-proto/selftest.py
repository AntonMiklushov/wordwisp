#!/usr/bin/env python3
"""Unit oracles for formulas: loops not inflated by blocks; perm_index bijection."""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gen
lex = gen.Lexicon()


def block(a, b):  # a rows x b cols, all H and V runs as words (letters irrelevant)
    ws = [("x" * b, r, 0, 0) for r in range(a)] + [("x" * a, 0, c, 1) for c in range(b)]
    return ws


ok = True
for a, b in ((3, 3), (3, 4), (4, 5), (3, 8)):
    m = gen.metrics([(w.replace("x", "a"), r, c, d) for w, r, c, d in block(a, b)], type("L", (), {"rank": {"aaa": 1, "aaaa": 1, "aaaaa": 1, "aaaaaaaa": 1}})())
    print(f"solid {a}x{b}: blocks {m['blocks']} loops {m['loops']}")
    ok &= m["loops"] == 0
ring = [("aaaaa", 0, 0, 0), ("aaaaa", 4, 0, 0), ("aaaaa", 0, 0, 1), ("aaaaa", 0, 4, 1)]
m = gen.metrics(ring, type("L", (), {"rank": {"aaaaa": 1}})())
print("ring 5x5: loops", m["loops"])
ok &= m["loops"] == 1
for n in (1, 2, 7, 241, 1621, 5000):
    s = sorted(gen.perm_index(n, i, 12345) for i in range(n))
    ok &= s == list(range(n))
print("perm_index bijection on n in {1,2,7,241,1621,5000}: checked")
# classify: listed bonus, hidden (accepted, not listed), slur (not in the lexicon), grid
c = [lex.classify("shit", set(), "shitake"), lex.classify("this", set(), "shitake"),
     lex.classify("retard", set(), "retardx"), lex.classify("this", {"this"}, "shitake"), lex.classify("hits", set(), "hit")]
print("classify shit/this/retard/this(grid)/hits(unspellable):", c)
ok &= c == ["HIDDEN", "BONUS", "NONE", "GRID", "NONE"] and "retard" not in lex.scowl
print("ALL OK" if ok else "FAIL")
