#!/usr/bin/env python3
"""New words per stage and literal wheel-word attachments, for a Bloom proto dir.
usage: python3 -I added_v2.py RUNS STAGES [PROTO_DIR]"""
import collections, os, sys
FP = sys.argv[3] if len(sys.argv) > 3 else os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "final-proto")
sys.path.insert(0, FP)
import gen, bloom
from multiprocessing import Pool
LEX = gen.Lexicon(); G = bloom.grow_keys(LEX)
R, S = int(sys.argv[1]), int(sys.argv[2])
one = lambda s: bloom.run(LEX, G, s, S)
def f(s): return bloom.run(LEX, G, s, S)
with Pool(16) as p:
    allr = p.map(f, range(R))
st = [e for l in allr for e in l[1:]]
h = collections.Counter(len(e["added"]) for e in st)
lit = sum(1 for e in st for w in e["added"] if w == e["wheel"])
keyw = sum(1 for e in st if e["wheel"] in LEX.by_key.get(e["wheel"], ()))
vis = sorted(len(e["words"]) for e in st)
print(f"{os.path.basename(os.path.abspath(FP))} {R}x{S}: new words per stage {dict(sorted(h.items()))}, mean {sum(k * v for k, v in h.items()) / len(st):.2f}; "
      f"visible words p50 {vis[len(vis) // 2]} mean {sum(vis) / len(vis):.1f}; stages whose wheel key is itself a word {keyw}, "
      f"of which that word attached literally {lit}")
