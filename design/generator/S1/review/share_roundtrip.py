#!/usr/bin/env python3
"""usage: python3 -B -s share_roundtrip.py > out/share_roundtrip.txt
Share-code round trip on the hand-drawn suite (cells, seed, cap, extra), plus a
one-character corruption test."""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import custom_fill as cf
ok = bad = caught = 0
for name, art in cf.SHAPES.items():
    cells = cf.parse(art)
    for seed in (1, 12345, 0xFFFFFF):
        for cap_idx, extra in ((2, 0), (4, 1)):
            code = cf.share_code(cells, seed, cap_idx, extra=extra)
            d = cf.decode_share(code)
            minr = min(r for r, _ in cells); minc = min(c for _, c in cells)
            norm = {(r - minr, c - minc) for r, c in cells}
            if d["cells"] == norm and d["seed"] == seed and d["cap_idx"] == cap_idx and d["extra"] == extra:
                ok += 1
            else:
                bad += 1
            j = len(code) // 2
            corrupt = code[:j] + cf.B32[(cf.B32.index(code[j]) + 1) % 32] + code[j + 1:]
            try:
                cf.decode_share(corrupt)
            except (ValueError, IndexError):
                caught += 1
lens = sorted({len(cf.share_code(cf.parse(a), 1, 2)) for a in cf.SHAPES.values()})
print(f"round trips ok {ok}, wrong {bad}; one-character corruptions detected {caught}/{ok + bad}; code lengths {lens}")
