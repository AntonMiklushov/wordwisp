#!/usr/bin/env python3
"""Independent stage checks of S1's v2 Bloom (bloom.py imported read-only; no
files written). usage: python3 -I bloomcheck_v2.py RUNS STAGES [PROTO_DIR]
Checks every stage with its own code (not oracle.py / check_stage):
runs = words, connected, rows <= BOX rows and cols <= BOX cols on raw
coordinates, no hanging word, every word an answer, new words within the
stage caps and spellable, wheel transition matches the stage kind, wheel is
a growable key, tabu, frozen cells, duplicates, family/near-dup caps,
3-letter SCOWL, new letter really needed. Prints S1's digest formula too."""
import collections, hashlib, json, os, sys
HERE = os.path.dirname(os.path.abspath(__file__))
FP = sys.argv[3] if len(sys.argv) > 3 else os.path.join(HERE, "..", "..", "final-proto")
sys.path.insert(0, FP)
import gen, bloom
from multiprocessing import Pool
LEX = gen.Lexicon()
G = bloom.grow_keys(LEX)


def cells_of(words):
    c = {}
    for w, r, cc, d in words:
        for j in range(len(w)):
            p = (r + j * d, cc + j * (1 - d))
            assert c.get(p, w[j]) == w[j]
            c[p] = w[j]
    return c


def runs(c):
    out = []
    for d in (0, 1):
        for p in c:
            q = (p[0] - d, p[1] - (1 - d))
            if q in c:
                continue
            s, x = "", p
            while x in c:
                s += c[x]
                x = (x[0] + d, x[1] + (1 - d))
            if len(s) >= 2:
                out.append((s, p[0], p[1], d))
    return sorted(out)


def fits(sub, big):
    return all(sub.count(ch) <= big.count(ch) for ch in sub)


def check(prev, e, err):
    ws = [tuple(x) for x in e["words"]]
    c = cells_of(ws)
    if runs(c) != sorted(ws): err["runs"] += 1
    rs, cs = [p[0] for p in c], [p[1] for p in c]
    if max(rs) - min(rs) + 1 > bloom.BOX[1] or max(cs) - min(cs) + 1 > bloom.BOX[0]: err["box"] += 1
    start = min(c); seen = {start}; st = [start]
    while st:
        r, k = st.pop()
        for q in ((r + 1, k), (r - 1, k), (r, k + 1), (r, k - 1)):
            if q in c and q not in seen: seen.add(q); st.append(q)
    if len(seen) != len(c): err["disconnected"] += 1
    cnt = collections.Counter(p for w, r, k, d in ws for p in [(r + j * d, k + j * (1 - d)) for j in range(len(w))])
    for w, r, k, d in ws:
        idx = [j for j in range(len(w)) if cnt[(r + j * d, k + j * (1 - d))] == 2]
        if len(idx) == 1 and idx[0] in (0, len(w) - 1): err["hanging"] += 1
        if w not in LEX.by_key.get(gen.key(w), ()): err["not an answer"] += 1
        if w in LEX.hidden: err["hidden word placed"] += 1
    names = [x[0] for x in ws]
    if len(set(names)) != len(names): err["duplicate word"] += 1
    if max(collections.Counter(gen.key(x) for x in names).values()) > 2: err["family > 2"] += 1
    if any(gen.near_dup(a, b) for i, a in enumerate(names) for b in names[i + 1:]): err["near-dup pair"] += 1
    wheel = e["wheel"]
    if wheel not in G[len(wheel)]: err["wheel not growable"] += 1
    if not LEX.by_key.get(wheel): err["wheel not a word"] += 1
    k = len(wheel)
    for w in e["added"]:
        if not fits(w, wheel): err["new word unspellable"] += 1
        if LEX.rank[w] > bloom.CAP[k] or LEX.scowl[w] > (35 if len(w) == 3 else 50): err["new word over cap"] += 1
    if len(e["added"]) > (max(bloom.ADD) if isinstance(bloom.ADD, tuple) else bloom.ADD) + (1 if e["kind"] in ("start", "reset") else 0): err["too many new words"] += 1
    if prev is None:
        return
    pw = prev["wheel"]
    plus = collections.Counter(wheel) - collections.Counter(pw)
    minus = collections.Counter(pw) - collections.Counter(wheel)
    want = {"grow": (1, 0), "dissolve": (1, 0), "bridge": (2, 1), "swap": (1, 1), "swap8": (1, 1)}.get(e["kind"])
    if want and (sum(plus.values()), sum(minus.values())) != want: err["wheel step != kind"] += 1
    if e["kind"] != "reset" and wheel in prev["tabu"] and wheel != pw:
        err["tabu wheel reused (allowed only if list empty)"] += 1
    old, new = {tuple(x) for x in prev["words"]}, set(ws)
    kept = {x for x in old if x[0] not in e["dissolved"]}
    back = set(e["added"]) & set(e["dissolved"])
    if back:
        err["dissolved word re-added in the same stage"] += 1
        err["  ... at the same cells"] += any(x in old and x in new for x in ws if x[0] in back)
    if e["kind"] != "reset" and (not kept <= new or not {x[0] for x in new - old} <= set(e["added"])):
        err["frozen"] += 1
    names_new = {x[0] for x in new}
    if not set(e["added"]) <= names_new: err["added word missing from grid"] += 1
    if any(w in names_new for w in e["dissolved"] if w not in back): err["dissolved word still in grid"] += 1
    if e["kind"] in ("grow", "bridge", "swap") and e["dissolved"]: err["dissolve outside dissolve/swap8"] += 1
    if e["kind"] != "reset" and e["added"] and not any(not fits(w, pw) for w in e["added"]):
        err["info: no new word needs the new letter"] += 1
    if e["kind"] != "reset" and not any(ch in w for w in e["added"] for ch in plus):
        err["info: new letter in no new word"] += 1
    for w in e["added"]:
        if w == wheel or gen.key(w) == wheel:
            err["info: wheel word placed"] += 1
        if w == gen.key(w):
            err["info: added word equal to its own key"] += 1


def one(seed):
    return bloom.run(LEX, G, seed, STAGES)


if __name__ == "__main__":
    RUNS, STAGES = int(sys.argv[1]), int(sys.argv[2])
    with Pool(16) as p:
        allr = p.map(one, range(RUNS), chunksize=2)
    err = collections.Counter()
    for log in allr:
        prev = None
        for e in log:
            check(prev, e, err)
            prev = e
    growth = [(len(a["wheel"]), b["kind"]) for l in allr for a, b in zip(l, l[1:]) if len(a["wheel"]) < 8]
    brk = collections.Counter(kk for _, kk in growth if kk != "grow")
    print(f"proto {os.path.basename(os.path.abspath(FP))} box {bloom.BOX} {RUNS}x{STAGES}: stages {sum(map(len, allr))}; "
          f"growth stages {len(growth)}; not old+1 {sum(brk.values())} ({100 * sum(brk.values()) / max(1, len(growth)):.1f}%) {dict(brk)}")
    print("S1 digest formula:", hashlib.sha256(json.dumps(allr, sort_keys=True).encode()).hexdigest()[:12])
    print("word-keys of growable length that are answer words:", sum(1 for kk in LEX.by_key if 4 <= len(kk) <= 8
          and kk in G[len(kk)] and kk in LEX.by_key[kk]))
    print("violations/info:", dict(sorted(err.items())) or "none")
