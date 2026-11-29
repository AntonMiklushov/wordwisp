#!/usr/bin/env python3
"""usage: python3 -B -s balance.py S2_BATCH S1_OUT > out/balance.txt
Tier balance: S1's provisional difficulty D (reveal 0 for S2, which has none)
on S2 levels and on S1 delivered levels; overlap between adjacent tiers."""
import json, os, sys
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, "..", "proto"))
import gen
from validate import metrics
size = {l.split()[0]: int(l.split()[1]) for l in open(os.path.join(HERE, "..", "data", "built", "answers.tsv"))}
class L: pass
lex = L(); lex.size = size
q = lambda xs, p: sorted(xs)[min(len(xs) - 1, int(p * len(xs)))]
T = ("easy", "medium", "hard", "expert")


def D_of(rows, words, wheel_len, tier, reveal):
    m = metrics(rows)
    lx = gen.lexical(words, lex)
    t = dict(gen.TIERS[tier]); t["reveal"] = reveal
    return gen.difficulty(m, lx, wheel_len, t)


S2 = [x for x in json.load(open(sys.argv[1]))["levels"] if x["ok"] and x["tier"] in T]
res = {}
for x in S2:
    res.setdefault(("S2", x["tier"]), []).append(D_of(x["rows"], [w[0] for w in x["words"]], x["wheel_size"], x["tier"], 0))
for t in T:
    for l in open(os.path.join(sys.argv[2], f"delivered_{t}.jsonl")):
        x = json.loads(l)
        res.setdefault(("S1", t), []).append(x["difficulty"])
for who in ("S2", "S1"):
    print(f"{who}: D p10 / p50 / p90 per tier; overlap = share of the harder tier below the easier tier's p90")
    for i, t in enumerate(T):
        xs = res[(who, t)]
        line = f"  {t:7s} {q(xs,.1):5.2f} / {q(xs,.5):5.2f} / {q(xs,.9):5.2f}"
        if i:
            prev = res[(who, T[i - 1])]
            line += f"   overlap with {T[i-1]}: {sum(1 for v in xs if v < q(prev, .9)) / len(xs):.0%}"
        print(line)
