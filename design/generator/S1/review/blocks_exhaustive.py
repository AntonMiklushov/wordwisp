#!/usr/bin/env python3
"""usage: python3 -B -s blocks_exhaustive.py DATA > out/blocks_exhaustive.txt
Solid blocks, all roots in random order, 100k nodes per root, relaxed caps,
caps 35 / 50 / 70, wheel = longest run + 0/1/2."""
import os, sys, time
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import custom_fill as cf
cf.ORDER, cf.NODES_PER_ROOT, cf.ROOTS_MAX = "random", 100000, 10 ** 6
lex = cf.Lex(sys.argv[1])
for name in ("block 3x3", "block 3x4", "block 3x5"):
    for cap in (35, 50, 70):
        for extra in (0, 1, 2):
            t = time.perf_counter()
            r = cf._fill(lex, cf.parse(cf.SHAPES[name]), 1, cap, None, extra, strict=False)
            hit = r["nodes"] >= 100000 * max(1, r["roots_tried"])
            res = ("FILLED " + " ".join(r["words"])) if r["ok"] else ("no fill exists at this cap" if r["roots_tried"] == 0 or not hit else "budget hit")
            print(f"{name} cap {cap} wheel+{extra}: {res}; roots tried {r['roots_tried']}, nodes {r['nodes']}, {time.perf_counter() - t:.1f} s")
