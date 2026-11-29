#!/usr/bin/env python3
"""usage: python3 -B -s separation.py S2_BATCH_JSON S1_OUT_DIR > out/separation.txt

Do S2's metrics separate dull from intricate? Scores three sets with BOTH
metric suites:
  - the owner's rejected mockup (dull reference)
  - S2's own passing levels: the ones S1 metrics flag as mockup-like
    (a one-crossing word hung by its end letter = the mockup's TON)
  - S1's delivered dense levels (intricate by S1's measure)
S2 code is imported read-only (python -B, no bytecode written into S2/).
"""
import json, os, sys

HERE = os.path.dirname(os.path.abspath(__file__))
S2P = os.path.join(HERE, "..", "..", "S2", "proto")
sys.path.insert(0, S2P)
import gen as s2  # noqa: E402
sys.path.pop(0)
sys.path.insert(0, os.path.join(HERE, "..", "proto"))
import importlib.util  # noqa: E402
spec = importlib.util.spec_from_file_location("s1gen", os.path.join(HERE, "..", "proto", "gen.py"))
s1 = importlib.util.module_from_spec(spec)
spec.loader.exec_module(s1)
from validate import metrics as s1metrics, scan  # noqa: E402

LEX2 = s2.Lexicon()


def s2_eval(rows, tier):
    """S2 metrics/score/gates from rendered rows (no legality check)."""
    lay = s2.Layout()
    for w, r, c, d in scan(rows):
        lay.place(w, r, c, 0 if d == "H" else 1)
    for w, *_ in lay.words:
        LEX2.level.setdefault(w, 70)
    m = s2.metrics(lay, LEX2)
    t = s2.tier_for(tier, len(max((w for w, *_ in lay.words), key=len)))
    return m, s2.level_score(m), [g for g in s2.gate(m, t) if g not in ("n", "bbox")]


def show(rows, pre="    "):
    return "\n".join(pre + " ".join(r) for r in rows)


def main(batch, s1out):
    L = [x for x in json.load(open(batch))["levels"] if x["ok"] and x["tier"] != "easy4"]
    mock = ["stone.", "...o.s", "...t.e", "tone.n", "...set"]  # placeholder, rebuilt below
    g = [["."] * 6 for _ in range(7)]
    for w, r, c, d in [("stone", 0, 0, "H"), ("notes", 0, 3, "V"), ("sent", 0, 0, "V"),
                       ("tone", 3, 0, "H"), ("set", 4, 3, "H"), ("ton", 4, 5, "V")]:
        for i, ch in enumerate(w):
            rr, cc = (r + i, c) if d == "V" else (r, c + i)
            g[rr][cc] = ch
    mock = ["".join(x) for x in g]
    m2, sc2, f2 = s2_eval(mock, "easy")
    print("## Rejected mockup")
    print(show(mock))
    print(f"  S2 score {sc2:.1f}, S2 easy gates failed {f2}, dangling {m2['dangling']}, elbow {m2['corner_share']:.2f}")
    # Mockup with the anagram family removed: NOTES -> a non-anagram with the same
    # crossing letters is impossible here, so test the family-free gate set instead.
    print(f"  S2 gates without the family gate: {[x for x in f2 if x != 'family']}")

    print("\n## S2 passing levels that S1 flags as mockup-like (hang >= 1)")
    for tier in ("medium", "hard", "expert"):
        sub = [x for x in L if x["tier"] == tier]
        flagged = []
        for x in sub:
            m = s1metrics(x["rows"])
            if m["hang"] >= 1:
                flagged.append((x["score"], x, m))
        flagged.sort(key=lambda z: -z[0])
        print(f"  {tier}: {len(flagged)}/{len(sub)} passing levels have hang>=1; "
              f"their S2 score p50 {sorted(f[0] for f in flagged)[len(flagged)//2]:.1f} vs tier p50 "
              f"{sorted(x['score'] for x in sub)[len(sub)//2]:.1f}")
        for sc, x, m in flagged[:1]:
            words = sorted((w for w, *_ in x["words"]), key=lambda w: (-len(w), w))
            print(f"  highest-scoring such {tier} level: seed {x['seed']}, S2 score {sc:.1f}, "
                  f"S1 hang {m['hang']} leaves4 {m['leaves4']} tail {m['tail']} cyc {m['cyc']}")
            print("   words: " + " ".join(words))
            print(show(x["rows"], "      "))

    print("\n## Correlation of S2 score with S1 structure flags on S2 levels")
    for tier in ("medium", "hard", "expert"):
        sub = [x for x in L if x["tier"] == tier]
        a = [x["score"] for x in sub if s1metrics(x["rows"])["hang"] == 0]
        b = [x["score"] for x in sub if s1metrics(x["rows"])["hang"] >= 1]
        print(f"  {tier}: mean S2 score hang=0 {sum(a)/len(a):.1f} (n={len(a)}), hang>=1 {sum(b)/len(b):.1f} (n={len(b)})")

    print("\n## S1 delivered dense levels scored by S2 metrics")
    for tier in ("easy", "medium", "hard", "expert"):
        D = [json.loads(l) for l in open(os.path.join(s1out, f"delivered_{tier}.jsonl"))]
        D = [x for x in D if x["ok"]]
        res = [s2_eval(x["grid"], tier) for x in D]
        sc = sorted(r[1] for r in res)
        failed = sum(1 for r in res if r[2])
        from collections import Counter
        fc = Counter(g for r in res for g in r[2])
        print(f"  {tier}: {len(D)} levels, S2 score p10/p50/p90 {sc[len(sc)//10]:.1f} / {sc[len(sc)//2]:.1f} / "
              f"{sc[9*len(sc)//10]:.1f}; fail S2 {tier} gates (ignoring n, bbox) {failed/len(D):.0%} {fc.most_common(4)}")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
