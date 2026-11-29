#!/usr/bin/env python3
"""usage: python3 -I fallback.py DATA_DIR BENCH_JSONL OUT_DELIVERED_JSONL
Reruns failed seeds through generate_with_fallback (the device entry point) and
writes the delivered level for every seed: the bench row if it passed, else the
fallback result, whose ms/checks are summed over all steps including step 0."""
import json, os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gen
from validate import validate

lex, roots = gen.load(sys.argv[1])
rows = [json.loads(l) for l in open(sys.argv[2])]
failed = [r for r in rows if not r["ok"]]
fixed = 0
steps = {}
ms = []
delivered = {r["seed"]: r for r in rows}
for r in failed:
    lv = gen.generate_with_fallback(lex, roots, r["tier"], r["seed"])
    errs = validate(lv, lex.size, lex.bonus, lv["box"], gen.TIERS[r["tier"]]["min_len"]) if "grid" in lv else ["no level"]
    assert not errs, errs
    fixed += lv["ok"]
    steps[lv["fallback_steps"]] = steps.get(lv["fallback_steps"], 0) + 1
    ms.append(lv["ms"])
    lv["errors"] = errs
    delivered[r["seed"]] = lv
with open(sys.argv[3], "w") as f:
    for k in sorted(delivered):
        f.write(json.dumps(delivered[k]) + "\n")
t = rows[0]["tier"]
print(f"{t}: failed {len(failed)}/{len(rows)}, fixed by fallback {fixed}, still failing {len(failed)-fixed}, "
      f"final pass {(len(rows)-len(failed)+fixed)/len(rows):.1%}, steps used {dict(sorted(steps.items()))}")
