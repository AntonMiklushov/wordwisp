#!/usr/bin/env python3
"""usage: python3 -B -s check_s2.py S2_BATCH_JSON > out/check_s2.txt

Independent checks of S2's 2,500 batch levels with S1 code and S1 data:
  1. runs == declared words WITH positions (S2's validator compares multisets only)
  2. open-style property: no 2x2 letter block (S2 claims classic rules)
  3. dictionary: every grid word in S1 answers (SCOWL size) and not in S1 filter
  4. S1 structure metrics (cyc, X2, F, hang, leaves4, tail) and S1 gates per tier
  5. word quality: SCOWL size mix, most frequent rare words, hand watch list
  6. phone fit at 360x640 (usable grid area 328 x 230 dp, from the mockup
     layout formula; computed, not rendered)
It never imports S2 code and never writes into S2's directory.
"""
import json, os, sys
from collections import Counter

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, "..", "proto"))
from validate import scan, metrics  # S1 code
import gen as s1  # S1 tiers and score

DATA = os.path.join(HERE, "..", "data", "built")
size = {}
for ln in open(os.path.join(DATA, "answers.tsv")):
    w, s = ln.split()
    size[w] = int(s)
filt = set(open(os.path.join(DATA, "filter.txt")).read().split())
enable = set(open(os.path.join(HERE, "..", "data", "dl_enable", "enable1.txt")).read().split())

# Mild-to-strong vulgar or slur-adjacent words that LDNOOBW does not list.
# Hand list by S1 for this review only; a reviewed in-repo list is the fix.
WATCH = set("""turd turds piss pissed pisses crap craps crapped damn damned hell hells
bastard bastards slut sluts whore whores wank wanks prick pricks twat dyke dykes
fag fags poop poops pee pees fart farts farted bum bums butt butts boob boobs
tit tits nude nudes sexy sexed horny kinky booze stoned rape raped rapes rapist
nazi nazis kill killed killer gun guns drug drugs dope opium heroin""".split())

S2_CAP = {"easy": 35, "easy4": 35, "medium": 35, "hard": 40, "expert": 50}
S1_TIER = {"easy": "easy", "easy4": "easy", "medium": "medium", "hard": "hard", "expert": "expert"}


def cell_dp(rows, cols, W=328, H=230):
    gap = max(4, round(min(W, H) / 70))
    return int(min(84, (W - gap * (cols - 1)) / cols, (H - gap * (rows - 1)) / rows))


def has_2x2(rows):
    for r in range(len(rows) - 1):
        for c in range(len(rows[0]) - 1):
            if all(rows[r + a][c + b] != "." for a in (0, 1) for b in (0, 1)):
                return True
    return False


def pct(xs, q):
    xs = sorted(xs)
    return xs[min(len(xs) - 1, int(q * len(xs)))]


def main(path):
    L = json.load(open(path))["levels"]
    by = {}
    for lv in L:
        by.setdefault(lv["tier"], []).append(lv)
    allwords = Counter()
    for tier in ("easy4", "easy", "medium", "hard", "expert"):
        lvs = [x for x in by[tier] if x["ok"]]
        t1 = s1.TIERS[S1_TIER[tier]]
        errs, block2, notdict, filtered, watch = [], 0, Counter(), Counter(), Counter()
        gatefail, fails_by = 0, Counter()
        M = []
        sizes = Counter()
        cells = []
        for lv in lvs:
            rows = lv["rows"]
            runs = sorted((w, r, c, "H" if d == 0 else "V") for w, r, c, d in
                          [(x[0], x[1], x[2], x[3]) for x in lv["words"]])
            if sorted(scan(rows)) != runs:
                errs.append((lv["seed"], "runs/positions differ"))
            if has_2x2(rows):
                block2 += 1
            for w, *_ in lv["words"]:
                allwords[(tier, w)] += 1
                if w not in size or w not in enable:
                    notdict[w] += 1
                if w in filt:
                    filtered[w] += 1
                if w in WATCH:
                    watch[w] += 1
                sizes[size.get(w, 99)] += 1
            m = metrics(rows)
            words = [x[0] for x in lv["words"]]
            lx = s1.lexical(words, LEX)
            m["ndup"], m["infl"] = lx["ndup"], lx["infl"]
            m["score"] = s1.level_score(m, t1)
            f = [g for g in s1.gate_fail(m, t1) if g != "n"]  # word-count ranges differ by design
            if f:
                gatefail += 1
                fails_by.update(f)
            M.append(m)
            cells.append(cell_dp(len(rows), len(rows[0])))
        n = len(lvs)
        print(f"## {tier}: {n} ok levels")
        print(f"  runs with positions != declared words: {len(errs)} {errs[:3]}")
        print(f"  levels with a 2x2 letter block (not open style): {block2}")
        print(f"  grid words not in S1 answers/ENABLE: {sum(notdict.values())} {notdict.most_common(5)}")
        print(f"  grid words in S1 filter: {sum(filtered.values())} {filtered.most_common(5)}")
        print(f"  grid words on S1 watch list: {sum(watch.values())} {watch.most_common(12)}")
        tot = sum(sizes.values())
        print("  grid-word SCOWL size share: " + ", ".join(
            f"{k}: {v / tot:.0%}" for k, v in sorted(sizes.items())))
        for k, fmt in (("cyc", "{}"), ("X2", "{:.2f}"), ("F", "{:.2f}"), ("score", "{:.1f}")):
            xs = [m[k] for m in M]
            print(f"  S1 {k} p10/p50/p90: " + " / ".join(fmt.format(pct(xs, q)) for q in (.1, .5, .9)))
        for k in ("hang", "leaves4", "tail"):
            xs = [m[k] for m in M]
            print(f"  S1 {k}: mean {sum(xs) / n:.2f}, levels with >=1: {sum(1 for x in xs if x) / n:.0%}")
        print(f"  fail S1 {S1_TIER[tier]} gates (ignoring n): {gatefail / n:.0%}  {fails_by.most_common()}")
        c = Counter(cells)
        print(f"  cell dp at 360x640 p10/p50/min: {pct(cells, .1)} / {pct(cells, .5)} / {min(cells)};"
              f" levels < 24 dp: {sum(1 for x in cells if x < 24) / n:.0%}")
        rows_hist = Counter(len(lv["rows"]) for lv in lvs)
        print(f"  grid rows histogram: {sorted(rows_hist.items())}")
    # rare words that recur
    print("\n## Rare grid words (SCOWL size >= 50) that occur, by tier, most frequent")
    for tier in ("easy", "medium", "hard", "expert"):
        rare = Counter({w: k for (t, w), k in allwords.items() if t == tier and size.get(w, 99) >= 50})
        print(f"  {tier}: {sum(rare.values())} uses, e.g. {[w for w, _ in rare.most_common(15)]}")


class _Lex:
    pass


LEX = _Lex()
LEX.size = size

if __name__ == "__main__":
    main(sys.argv[1])
