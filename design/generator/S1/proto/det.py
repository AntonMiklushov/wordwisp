#!/usr/bin/env python3
"""usage: python3 -I det.py DATA_DIR N  -> prints a content digest per level.
Run twice under different PYTHONHASHSEED values and diff the output."""
import hashlib, json, os, sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gen

lex, roots = gen.load(sys.argv[1])
for t in gen.TIERS:
    for seed in range(1, int(sys.argv[2]) + 1):
        lv = gen.generate_with_fallback(lex, roots, t, seed)
        content = {k: lv.get(k) for k in ("wheel", "grid", "words", "bonus", "reveal", "ok")}
        h = hashlib.sha256(json.dumps(content, sort_keys=True).encode()).hexdigest()[:16]
        print(t, seed, lv.get("wheel"), h)
