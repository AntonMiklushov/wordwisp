#!/usr/bin/env python3
"""Merged level generator prototype (S1 + S2, phase 3). Stdlib only.

One search core (beam over placements; open and dense differ only in check()),
one metrics pass, one gate table, one fallback chain. Determinism: SplitMix64
only, no set iteration, every choice list is built in a fixed order, budgets
are operation counts. Run with python3 -I.
"""
import bisect, os, sys
from collections import Counter
from functools import lru_cache

HERE = os.path.dirname(os.path.abspath(__file__))
LEX_PATH = os.path.join(HERE, "..", "data", "lexicon-hybrid.tsv")
ALPHABET = "".join(chr(ord("а") + i) for i in range(32))
GEN_VERSION = 1
PRIMARY_ONLY = 127
MASK = (1 << 64) - 1
BOX = (9, 7)          # columns x rows; levels may be transposed to fit, Bloom may not


class Rng:  # SplitMix64; Kotlin: same constants, ULong arithmetic
    def __init__(self, seed):
        self.x = seed & MASK

    def next(self):
        self.x = (self.x + 0x9E3779B97F4A7C15) & MASK
        z = self.x
        z = ((z ^ (z >> 30)) * 0xBF58476D1CE4E5B9) & MASK
        z = ((z ^ (z >> 27)) * 0x94D049BB133111EB) & MASK
        return z ^ (z >> 31)

    def below(self, n):  # Kotlin: java.lang.Long.remainderUnsigned(next(), n)
        return self.next() % n

    def unit(self):  # 53-bit double in [0,1)
        return (self.next() >> 11) * (1.0 / (1 << 53))


def mix(*parts):
    """Hash a tuple of ints to a 64-bit seed (chained SplitMix64)."""
    h = 0x243F6A8885A308D3
    for p in parts:
        h = Rng(h ^ (p & MASK)).next()
    return h


# ------------------------------------------------------------------ tiers
# rank: frequency-rank cap for grid words; scowl: SCOWL size gate; scowl3:
# SCOWL gate for 3-letter grid words (keeps archaic glue such as ERE out);
# root_rank: cap for the root (most visible word); box: (columns, rows).
# Dense tiers with min_len 4 place 3-letter words only as incidental runs.
TIERS = {
    "easy":   dict(id=1, dense=False, box=BOX, wheel=(5, 6), n=(4, 7), min_len=3, rank=17000, scowl=35, scowl3=35,
                   root_rank=17000, s3=4, family=1, ndup=1, reveal=15, beam=8, moves=6, restarts=192,
                   budget=90_000, gate=dict(loops=-99, elbow=0.5, fullx=0)),
    "medium": dict(id=2, dense=False, box=BOX, wheel=(6, 6), n=(6, 9), min_len=3, rank=40000, scowl=35, scowl3=35,
                   root_rank=40000, s3=3, family=1, ndup=1, reveal=5, beam=8, moves=6, restarts=192,
                   budget=120_000, gate=dict(loops=-99, elbow=0.5, fullx=0)),
    "hard":   dict(id=3, dense=True, box=BOX, wheel=(7, 8), n=(8, 11), min_len=3, rank=40000, scowl=50, scowl3=35,
                   root_rank=32000, s3=3, family=2, ndup=1, reveal=0, beam=8, moves=6, restarts=192,
                   budget=450_000, gate=dict(loops=-99, blocks=1, fullx=2)),
    "expert": dict(id=4, dense=True, box=(10, 8), wheel=(8, 8), n=(10, 14), min_len=4, rank=85000, primary=True, scowl=50, scowl3=35,
                   root_rank=85000, s3=0, family=2, ndup=0, reveal=0, beam=8, moves=6, restarts=192,
                   budget=600_000, gate=dict(loops=-99, blocks=1, fullx=3)),
}
# ndup counts every inflection pair (plural pairs included), so there is no
# separate plural cap; Expert allows none.
# Hanging words are removed by strip_hangs before gating; the hang gate then
# only rejects a candidate whose root hangs (strip never drops the root).


# ------------------------------------------------------------------ integer log
def _thresholds():
    """LOG_TH[k-1] = smallest integer r with r**20 >= 10**k (exact integer test),
    k = 1..99. Kotlin hard-codes this table (golden/vectors.json)."""
    out, r = [], 1
    for k in range(1, 100):
        while r ** 20 < 10 ** k:
            r += 1
        out.append(r)
    return out


LOG_TH = _thresholds()


def log_rank(r):
    """floor(20 * log10(r)) for r >= 1, without floating point; 0 for r <= 1."""
    return bisect.bisect_right(LOG_TH, r)


# ------------------------------------------------------------------ lexicon
@lru_cache(maxsize=65_536)
def key(w):
    return "".join(sorted(w))


class Lexicon:
    def __init__(self, path=LEX_PATH):
        self.scowl, self.rank, self.primary_rank = {}, {}, {}
        self.by_key = {}        # sorted letters -> answer words (sorted)
        self.bonus_key = {}     # sorted letters -> listed bonus words (flag B)
        self.hidden = {}        # accepted and scored as bonus, never listed (flag H)
        self.grow = {}          # growable keys for Bloom (flag G)
        for ln in open(path, encoding="utf-8"):
            w, sc, _cnt, rk, fl = ln.rstrip("\n").split("\t")
            self.scowl[w] = int(sc)
            self.rank[w] = int(rk)
            if "A" in fl:
                delta = self.scowl[w]
                self.primary_rank[w] = self.rank[w] + (delta if delta < PRIMARY_ONLY else 0)
                if delta == PRIMARY_ONLY:
                    self.rank[w] = 0
                self.by_key.setdefault(key(w), []).append(w)
            if "B" in fl:
                self.bonus_key.setdefault(key(w), []).append(w)
            if "H" in fl:
                self.hidden[w] = 1
            if "G" in fl:
                self.grow[key(w)] = 1
        self.words = sorted(self.scowl)

    def classify(self, w, grid_words, wheel):
        """Trace result: GRID, BONUS (listed), HIDDEN (bonus, not listed), NONE."""
        if any(w.count(ch) > wheel.count(ch) for ch in w):
            return "NONE"
        if w in grid_words:
            return "GRID"
        if w in self.bonus_key.get(key(w), ()):
            return "BONUS"
        return "HIDDEN" if w in self.hidden else "NONE"

    def answer_rank(self, w, t):
        return (self.primary_rank if t.get("primary") else self.rank)[w]

    def ok(self, w, t, rank_cap=None):
        return 0 < self.answer_rank(w, t) <= (rank_cap or t["rank"])

    def spell(self, letters, min_len=3, idx=None):
        """Words spellable from the multiset `letters` (sub-multiset lookups)."""
        idx = self.by_key if idx is None else idx
        out = []
        for k in sub_keys(letters, min_len):
            out.extend(idx.get(k, ()))
        return out

    def inflected(self, w):
        A = self.rank
        return ((w.endswith("s") and (A.get(w[:-1], 0) > 0 or (w.endswith("es") and A.get(w[:-2], 0) > 0)
                                      or (w.endswith("ies") and A.get(w[:-3] + "y", 0) > 0)))
                or (w.endswith("ed") and (A.get(w[:-2], 0) > 0 or A.get(w[:-1], 0) > 0))
                or (w.endswith("ing") and (A.get(w[:-3], 0) > 0 or A.get(w[:-3] + "e", 0) > 0)))


def obvious(lex, t, w):
    cap = 12000 if len(w) >= 5 else 5000
    return len(w) >= t["min_len"] and lex.ok(w, t, cap)


def obvious_coverage(lex, t, lv):
    common = {w for w in lex.spell(lv["wheel"], t["min_len"]) if obvious(lex, t, w)}
    return sum(w in common for w, *_ in lv["words"]) / len(common) if common else 1.0


def effort(lex, lv):
    t = TIERS[lv["tier"]]
    def order(w):
        return (lex.answer_rank(w, t) or 1 << 24, w)
    rarest = {}
    automatic = {lv["words"][i][0] for i in lv["autoFound"]}
    # Noun-first effort counts the slots a player was told to look for.
    valid = lex.spell(lv["wheel"])
    listed = set(valid)
    for w, *_ in lv["words"]:
        if w in automatic:
            continue
        depth = order(w)
        rarest[len(w)] = max(rarest.get(len(w), depth), depth)
        if w not in listed:
            valid.append(w)
    return sum(w not in automatic and len(w) in rarest and order(w) <= rarest[len(w)] for w in valid)


def sub_keys(letters, min_len):
    s = key(letters)
    distinct = sorted(set(s))
    counts = [s.count(c) for c in distinct]
    out = []

    def rec(i, acc):
        if i == len(distinct):
            if len(acc) >= min_len:
                out.append(acc)
            return
        for k in range(counts[i] + 1):
            rec(i + 1, acc + distinct[i] * k)
    rec(0, "")
    return out


# ------------------------------------------------------------------ variety
SUFFIXES = ("s", "es", "ed", "d", "ing", "er", "r", "ers", "ly", "y")


@lru_cache(maxsize=65_536)
def near_dup(a, b):
    """Inflection or long shared prefix (TONE/TONED/TONING, STONE/STONY)."""
    s, l = (a, b) if len(a) <= len(b) else (b, a)
    if any(l == s + x for x in SUFFIXES) or l in (s + s[-1] + "ed", s + s[-1] + "ing", s + s[-1] + "er"):
        return True
    if s.endswith("e") and l == s[:-1] + "ing" or s.endswith("y") and l in (s[:-1] + "ies", s[:-1] + "ied"):
        return True
    p = 0
    while p < len(s) and s[p] == l[p]:
        p += 1
    return p >= max(4, len(s) - 1)


def caps_ok(words, w, t, base=0):
    """In-search variety constraints (re-checked by the gates as invariants).
    base = near-duplicate pairs already in the grid."""
    k = key(w)
    fam = nd = 0
    for x in words:
        fam += key(x) == k
        nd += near_dup(x, w)
    return fam < t["family"] and base + nd <= t["ndup"]


# ------------------------------------------------------------------ layout state
class State:
    __slots__ = ("cells", "words", "bbox", "nd", "n3")

    def copy(self):
        s = State()
        s.cells = dict(self.cells)
        s.words = list(self.words)
        s.bbox, s.nd, s.n3 = self.bbox, self.nd, self.n3
        return s


def new_state(root):
    s = State()
    s.cells, s.words, s.bbox, s.nd, s.n3 = {}, [], (0, 0, 0, len(root) - 1), 0, 0
    put(s, root, 0, 0, 0)
    return s


STEP = ((0, 1), (1, 0))  # d=0 horizontal, d=1 vertical


def put(s, w, r, c, d):
    dr, dc = STEP[d]
    for x, *_ in s.words:
        s.nd += near_dup(x, w)
    s.n3 += len(w) == 3
    s.words.append((w, r, c, d))
    for j in range(len(w)):
        p = (r + dr * j, c + dc * j)
        cell = s.cells.get(p)
        s.cells[p] = (w[j], (cell[1] if cell else 0) | (1 << d))
    r1, c1 = r + dr * (len(w) - 1), c + dc * (len(w) - 1)
    b = s.bbox
    s.bbox = (min(b[0], r), max(b[1], r1), min(b[2], c), max(b[3], c1))


def check(s, w, r, c, d, t, pool, used, ops):
    """Legal placement? Returns (crossings, incidental runs, bbox) or None.
    Shared rules: cells agree, both ends free, no same-direction overlap,
    no extension of an existing word, >=1 crossing, fits t["box"]
    (columns x rows; either orientation unless t["fixed"], as in Bloom,
    whose frozen cells are never transposed).
    open:  a new cell may not touch any cell side by side.
    dense: every new perpendicular run of 2+ letters must be an unused pool
           word; it is added as an incidental word."""
    ops[0] += 1
    dr, dc = STEP[d]
    n = len(w)
    cells = s.cells
    if (r - dr, c - dc) in cells or (r + dr * n, c + dc * n) in cells:
        return None
    b = s.bbox
    b = (min(b[0], r), max(b[1], r + dr * (n - 1)), min(b[2], c), max(b[3], c + dc * (n - 1)))
    h, wd = b[1] - b[0] + 1, b[3] - b[2] + 1
    bw, bh = t["box"]
    if (h > bh or wd > bw) if t.get("fixed") else (max(h, wd) > bw or min(h, wd) > bh):
        return None
    bit, pbit = 1 << d, 1 << (1 - d)
    pr, pc = dc, dr
    x = 0
    incid = []
    for j in range(n):
        p = (r + dr * j, c + dc * j)
        cell = cells.get(p)
        if cell is not None:
            if cell[0] != w[j] or cell[1] & bit:
                return None
            x += 1
            continue
        a, bq = (p[0] - pr, p[1] - pc), (p[0] + pr, p[1] + pc)
        if a not in cells and bq not in cells:
            continue
        if not t["dense"]:
            return None
        top = p
        while (top[0] - pr, top[1] - pc) in cells:
            top = (top[0] - pr, top[1] - pc)
        run, q = [], top
        while q == p or q in cells:
            if q != p:
                if cells[q][1] & pbit:
                    return None          # would extend an existing word
                run.append(cells[q][0])
            else:
                run.append(w[j])
            q = (q[0] + pr, q[1] + pc)
        ops[0] += len(run)
        rw = "".join(run)
        if len(rw) < 3 or rw not in pool or rw in used or rw == w or any(rw == i[0] for i in incid):
            return None
        incid.append((rw, top, len(run)))
    if x == 0 or x == n:
        return None
    return x, incid, b


# ------------------------------------------------------------------ metrics (one pass)
def word_cells(w, r, c, d):
    dr, dc = STEP[d]
    return [(r + dr * j, c + dc * j) for j in range(len(w))]


def metrics(words, lex, t=None):
    """All metrics from the word list only. Used by search, gates and oracles."""
    cells = {}
    for w, r, c, d in words:
        for j, p in enumerate(word_cells(w, r, c, d)):
            cells.setdefault(p, [w[j], 0])[1] |= 1 << d
    n = len(words)
    X = sum(1 for v in cells.values() if v[1] == 3)
    rs = [p[0] for p in cells]
    cs = [p[1] for p in cells]
    h, wd = max(rs) - min(rs) + 1, max(cs) - min(cs) + 1
    blocks = sum(1 for (r, c) in cells if (r + 1, c) in cells and (r, c + 1) in cells and (r + 1, c + 1) in cells)
    hang = leaves4 = fullx = elbows = s3 = 0
    ends = {}
    for w, r, c, d in words:
        wc = word_cells(w, r, c, d)
        idx = [j for j, p in enumerate(wc) if cells[p][1] == 3]
        ends[wc[0]] = ends.get(wc[0], 0) + 1
        ends[wc[-1]] = ends.get(wc[-1], 0) + 1
        if len(idx) == 1 and idx[0] in (0, len(w) - 1):
            hang += 1
        if len(idx) == 1 and len(w) >= 4:
            leaves4 += 1
        fullx += len(idx) == len(w)
        s3 += len(w) == 3 and len(idx) < 3
    elbows = sum(1 for p, v in cells.items() if v[1] == 3 and ends.get(p, 0) == 2)
    ws = [x[0] for x in words]
    fam = {}
    for w in ws:
        fam[key(w)] = fam.get(key(w), 0) + 1
    lens = [len(w) for w in ws]
    ranks = lex.primary_rank if t and t.get("primary") else lex.rank
    return dict(
        n=n, neff=n - fullx, cells=len(cells), W=max(h, wd), H=min(h, wd), X=X, blocks=blocks,
        loops=X - n + 1 - blocks, hang=hang, leaves4=leaves4, fullx=fullx,
        elbow=elbows / X if X else 1.0, fill=len(cells) / (h * wd), cpw=2 * X / n,
        s3=s3, mean_len=sum(lens) / n,
        family=max(fam.values()),
        ndup=sum(near_dup(ws[i], ws[j]) for i in range(n) for j in range(i + 1, n)),
        lrank=sum(log_rank(ranks[w]) for w in ws) / (20 * n),   # mean log10(rank) in 1/20 decades
    )


def strip_hangs(words, lex):
    """Drop hanging words (one crossing, at an end letter) until none is
    left. Safe in both modes: such a word has no other neighbour, so no run
    changes. The root is never dropped (the candidate then fails)."""
    words = list(words)
    while True:
        cnt = {}
        for w in words:
            for p in word_cells(*w):
                cnt[p] = cnt.get(p, 0) + 1
        drop = None
        for i, w in enumerate(words):
            idx = [j for j, p in enumerate(word_cells(*w)) if cnt[p] == 2]
            if i and len(idx) == 1 and idx[0] in (0, len(w[0]) - 1):
                drop = i
                break
        if drop is None:
            return words
        del words[drop]


def score(m):
    """One ranking formula, compared within a tier only."""
    return (3 * min(m["cpw"], 3) + 2 * min(m["loops"], 4) / 4 + 3 * m["fill"]
            + (m["mean_len"] - 3) - 3 * m["elbow"] - 1.5 * m["leaves4"] / m["n"])


GATES = ("n", "hang", "loops", "elbow", "blocks", "fullx", "s3", "family", "ndup")


def gate_fails(m, t, off=()):
    g = t["gate"]
    f = []
    if not (t["n"][0] <= m["neff"] <= t["n"][1]): f.append("n")
    if m["hang"]: f.append("hang")      # only the root can still hang after strip_hangs
    if m["loops"] < g["loops"]: f.append("loops")
    if "elbow" in g and m["elbow"] > g["elbow"] + 1e-9: f.append("elbow")
    if "blocks" in g and m["blocks"] < g["blocks"]: f.append("blocks")
    if m["fullx"] > g["fullx"]: f.append("fullx")
    if m["s3"] > t["s3"]: f.append("s3")
    if m["family"] > t["family"]: f.append("family")
    if m["ndup"] > t["ndup"]: f.append("ndup")
    return [x for x in f if x not in off]


# ------------------------------------------------------------------ search core
def search(lex, t, root, rng, ops, off=(), start=None, must=None, target=None, cover_common=False):
    """Beam over placements with restarts. Returns the best gated candidate as
    (score, metrics, words) or None, plus a log of gate-failure vectors.
    Bloom passes its frozen grid as `start` (root = the wheel letters) and
    the new letter as `must`: the first added word contains it, and so must
    a word that survives strip_hangs."""
    min_len = t["min_len"]
    start = start or new_state(root)
    n0, first = len(start.words), start.words[0][0]
    max_words = t.get("max_words", t["n"][1] + t["gate"]["fullx"])
    glue = t["dense"] and min_len > 3
    ban = t.get("ban", ())               # Bloom: words dissolved in this stage
    cands = [w for w in lex.spell(root, 3) if lex.ok(w, t) and w != first and w not in ban]
    common = {w: 2 if len(w) >= 5 else 1 for w in [first] + cands
              if cover_common and obvious(lex, t, w)}
    longs = [w for w in common if len(w) >= 5]
    if (3 * max_words < 2 * len(common)
            or any(sum(key(w) == key(x) for x in longs) > t["family"] for w in longs)
            or sum(near_dup(w, x) for i, w in enumerate(longs) for x in longs[:i]) > t["ndup"]):
        return None, []
    pool = {w: 1 for w in cands}
    infl = {w: lex.inflected(w) for w in cands}
    rank_weight = t.get("rank_weight", 0.015)
    best, log = None, []
    for _restart in range(t["restarts"]):
        if ops[0] >= t["budget"]:
            break
        pref = {w: (len(w) - 2) - rank_weight * log_rank(lex.answer_rank(w, t)) + 1.5 * rng.unit() + 3 * common.get(w, 0) - 1.0 * infl[w] for w in cands}
        order = sorted(cands, key=lambda w: (-pref[w], w))
        beam = [start.copy()]
        seen = {}
        while beam and ops[0] < t["budget"]:
            children = []
            for st in beam:
                if len(st.words) >= max_words:
                    continue
                used = {x[0]: 1 for x in st.words}
                placed = [x[0] for x in st.words]
                byl = {}
                for p, cell in st.cells.items():
                    if cell[1] != 3:
                        byl.setdefault(cell[0], []).append((p, 1 if cell[1] == 1 else 0))
                moves = []
                for w in order:
                    ops[0] += len(placed)          # caps_ok pair scan
                    if (w in used or (glue and len(w) < min_len) or (must and len(placed) == n0 and must not in w)
                            or not caps_ok(placed, w, t, st.nd)):
                        continue
                    if len(w) == 3 and st.n3 >= t["s3"]:
                        continue
                    ops[0] += 1
                    tried = {}
                    for j, ch in enumerate(w):
                        for p, d in byl.get(ch, ()):
                            r0, c0 = (p[0] - j, p[1]) if d == 1 else (p[0], p[1] - j)
                            if (r0, c0, d) in tried:
                                continue
                            tried[(r0, c0, d)] = 1
                            res = check(st, w, r0, c0, d, t, pool, used, ops)
                            if res is None:
                                continue
                            x, incid, bb = res
                            if incid:
                                tmp = st.copy()
                                put(tmp, w, r0, c0, d)
                                ok = True
                                for rw, top, _ in incid:
                                    ok = ok and caps_ok([x[0] for x in tmp.words], rw, t, tmp.nd)
                                    put(tmp, rw, top[0], top[1], 1 - d)
                                if not ok:
                                    continue
                            xs = x + sum(L - 1 for _, _, L in incid)
                            grow = (bb[1] - bb[0] + bb[3] - bb[2]) - (st.bbox[1] - st.bbox[0] + st.bbox[3] - st.bbox[2])
                            hang = x == 1 and not incid and (st.cells.get((r0, c0)) or st.cells.get(
                                (r0 + STEP[d][0] * (len(w) - 1), c0 + STEP[d][1] * (len(w) - 1))))
                            hval = 8 * (xs - 1) + t.get("lenw", 1.5) * len(w) + pref[w] - t.get("grow", 0.6) * grow - 3 * bool(hang)
                            moves.append((hval + 2 * rng.unit(), w, r0, c0, d, incid, bb))
                    if ops[0] >= t["budget"]:
                        break
                moves.sort(key=lambda m: (-m[0], m[1], m[2], m[3], m[4]))
                if t["beam"] == 1 and moves:
                    u = rng.unit()
                    k = min(0 if u < 0.6 else 1 if u < 0.85 else 2, len(moves) - 1)
                    moves = [moves[k]]
                for hval, w, r0, c0, d, incid, bb in moves[: t["moves"]]:
                    ch = st.copy()
                    put(ch, w, r0, c0, d)
                    n3 = ch.n3
                    for rw, top, _ in incid:
                        put(ch, rw, top[0], top[1], 1 - d)
                    ch.n3, ch.bbox = n3, bb
                    children.append(ch)
            nxt = []
            for ch in children:
                k = tuple(sorted((x[1] - ch.bbox[0], x[2] - ch.bbox[2], x[3], x[0]) for x in ch.words))
                if k in seen:
                    continue
                seen[k] = 1
                ops[0] += 2 * len(ch.words)        # metrics pass (+ strip/metrics on the stripped copy)
                m = metrics(ch.words, lex, t)
                sc = score(m)
                ws, mm = (strip_hangs(ch.words, lex), None) if m["hang"] and "strip" not in off else (ch.words, m)
                mm = mm or metrics(ws, lex, t)
                if (len(ws) - n0 >= t.get("min_new", 1) and mm["neff"] >= t["n"][0] and ws[0][0] == first
                        and (not must or any(must in x[0] for x in ws[n0:]))):
                    fails = gate_fails(mm, t, off)
                    log.append((mm["neff"], fails))
                    neff = mm["neff"]
                    coverage = sum(w in common for w, *_ in ws)
                    sc2 = score(mm) + 1.5 * coverage + (neff if target is None else -1.75 * abs(neff - target))
                    if (not fails and (best is None or sc2 > best[0]) and 3 * coverage >= 2 * len(common)
                            and sum(common.get(w, 0) == 2 for w, *_ in ws) == len(longs)):
                        best = (sc2, mm, list(ws))
                nxt.append((sc + sum(common.get(w, 0) for w, *_ in ch.words) + 0.5 * m["n"] + 0.5 * rng.unit(), k, ch))
            nxt.sort(key=lambda z: (-z[0], z[1]))
            beam = [z[2] for z in nxt[: t["beam"]]]
    return best, log


# ------------------------------------------------------------------ roots, endless, fallback
_ROOTS = {}


def wheel_ok(w):
    return "ъ" not in w and all(w.count(ch) <= 1 for ch in "ьый")


def roots(lex, tier):
    """Root list of a tier: answer words of a wheel length within the root
    cap and at most one per anagram class. Build time."""
    if tier in _ROOTS:
        return _ROOTS[tier]
    t = TIERS[tier]
    out = []
    seen = {}
    for w in lex.words:
        if (t["wheel"][0] <= len(w) <= t["wheel"][1] and key(w) in lex.by_key
                and wheel_ok(w) and w in lex.by_key[key(w)] and lex.ok(w, t, t["root_rank"]) and key(w) not in seen
                and len({key(x): 1 for x in lex.spell(w, t["min_len"]) if lex.ok(x, t)}) >= t["n"][0]):
            seen[key(w)] = 1
            out.append(w)
    _ROOTS[tier] = out
    return out


def perm_index(n, i, salt):
    """i-th element of a seeded permutation of range(n) without building it:
    a 4-round Feistel network on the next power of two, cycle-walked."""
    bits = max(2, (n - 1).bit_length() + (n - 1).bit_length() % 2)
    half = bits // 2
    m = (1 << half) - 1
    x = i
    while True:
        a, b = x >> half, x & m
        for rd in range(4):
            a, b = b, a ^ (mix(salt, rd, b) & m)
        x = (a << half) | b
        if x < n:
            return x


def build_level(lex, t, tier, root, words, m, sc, rng, step):
    """Normalize (shift, transpose to W >= H), add wheel order, reveals, D."""
    r0 = min(min(r for _, r, _, _ in words), 99)
    c0 = min(c for _, _, c, _ in words)
    words = [(w, r - r0, c - c0, d) for w, r, c, d in words]
    h = max(r + (len(w) - 1) * d for w, r, c, d in words) + 1
    wd = max(c + (len(w) - 1) * (1 - d) for w, r, c, d in words) + 1
    if h > wd:
        words = [(w, c, r, 1 - d) for w, r, c, d in words]
        h, wd = wd, h
    grid = [["." for _ in range(wd)] for _ in range(h)]
    for w, r, c, d in words:
        for j, (rr, cc) in enumerate(word_cells(w, r, c, d)):
            grid[rr][cc] = w[j]
    wheel = list(root)
    for i in range(len(wheel) - 1, 0, -1):
        j = rng.below(i + 1)
        wheel[i], wheel[j] = wheel[j], wheel[i]
    counts = Counter(p for w in words for p in word_cells(*w))
    cross = sorted(p for p, n in counts.items() if n == 2)
    auto = [i for i, w in enumerate(words) if all(counts[p] == 2 for p in word_cells(*w))]
    nrev = (t["reveal"] * m["cells"] + 50) // 100
    reveal = []
    while len(reveal) < nrev and cross:
        reveal.append(cross.pop(rng.below(len(cross))))
    lv = dict(tier=tier, root=root, wheel="".join(wheel), words=words, grid=["".join(r) for r in grid],
              reveal=reveal, autoFound=auto, metrics=m, score=sc, step=step)
    return dict(lv, difficulty=effort(lex, lv))


def generate(lex, tier, root, seed, off=(), target=None):
    """One attempt: fixed root, seeded search. None if no gated candidate."""
    t = dict(TIERS[tier], **{g: 99 for g in off if g in ("family", "ndup", "s3")})
    rng = Rng(mix(GEN_VERSION, t["id"], seed, sum(ord(ch) << (5 * i) for i, ch in enumerate(root))))
    ops = [0]
    best, log = search(lex, t, root, rng, ops, off, target=target, cover_common=True)
    if best is None:
        return None, ops[0], log
    sc, m, words = best
    return build_level(lex, t, tier, root, words, m, sc, rng, 0), ops[0], log


PROBE_SEED = 0


RETRY_SEEDS = 2       # derived seeds tried before the certified probe seed


def viable(tier):
    p = os.path.join(os.path.dirname(LEX_PATH), f"viable_{tier}.txt")
    with open(p, encoding="utf-8") as roots_file:
        return [ln.strip() for ln in roots_file if ln.strip()]


def endless(lex, tier, index, rl=None, off=()):
    """Endless level `index` of a tier. Each ramp phase permutes its own
    fifth of the effort-ordered certified list and rotates it each cycle.
    Fallback chain: seed index+1, then RETRY_SEEDS derived seeds,
    then PROBE_SEED, which the build certified for this root and therefore
    always passes. A failure there means a broken build: it raises."""
    rl = rl if rl is not None else viable(tier)
    onboarding = index < min(10, len(rl))
    phase = min(index // 2, 2) if onboarding else index % 5
    phase_size = len(rl) // 5
    cycle = index // len(rl)
    def root_index(i):
        p = i % 5
        slot = (i // 5 % phase_size + cycle) % phase_size
        return p * phase_size + perm_index(phase_size, slot, mix(TIERS[tier]["id"], p))
    j = index if onboarding else root_index(index)
    # Reassign the early slots' displaced roots to keep the first cycle a permutation.
    while not onboarding and cycle == 0 and j < 10:
        j = root_index(j)
    root = rl[j]
    lo, hi = TIERS[tier]["n"]
    target = lo + (hi - lo) * (phase / 4.0)
    if onboarding:
        probe = seeded_level(lex, tier, root, index, off, probe=True)
        if index == 0:
            return probe
        ramped = seeded_level(lex, tier, root, index, off, target, probe=True)
        best = ramped if (ramped["difficulty"] <= probe["difficulty"]
                          and obvious_coverage(lex, TIERS[tier], ramped) == 1.0) else probe
        return dict(best, ops=probe["ops"] + ramped["ops"])
    return seeded_level(lex, tier, root, index, off, target)


DAILY_SALT = 0x4441494C59


WEEKDAYS = ("easy", "easy", "medium", "medium", "hard", "hard", "expert")
DAILY_MIN_GAP = 60


def daily_schedule(rl, previous=(), end=3650):
    priority = sorted(rl, key=lambda t: len(rl[t]) - WEEKDAYS.count(t) * end // 7)
    owner = {}
    for t in priority:
        for w in rl[t]:
            owner.setdefault(key(w), t)
    order = {}
    for t, roots in rl.items():
        salt = mix(TIERS[t]["id"], 0, DAILY_SALT)
        shuffled = [roots[perm_index(len(roots), i, salt)] for i in range(len(roots))]
        order[t] = [(w, key(w)) for w in shuffled]
    last = {key(w): i for i, w in enumerate(previous)}
    roots = []
    for day in range(len(previous), end):
        t = WEEKDAYS[day % 7]
        # Pair ordering can move either occurrence by one day.
        w, k = min(((w, k) for w, k in order[t] if k not in last or day - last[k] >= DAILY_MIN_GAP + 2),
                   key=lambda wk: (last.get(wk[1], -1), owner[wk[1]] != t))
        roots.append(w)
        last[k] = day
    return roots


def daily_draw(lex, day, root):
    weekday = day % 7
    tier = WEEKDAYS[weekday]
    index = day // 7 if weekday == 6 else 2 * (day // 7) + weekday % 2
    return seeded_level(lex, tier, root, mix(DAILY_SALT, index) & 0x7FFFFFFF)


def daily(lex, day, schedule=None):
    if schedule is None:
        schedule = daily_schedule({t: viable(t) for t in TIERS})
    first = day - day % 7 % 2
    end = first + (1 if first % 7 == 6 else 2)
    draws = [daily_draw(lex, i, schedule[i]) for i in range(first, min(end, len(schedule)))]
    return sorted(draws, key=lambda lv: lv["difficulty"])[day - first]


def seeded_level(lex, tier, root, index, off=(), target=None, probe=False):
    seeds = [PROBE_SEED] if probe else (
        [index + 1] + [mix(index, k) & 0x7FFFFFFF for k in range(1, RETRY_SEEDS + 1)] + [PROBE_SEED])
    total = 0
    for step, sd in enumerate(seeds):
        lv, ops, _ = generate(lex, tier, root, sd, off, target=target)
        total += ops
        if lv is not None:
            return dict(lv, step=step, ops=total, index=index, seed=sd)
    raise RuntimeError(f"certified root {root} failed its probe: stale certified list")


if __name__ == "__main__":
    lex = Lexicon()
    tier = sys.argv[1]
    for i in range(int(sys.argv[2]) if len(sys.argv) > 2 else 3):
        rl = roots(lex, tier)
        root = rl[perm_index(len(rl), i, mix(TIERS[tier]["id"], 0))]
        lv, ops, log = generate(lex, tier, root, i + 1)
        print(i, root, ops, "FAIL" if lv is None else "", len(log))
        if lv:
            print("\n".join("  " + " ".join(r) for r in lv["grid"]))
            print("  ", [w[0] for w in lv["words"]], {k: round(v, 2) for k, v in lv["metrics"].items()})
