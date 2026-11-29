#!/usr/bin/env python3
"""S1 level generator prototype (stdlib only, deterministic from a seed).

Pipeline: pick a rich wheel -> candidate pool -> beam search that chooses words
*while* laying them out, preferring multi-crossing placements -> score every
complete layout -> keep the best one that passes the tier gates.

Determinism rules: SplitMix64 only; never iterate a set or a dict built from a
set; every list that feeds a choice is sorted or built in a fixed order.
"""
import os, sys, time
from collections import Counter

HERE = os.path.dirname(os.path.abspath(__file__))
MASK = (1 << 64) - 1
SIZE_IDX = {10: 0, 20: 1, 35: 2, 40: 3, 50: 4, 55: 5, 60: 6, 70: 7}
GEN_VERSION = "s1-proto-1"


class SplitMix64:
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

    def unit(self):  # [0,1) with 53 bits, identical in Kotlin
        return (self.next() >> 11) * (1.0 / (1 << 53))


# ---------------------------------------------------------------- tiers
# box = max grid side (cells), see box_for and DESIGN.md.
TIERS = {
    "easy":   dict(name="easy", id=1, wheel=(5, 5), n=(5, 7),   min_len=3, cap=20, root_cap=20,
                   s3max=0.50, plural=1, ndup=2, reveal=0.15,
                   gate=dict(cyc=1, hang=0, X2=0.50, leaves4=1, tail=1, F=0.45)),
    "medium": dict(name="medium", id=2, wheel=(5, 6), n=(6, 9),   min_len=3, cap=35, root_cap=20,
                   s3max=0.40, plural=1, ndup=2, reveal=0.05,
                   gate=dict(cyc=2, hang=0, X2=0.60, leaves4=1, tail=1, F=0.45)),
    "hard":   dict(name="hard", id=3, wheel=(6, 7), n=(8, 11),  min_len=3, cap=40, root_cap=35,
                   s3max=0.30, plural=1, ndup=2, reveal=0.0,
                   gate=dict(cyc=3, hang=0, X2=0.60, leaves4=1, tail=1, F=0.42)),
    "expert": dict(name="expert", id=4, wheel=(7, 8), n=(10, 14), min_len=4, cap=50, root_cap=35,
                   s3max=0.00, plural=0, ndup=1, reveal=0.0,
                   gate=dict(cyc=4, hang=0, X2=0.60, leaves4=1, tail=1, F=0.40)),
}
# Wheel richness floor R_min per (tier, wheel length) = median R of that root
# list, measured by sampling ~300 roots per key (see DESIGN.md).
R_MIN = {("easy", 4): 3, ("easy", 5): 8, ("medium", 5): 11, ("medium", 6): 23,
         ("hard", 6): 23, ("hard", 7): 48, ("expert", 7): 43, ("expert", 8): 76}
SEARCH = dict(roots_sampled=8, pool_max=60, beam=10, moves_per_state=6, restarts=2, attempts=6)


def box_for(wheel_len):
    # 4->5, 5->6, 6->7, then 9 (screen max). 7-letter wheels at box 8 passed
    # 2/19 in a 40-seed run; at box 9, 30/40.
    return wheel_len + 1 if wheel_len <= 6 else 9


# ---------------------------------------------------------------- data
class Lexicon:
    def __init__(self, data_dir):
        self.size = {}
        for line in open(os.path.join(data_dir, "answers.tsv")):
            w, s = line.split()
            self.size[w] = int(s)
        self.answers = sorted(self.size)
        self.bonus_list = [l.strip() for l in open(os.path.join(data_dir, "bonus.txt")) if l.strip()]
        self.bonus = set(self.bonus_list)
        self.mask = {}
        for w in self.answers + self.bonus_list:
            if w not in self.mask:
                m = 0
                for ch in w:
                    m |= 1 << (ord(ch) - 97)
                self.mask[w] = m
        self.rich_cache = {}

    def spellable(self, words, wheel):
        wm = 0
        for ch in wheel:
            wm |= 1 << (ord(ch) - 97)
        wc = Counter(wheel)
        out = []
        for w in words:
            if self.mask[w] & ~wm == 0 and len(w) <= len(wheel):
                c = Counter(w)
                if all(c[k] <= wc[k] for k in c):
                    out.append(w)
        return out


def sig(w):
    return "".join(sorted(w))


def common_prefix(a, b):
    k = 0
    while k < len(a) and k < len(b) and a[k] == b[k]:
        k += 1
    return k


def is_near_dup(a, b):
    """Sameness pair: shared prefix >= max(3, shorter-1) (TONE/TONES, STONE/STONY)
    or the same letters (STONE/NOTES)."""
    return common_prefix(a, b) >= max(3, min(len(a), len(b)) - 1) or sig(a) == sig(b)


def is_inflected(w, words):
    """w = stem + s/es/ies/ed/ing with the stem itself a word (NOTES, TARPS, LUCKING)."""
    if len(w) >= 4 and w.endswith("s") and (w[:-1] in words or (w.endswith("es") and w[:-2] in words)
                                            or (w.endswith("ies") and w[:-3] + "y" in words)):
        return True
    if len(w) >= 5 and w.endswith("ed") and (w[:-2] in words or w[:-1] in words):
        return True
    if len(w) >= 6 and w.endswith("ing") and (w[:-3] in words or w[:-3] + "e" in words):
        return True
    return False


def is_plural(a, b):
    if len(a) > len(b):
        a, b = b, a
    return b == a + "s" or b == a + "es" or (a.endswith("y") and b == a[:-1] + "ies")


# ---------------------------------------------------------------- wheel
def richness(lex, root, tier):
    """Candidate stats for the wheel spelled by root (cached by signature)."""
    key = (sig(root), tier["cap"], tier["min_len"])
    if key in lex.rich_cache:
        return lex.rich_cache[key]
    pool = [w for w in lex.spellable(lex.answers, root)
            if lex.size[w] <= tier["cap"] and len(w) >= tier["min_len"]]
    classes = {}
    for w in pool:
        classes.setdefault(sig(w), len(w))
    # R = sum over distinct anagram classes of (len - 2): rewards many
    # *different* letter combinations, longer ones more.
    R = sum(v - 2 for v in classes.values())
    res = (pool, len(classes), R)
    lex.rich_cache[key] = res
    return res


def pick_wheel(lex, tier, rng, wheel_len, roots_by_len):
    roots = roots_by_len.get((tier["name"], wheel_len)) or roots_by_len[(tier["root_cap"], tier["min_len"], wheel_len)]
    # First sampled root at or above the richness floor; taking the max of
    # several samples instead made a few rich wheels repeat (STONE 15x/500).
    rmin = R_MIN[(tier["name"], wheel_len)]
    best = None
    for _ in range(SEARCH["roots_sampled"]):
        root = roots[rng.below(len(roots))]
        pool, ncls, R = richness(lex, root, tier)
        if R >= rmin:
            return (root, pool, ncls, R)
        if best is None or R > best[3]:
            best = (root, pool, ncls, R)
    return best


def build_roots(lex):
    out = {}
    for t in TIERS.values():
        for L in range(t["wheel"][0], t["wheel"][1] + 1):
            k = (t["root_cap"], t["min_len"], L)
            if k in out:
                continue
            seen = set()
            lst = []
            for w in lex.answers:  # sorted
                if len(w) == L and lex.size[w] <= t["root_cap"] and sig(w) not in seen:
                    seen.add(sig(w))
                    lst.append(w)
            out[k] = lst
    return out


# ---------------------------------------------------------------- layout state
class State:
    __slots__ = ("cells", "words", "used", "bbox", "sigc", "plural", "ndup", "infl", "byletter")

    def copy(self):
        s = State()
        s.cells = dict(self.cells)
        s.words = list(self.words)
        s.used = set(self.used)
        s.bbox = self.bbox
        s.sigc = dict(self.sigc)
        s.plural = self.plural
        s.ndup = self.ndup
        s.infl = self.infl
        s.byletter = {k: list(v) for k, v in self.byletter.items()}
        return s

    def rows(self):
        r0, r1, c0, c1 = self.bbox
        out = []
        for r in range(r0, r1 + 1):
            out.append("".join(self.cells[(r, c)][0] if (r, c) in self.cells else "." for c in range(c0, c1 + 1)))
        return out

    def key(self):
        return "/".join(self.rows())


DIRS = {"H": (0, 1), "V": (1, 0)}


def check(st, w, r0, c0, d, box, poolset, min_len, counter):
    """Return (overlaps, incidental_runs, new_bbox) or None. Implements:
    cells agree; ends free; no overlap with a same-direction word; every new
    perpendicular run of >=2 is an unused pool word (incidental word)."""
    counter[0] += 1
    dr, dc = DIRS[d]
    n = len(w)
    cells = st.cells
    if (r0 - dr, c0 - dc) in cells or (r0 + dr * n, c0 + dc * n) in cells:
        return None
    br0, br1, bc0, bc1 = st.bbox
    br0 = min(br0, r0); bc0 = min(bc0, c0)
    br1 = max(br1, r0 + dr * (n - 1)); bc1 = max(bc1, c0 + dc * (n - 1))
    if br1 - br0 + 1 > box or bc1 - bc0 + 1 > box:
        return None
    slot = 1 if d == "H" else 2  # index of this direction's word id in cell tuple
    pslot = 3 - slot
    pr, pc = dc, dr  # perpendicular step
    overlaps = 0
    incid = []
    for j in range(n):
        p = (r0 + dr * j, c0 + dc * j)
        cell = cells.get(p)
        if cell is not None:
            if cell[0] != w[j] or cell[slot] >= 0:
                return None
            overlaps += 1
            continue
        a = (p[0] - pr, p[1] - pc)
        b = (p[0] + pr, p[1] + pc)
        if a in cells or b in cells:
            # build perpendicular run through p
            top = p
            while (top[0] - pr, top[1] - pc) in cells:
                top = (top[0] - pr, top[1] - pc)
            s = []
            q = top
            while q == p or q in cells:
                if q == p:
                    s.append(w[j])
                else:
                    if cells[q][pslot] >= 0:
                        return None  # would extend an existing perpendicular word
                    s.append(cells[q][0])
                q = (q[0] + pr, q[1] + pc)
            run = "".join(s)
            if len(run) < min_len or run not in poolset or run in st.used or run == w:
                return None
            if any(run == x[0] for x in incid):
                return None
            incid.append((run, top, len(s)))
    if overlaps == 0 or overlaps == n:
        return None
    return overlaps, incid, (br0, br1, bc0, bc1)


def apply(st, w, r0, c0, d, incid, bbox):
    s = st.copy()
    s.bbox = bbox
    _add_word(s, w, r0, c0, d)
    pd = "V" if d == "H" else "H"
    for run, top, _ in incid:
        _add_word(s, run, top[0], top[1], pd)
    return s


def _add_word(s, w, r0, c0, d):
    dr, dc = DIRS[d]
    wi = len(s.words)
    for x, *_ in s.words:
        if is_plural(x, w):
            s.plural += 1
        if is_near_dup(x, w):
            s.ndup += 1
    if w in INFL:
        s.infl += 1
    s.words.append((w, r0, c0, d))
    s.used.add(w)
    g = sig(w)
    s.sigc[g] = s.sigc.get(g, 0) + 1
    for j in range(len(w)):
        p = (r0 + dr * j, c0 + dc * j)
        old = s.cells.get(p)
        if old is None:
            s.cells[p] = (w[j], wi, -1) if d == "H" else (w[j], -1, wi)
            s.byletter.setdefault(w[j], []).append(p)
        else:
            s.cells[p] = (old[0], wi, old[2]) if d == "H" else (old[0], old[1], wi)


INFL = set()  # inflected words of the current pool, set per level (single-threaded proto)


def caps_ok(st, w, tier):
    if st.sigc.get(sig(w), 0) >= 2:
        return False
    if w in INFL and st.infl + 1 > int(INFL_MAX * tier["n"][1]):
        return False
    pl = st.plural + sum(1 for x in st.words if is_plural(x[0], w))
    nd = st.ndup + sum(1 for x in st.words if is_near_dup(x[0], w))
    return pl <= tier["plural"] and nd <= tier["ndup"]


# ---------------------------------------------------------------- scoring
def lexical(words, lex):
    ws = [w for w in words]
    pl = sum(1 for i in range(len(ws)) for j in range(i + 1, len(ws)) if is_plural(ws[i], ws[j]))
    nd = sum(1 for i in range(len(ws)) for j in range(i + 1, len(ws)) if is_near_dup(ws[i], ws[j]))
    cls = Counter(sig(w) for w in ws)
    return {
        "plural": pl,
        "ndup": nd,
        "anag_max": max(cls.values()),
        "div": len(cls) / len(ws),
        "infl": sum(1 for w in ws if is_inflected(w, lex.size)) / len(ws),
        "rarity": sum(SIZE_IDX[lex.size[w]] for w in ws) / len(ws),
    }


INFL_MAX = 0.40


def level_score(m, tier):
    """S = 10F + 4*X2 + 1.5*X + 6*cyc/n - 1.5*leaves4 - 1.5*hang - tail - 2*ndup
           - 8*max(0, s3 - s3max) - 6*max(0, infl - 0.25) + (Lbar - 3)
           + 0.5*(n - n_min)"""
    return (0.5 * (m["n"] - tier["n"][0]) - 6 * max(0.0, m.get("infl", 0) - 0.25) +10 * m["F"] + 4 * m["X2"] + 1.5 * m["X"] + 6 * m["cyc"] / m["n"]
            - 1.5 * m["leaves4"] - 1.5 * m["hang"] - 1.0 * m["tail"] - 2 * m.get("ndup", 0)
            - 8 * max(0.0, m["s3"] - tier["s3max"]) + (m["Lbar"] - 3))


def gate_fail(m, tier):
    g = tier["gate"]
    f = []
    if not (tier["n"][0] <= m["n"] <= tier["n"][1]): f.append("n")
    if m["cyc"] < g["cyc"]: f.append("cyc")
    if m["X2"] < g["X2"]: f.append("X2")
    if m["leaves4"] > g["leaves4"]: f.append("leaves4")
    if m["tail"] > g["tail"]: f.append("tail")
    if m["hang"] > g["hang"]: f.append("hang")
    if m["F"] < g["F"]: f.append("F")
    if m["s3"] > tier["s3max"] + 1e-9: f.append("s3")
    if m.get("infl", 0) > INFL_MAX + 1e-9: f.append("infl")
    return f


def difficulty(m, lexm, wheel_len, tier):
    """Provisional: D = (wheel-4) + 0.3n + 0.8(Lbar-3) + rarity + [min_len=4]
       - 0.8(X-1) - 3*reveal."""
    return ((wheel_len - 4) + 0.3 * m["n"] + 0.8 * (m["Lbar"] - 3) + lexm["rarity"]
            + (1 if tier["min_len"] >= 4 else 0) - 0.8 * (m["X"] - 1) - 3 * tier["reveal"])


# ---------------------------------------------------------------- search
def layout_search(lex, tier, rng, root, pool, box, counter):
    from validate import metrics
    min_len = tier["min_len"]
    # Shortlist: preference = length + commonness + jitter. Root always in.
    def pref(w):
        return 1.0 * (len(w) - 2) - 0.6 * SIZE_IDX[lex.size[w]]
    scored = sorted(((pref(w) + 1.5 * rng.unit(), w) for w in pool if w != root), reverse=True)
    short = [root] + [w for _, w in scored[: SEARCH["pool_max"] - 1]]
    poolset = set(short)
    INFL.clear()
    INFL.update(w for w in short if is_inflected(w, lex.size))
    prefs = {w: pref(w) for w in short}
    results = []
    for restart in range(SEARCH["restarts"]):
        s0 = State()
        s0.cells, s0.words, s0.used, s0.sigc, s0.byletter = {}, [], set(), {}, {}
        s0.plural = s0.ndup = s0.infl = 0
        s0.bbox = (0, 0, 0, len(root) - 1)
        _add_word(s0, root, 0, 0, "H")
        beam = [s0]
        seen = set()
        while beam:
            children = []
            for st in beam:
                if len(st.words) >= tier["n"][1]:
                    continue
                moves = []
                tried = set()
                area0 = (st.bbox[1] - st.bbox[0] + 1) * (st.bbox[3] - st.bbox[2] + 1)
                for w in short:
                    if w in st.used or not caps_ok(st, w, tier):
                        continue
                    for j, ch in enumerate(w):
                        for p in st.byletter.get(ch, ()):
                            cell = st.cells[p]
                            if cell[1] >= 0 and cell[2] >= 0:
                                continue
                            d = "V" if cell[1] >= 0 else "H"
                            r0, c0 = (p[0] - j, p[1]) if d == "V" else (p[0], p[1] - j)
                            k = (w, r0, c0, d)
                            if k in tried:
                                continue
                            tried.add(k)
                            res = check(st, w, r0, c0, d, box, poolset, min_len, counter)
                            if res is None:
                                continue
                            ov, incid, bb = res
                            if any(not caps_ok(st, x[0], tier) for x in incid):
                                continue
                            xs = ov + sum(x[2] - 1 for x in incid)
                            area1 = (bb[1] - bb[0] + 1) * (bb[3] - bb[2] + 1)
                            h = (8 * (xs - 1) + 1.5 * len(w) + prefs[w]
                                 - 0.25 * (area1 - area0) + 2.0 * rng.unit())
                            moves.append((h, w, r0, c0, d, incid, bb))
                moves.sort(key=lambda m: (-m[0], m[1], m[2], m[3], m[4]))
                for h, w, r0, c0, d, incid, bb in moves[: SEARCH["moves_per_state"]]:
                    children.append(apply(st, w, r0, c0, d, incid, bb))
            nxt = []
            for ch in children:
                k = ch.key()
                if k in seen:
                    continue
                seen.add(k)
                m = metrics(ch.rows())
                m["ndup"] = ch.ndup
                m["infl"] = ch.infl / len(ch.words)
                sc = level_score(m, tier)
                results.append((sc, m, ch))
                nxt.append((sc + 0.5 * m["n"] + 0.5 * rng.unit(), k, ch))
            nxt.sort(key=lambda t: (-t[0], t[1]))
            beam = [t[2] for t in nxt[: SEARCH["beam"]]]
    return results


def generate(lex, roots_by_len, tier_name, seed, wheel_len=None):
    tier = TIERS[tier_name]
    # Hash the seed first. seed*GOLDEN as the state made seed s+1 the same
    # stream as seed s shifted by one draw (GOLDEN is SplitMix's increment).
    rng = SplitMix64(SplitMix64(seed).next() ^ SplitMix64(tier["id"] << 32).next())
    counter = [0]
    t0 = time.perf_counter()
    if wheel_len is None:
        lo, hi = tier["wheel"]
        wheel_len = lo + rng.below(hi - lo + 1)
    box = box_for(wheel_len)
    if wheel_len == 4:
        # A 4-letter wheel has 4-6 answer words, nearly all 3 letters long.
        tier = dict(tier, s3max=0.75)
    best = None  # (passes, score, ...)
    attempts = 0
    states_peak = 0
    for attempt in range(SEARCH["attempts"]):
        attempts += 1
        root, pool, ncls, R = pick_wheel(lex, tier, rng, wheel_len, roots_by_len)
        results = layout_search(lex, tier, rng, root, pool, box, counter)
        states_peak = max(states_peak, len(results))
        for sc, m, st in results:
            if not (tier["n"][0] <= m["n"] <= tier["n"][1]):
                continue
            fails = gate_fail(m, tier)
            if not fails:
                # Independent recount over the final word list: the in-search
                # caps check incidental words one at a time and can miss a pair.
                lx = lexical([x[0] for x in st.words], lex)
                if lx["plural"] > tier["plural"]: fails.append("plural")
                if lx["ndup"] > tier["ndup"]: fails.append("ndup")
                if lx["anag_max"] > 2: fails.append("anag_max")
                if lx["infl"] > INFL_MAX + 1e-9: fails.append("infl")
            cand = (len(fails) == 0, sc - 3 * len(fails), m, st, root, ncls, R, fails, len(pool))
            if best is None or (cand[0], cand[1]) > (best[0], best[1]):
                best = cand
        if best is not None and best[0]:
            break
    dt = time.perf_counter() - t0
    if best is None:
        return {"ok": False, "tier": tier_name, "seed": seed, "wheel_len": wheel_len,
                "ms": dt * 1000, "checks": counter[0], "attempts": attempts}
    ok, sc, m, st, root, ncls, R, fails, npool = best
    rows = st.rows()
    r0, _, c0, _ = st.bbox
    words = [{"w": w, "r": r - r0, "c": c - c0, "d": d} for w, r, c, d in st.words]
    if len(rows) > len(rows[0]):
        # Transpose so width >= height: the grid area is wider than tall on
        # small phones (360x640: ~328x239 dp). Metrics are unchanged.
        rows = ["".join(row[c] for row in rows) for c in range(len(rows[0]))]
        words = [{"w": x["w"], "r": x["c"], "c": x["r"], "d": "V" if x["d"] == "H" else "H"} for x in words]
    from validate import metrics as _metrics
    m = dict(_metrics(rows), ndup=m["ndup"], infl=m["infl"])
    wordset = set(st.used)
    wheel = list(root)
    # shuffle wheel deterministically (Fisher-Yates)
    for i in range(len(wheel) - 1, 0, -1):
        j = rng.below(i + 1)
        wheel[i], wheel[j] = wheel[j], wheel[i]
    bonus = [w for w in lex.spellable(lex.bonus_list, root) if w not in wordset]
    lexm = lexical([x["w"] for x in words], lex)
    # reveal: deterministic sample of crossing cells
    cross = [(r, c) for r in range(len(rows)) for c in range(len(rows[0]))
             if rows[r][c] != "." and sum(1 for x in words if _covers(x, r, c)) == 2]
    nrev = int(round(tier["reveal"] * m["cells"]))
    reveal = []
    pool_cells = list(cross)
    while len(reveal) < nrev and pool_cells:
        reveal.append(pool_cells.pop(rng.below(len(pool_cells))))
    return {
        "ok": ok, "tier": tier_name, "seed": seed, "version": GEN_VERSION,
        "wheel": "".join(wheel), "root": root, "wheel_len": wheel_len, "box": box,
        "grid": rows, "words": words, "bonus": bonus, "reveal": reveal,
        "metrics": m, "lex": lexm, "score": sc + 3 * len(fails), "fails": fails,
        "difficulty": difficulty(m, lexm, wheel_len, tier),
        "wheel_classes": ncls, "wheel_R": R, "pool": npool,
        "ms": dt * 1000, "checks": counter[0], "attempts": attempts, "states": states_peak,
    }


def _covers(x, r, c):
    if x["d"] == "H":
        return x["r"] == r and x["c"] <= c < x["c"] + len(x["w"])
    return x["c"] == c and x["r"] <= r < x["r"] + len(x["w"])


def load(data_dir):
    lex = Lexicon(data_dir)
    roots = build_roots(lex)
    # Build-time root tables (proto/root_table.py) override the raw list.
    for name, t in TIERS.items():
        for L in range(t["wheel"][0], t["wheel"][1] + 1):
            p = os.path.join(data_dir, f"roots_{name}_{L}.txt")
            if os.path.exists(p):
                roots[(name, L)] = [l.strip() for l in open(p) if l.strip()]
    return lex, roots


if __name__ == "__main__":
    sys.path.insert(0, HERE)
    data = sys.argv[1]
    tier = sys.argv[2]
    seed = int(sys.argv[3])
    lex, roots = load(data)
    lv = generate(lex, roots, tier, seed)
    print(lv["wheel"], lv["ok"], lv["fails"], round(lv["ms"]), "ms", lv["checks"], "checks")
    for row in lv["grid"]:
        print(" ".join(row))
    print([x["w"] for x in lv["words"]])
    print({k: round(v, 2) if isinstance(v, float) else v for k, v in lv["metrics"].items()})
    print(lv["lex"], "bonus", len(lv["bonus"]))


def generate_with_fallback(lex, roots_by_len, tier_name, seed, wheel_len=None):
    """Device entry point. Never fails: (1) normal; (2) same seed, wheel one
    letter longer if the tier allows; (3) up to 2 derived seeds; (4) best
    ungated layout seen. Every step is a pure function of (tier, seed)."""
    lo, hi = TIERS[tier_name]["wheel"]
    tries = [(seed, wheel_len)]
    lv = generate(lex, roots_by_len, tier_name, seed, wheel_len)
    best = lv
    wl = lv["wheel_len"]
    plan = []
    if wl < hi:
        plan.append((seed, wl + 1))
    for k in (1, 2):
        plan.append((SplitMix64(seed ^ (k << 40)).next() & 0x7FFFFFFF, wl))
    step = 0
    total_ms, total_checks = lv["ms"], lv["checks"]
    while not lv.get("ok") and plan:
        step += 1
        s, w = plan.pop(0)
        lv = generate(lex, roots_by_len, tier_name, s, w)
        total_ms += lv["ms"]
        total_checks += lv["checks"]
        if lv.get("ok") or ("score" in lv and ("score" not in best or lv["score"] > best["score"])):
            best = lv
    best = dict(best, fallback_steps=step, ms=total_ms, checks=total_checks, seed=seed)
    return best
