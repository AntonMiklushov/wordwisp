#!/usr/bin/env python3
"""usage: python3 -B -s custom_masks.py DATA_DIR S1_OUT S2_BATCH > out/custom_masks.txt
Custom fill on 'typical' shapes: the masks of real generated levels (S2 open
style for Easy/Medium, S1 dense style for Hard/Expert), 100 masks each, seed 1,
at that tier's rarity cap. Also an exhaustive feasibility run for solid blocks."""
import json, os, sys, time
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import custom_fill as cf
cf.ORDER = os.environ.get("ORDER", "rich")

data, s1out, s2b = sys.argv[1:4]
lex = cf.Lex(data)


def mask(rows):
    return {(r, c) for r, row in enumerate(rows) for c, ch in enumerate(row) if ch != "."}


def blocks(rows, k):
    H, W = len(rows), len(rows[0])
    return any(all(rows[r + a][c + b] != "." for a in range(k) for b in range(k))
               for r in range(H - k + 1) for c in range(W - k + 1))


S2 = [x for x in json.load(open(s2b))["levels"] if x["ok"]]
sets = []
for tier, cap in (("easy", 20), ("medium", 35)):
    sets.append((f"S2 {tier} masks (open)", cap, [mask(x["rows"]) for x in S2 if x["tier"] == tier][:100]))
for tier, cap in (("hard", 40), ("expert", 50)):
    D = [json.loads(l) for l in open(os.path.join(s1out, f"delivered_{tier}.jsonl"))]
    D = [x for x in D if x["ok"]]
    print(f"S1 {tier}: levels with a 2x2 block {sum(blocks(x['grid'], 2) for x in D)}/{len(D)}, "
          f"with a 3x3 block {sum(blocks(x['grid'], 3) for x in D)}/{len(D)}")
    sets.append((f"S1 {tier} masks (dense)", cap, [mask(x["grid"]) for x in D][:100]))
print()
print("| Mask set | Cap | Filled strict / any | Roots tried p50/max | Nodes p50/p95/max | Python ms p50/p95/max |")
print("|---|---|---|---|---|---|")
for name, cap, masks in sets:
    R = [cf.fill(lex, m, 1, cap) for m in masks]
    ok = [r for r in R if r["ok"]]
    q = lambda xs, p: sorted(xs)[min(len(xs) - 1, int(p * len(xs)))]
    nd = [r["nodes"] for r in R]; ms = [r["ms"] for r in R]; rt = [r["roots_tried"] for r in R]
    print(f"| {name} | {cap} | {sum(1 for r in ok if not r['relaxed'])} / {len(ok)} of {len(R)} | "
          f"{q(rt,.5)}/{max(rt)} | {q(nd,.5)}/{q(nd,.95)}/{max(nd)} | {q(ms,.5):.0f}/{q(ms,.95):.0f}/{max(ms):.0f} |")
    fails = [(m, r) for m, r in zip(masks, R) if not r["ok"]]
    for m, r in fails[:2]:
        H = max(a for a, _ in m) + 1; W = max(b for _, b in m) + 1
        print(f"    no fill example: {r['reason']}, worst slot {r['worst_slot']}")
        print("\n".join("      " + "".join("#" if (a, b) in m else "." for b in range(W)) for a in range(H)))

print("ORDER", cf.ORDER)
print("\nExhaustive solid-block feasibility (all roots, 100k nodes per root, relaxed caps, cap 70):")
cf.NODES_PER_ROOT, cf.ROOTS_MAX = 100000, 10 ** 6
for name, extra in (("block 3x3", 0), ("block 3x3", 1), ("block 3x3", 2), ("block 3x4", 0), ("block 3x4", 1)):
    t = time.perf_counter()
    r = cf._fill(lex, cf.parse(cf.SHAPES[name]), 1, 70, None, extra, strict=False)
    print(f"  {name}, wheel = longest run + {extra}: {'FILLED ' + ' '.join(r['words']) if r['ok'] else 'no fill'}; "
          f"roots tried {r['roots_tried']}, nodes {r['nodes']}, {time.perf_counter() - t:.1f} s")
