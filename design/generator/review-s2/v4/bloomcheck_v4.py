#!/usr/bin/env python3
"""S2 v4: independent Bloom checks (bloom.py imported read-only; writes nothing).
usage: python3 -I -B bloomcheck_v4.py RUNS STAGES [SWAPS] [PROTO_DIR]
SWAPS (default 3 = shipped): growable set built with bloom.growable(lex, SWAPS);
for 3 it is asserted equal to the lexicon G flags.

No-repeat (owner rule) is checked from the grids only, not from `used`:
a word that is visible at stage k, was visible at some earlier stage, and is
not the same placement kept from stage k-1 is a repeat. Also: two copies of
one word in a grid. `used` is then compared with the grid-derived history.
Save/resume: per run, one resume point p = 2 + mix(seed) % (STAGES - 2); the
stage is JSON round-tripped and reduced to {stage, wheel, words, tabu, used}
(kind/added/dissolved/ops/tried dropped); the resumed tail must equal the
uninterrupted one (all fields). Negative control: the same with `used`
emptied must diverge (shows `used` is load-bearing) and its tail is scanned
for repeats.
Variety numbers: distinct wheels, distinct 8-wheels, distinct placed words,
per-run distinct wheels, revisits of a wheel inside a run, tabu fallbacks."""
import collections, hashlib, json, os, sys
HERE = os.path.dirname(os.path.abspath(__file__))
FP = sys.argv[4] if len(sys.argv) > 4 else os.path.join(HERE, "..", "..", "final-proto")
sys.path.insert(0, FP)
import gen, bloom
from multiprocessing import Pool

RUNS, STAGES = int(sys.argv[1]), int(sys.argv[2])
SWAPS = int(sys.argv[3]) if len(sys.argv) > 3 else 3
LEX = gen.Lexicon()
G = bloom.growable(LEX, SWAPS)
if SWAPS == bloom.SWAP_MIN:
    assert G == bloom.grow_keys(LEX)


def cells_of(words):
    c = {}
    for w, r, cc, d in words:
        for j in range(len(w)):
            p = (r + j * d, cc + j * (1 - d))
            assert c.get(p, w[j]) == w[j], "letter clash"
            c[p] = w[j]
    return c


def runs_of(c):
    out = []
    for d in (0, 1):
        for p in c:
            if (p[0] - d, p[1] - (1 - d)) in c:
                continue
            s, x = "", p
            while x in c:
                s += c[x]
                x = (x[0] + d, x[1] + (1 - d))
            if len(s) >= 2:
                out.append((s, p[0], p[1], d))
    return sorted(out)


def repeats(log, err, tag=""):
    """Grid-only no-repeat scan of one run. Returns the grid-derived order of
    first appearance."""
    seen, order, prev = set(), [], set()
    for e in log:
        ws = [tuple(x) for x in e["words"]]
        cells = cells_of(ws)
        if runs_of(cells) != sorted(ws):
            err[tag + "grid runs != word list"] += 1
        names = [x[0] for x in ws]
        if len(set(names)) != len(names):
            err[tag + "two copies of a word in one grid"] += 1
        for x in ws:
            if x in prev:
                continue                           # same placement kept from the previous stage
            if x[0] in seen:
                err[tag + "REPEAT: word placed again in the run"] += 1
                err[tag + "  ... of them after a reset"] += e["kind"] == "reset"
                err[tag + "  ... moved while visible"] += any(y[0] == x[0] for y in prev)
            else:
                seen.add(x[0])
                order.append(x[0])
        prev = set(ws)
    return order


def resume(seed, log, p, strip_used):
    rec = json.loads(json.dumps(log[p - 1]))
    rec = {k: rec[k] for k in ("stage", "wheel", "words", "tabu", "used")}
    if strip_used:
        rec["used"] = []
    tail = []
    while rec["stage"] < STAGES:
        rec = bloom.next_stage(LEX, G, seed, rec)
        tail.append(rec)
    return tail


def one(seed):
    log = bloom.run(LEX, G, seed, STAGES)
    p = 2 + gen.mix(77, seed) % (STAGES - 2)
    t_ok = resume(seed, log, p, False)
    t_neg = resume(seed, log, p, True) if seed % 4 == 0 else None
    return seed, log, p, t_ok, t_neg


if __name__ == "__main__":
    with Pool(16) as pool:
        res = pool.map(one, range(RUNS), chunksize=1)
    err = collections.Counter()
    wheels, w8, placed, per_run, revisit, tabu_fb, resets = set(), set(), set(), [], 0, 0, 0
    kinds = collections.Counter()
    used_len = []
    for seed, log, p, t_ok, t_neg in res:
        order = repeats(log, err)
        u = log[-1]["used"]
        used_len.append(len(u))
        if len(set(u)) != len(u):
            err["used has duplicates"] += 1
        if order != [w for w in u if w in set(order)] or not set(order) <= set(u):
            err["used order != grid first-appearance order"] += 1
        extra = [w for w in u if w not in set(order)]
        err["info: used words never visible at a stage end"] += len(extra)
        for a, b in zip(log, log[1:]):
            if b["used"][:len(a["used"])] != a["used"]:
                err["used not append-only"] += 1
        rw = [e["wheel"] for e in log]
        per_run.append(len(set(rw)))
        revisit += len(rw) - len(set(rw))
        for a, b in zip(log, log[1:]):
            kinds[b["kind"]] += 1
            if b["kind"] != "reset" and b["wheel"] in a["tabu"]:
                tabu_fb += 1
        resets += sum(e["kind"] == "reset" for e in log)
        wheels |= set(rw)
        w8 |= {x for x in rw if len(x) == 8}
        placed |= set(order)
        if json.dumps(t_ok, sort_keys=True) != json.dumps(log[p:], sort_keys=True):
            err["RESUME MISMATCH (minimal record)"] += 1
        if t_neg is not None:
            err["neg: resume without used, runs checked"] += 1
            err["neg: ... diverged"] += json.dumps(t_neg, sort_keys=True) != json.dumps(log[p:], sort_keys=True)
            # repeats against the true pre-resume history
            neg = log[:p] + t_neg
            c = collections.Counter()
            repeats(neg, c)
            err["neg: ... runs with a repeat"] += bool(c["REPEAT: word placed again in the run"])
    allr = [r[1] for r in res]
    ns = sum(map(len, allr))
    print(f"S2 bloomcheck_v4: {RUNS} x {STAGES}, SWAPS={SWAPS}, box {bloom.BOX}; growable keys {[len(G[k]) for k in range(4, 9)]}")
    print(f"stages {ns}; kinds {dict(sorted(kinds.items()))}; resets {resets}")
    print(f"digest (S1 formula) {hashlib.sha256(json.dumps(allr, sort_keys=True).encode()).hexdigest()[:12]}")
    print(f"variety: distinct wheels {len(wheels)}, distinct 8-wheels {len(w8)}, distinct placed words {len(placed)}; "
          f"per-run distinct wheels mean {sum(per_run) / len(per_run):.2f} (stages {STAGES}); wheel revisits in a run {revisit}; "
          f"tabu fallbacks {tabu_fb}")
    rs = [(seed, e["stage"], len(log[e["stage"] - 2]["used"])) for seed, log, *_ in res for e in log if e["kind"] == "reset"]
    print(f"resets (seed, stage, used size before): {rs}")
    bk = collections.Counter(min(e["stage"] // 50, 9) * 50 for _, log, *_ in res for e in log if e["kind"] == "reset")
    tr = sum(e["tried"] > 1 for _, log, *_ in res for e in log[1:])
    print(f"resets by stage bucket (50): {dict(sorted(bk.items()))}; stages with tried > 1: {tr}/{ns - len(res)}")
    used_len.sort()
    print(f"used length at stage {STAGES}: p50 {used_len[len(used_len) // 2]}, max {used_len[-1]}")
    print("checks:", dict(sorted(err.items())) or "none")
