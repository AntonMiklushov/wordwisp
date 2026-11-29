#!/usr/bin/env python3
"""Custom Grid fill prototype (S1 review, stdlib only).

usage: python3 -B -s custom_fill.py DATA_DIR [cap] [seeds]   -> measures the shape suite

A shape is a set of cells. Rules: every maximal H or V run of 2+ cells is 3..8
long, every cell lies in at least one run, the shape is 4-connected.
Fill: wheel size L = longest run. Try roots (length-L answers, one per anagram
class) in a seeded order; for each root solve a slot CSP:
  variables = slots (runs), domain = answer words of the slot length spellable
  from the root multiset (SCOWL size <= cap), constraints = crossing letters
  equal + all words distinct.
  Search = DFS with MRV (smallest domain, ties by most crossings then index),
  forward checking through precomputed (length, position, letter) bitsets,
  all-different by clearing the chosen word's bit in same-length slots,
  value order = commonness then seeded jitter.
Budgets are counts: NODES_PER_ROOT and ROOTS_MAX, so cost is bounded and the
result is a pure function of (shape, seed, cap, dictionary, version).
On failure it reports the slot that wiped out most often (most constrained
region) and a static reason when one exists (e.g. too few anagrams).
"""
import os, sys, time, hashlib
from collections import Counter

MASK = (1 << 64) - 1
NODES_PER_ROOT = 300
ROOTS_MAX = 60
ORDER = "rich"   # "rich": roots ranked by candidate counts per needed length (+ jitter); "random"
SIZE_IDX = {10: 0, 20: 1, 35: 2, 40: 3, 50: 4, 55: 5, 60: 6, 70: 7}


class SplitMix64:
    def __init__(self, s):
        self.s = s & MASK

    def next(self):
        self.s = (self.s + 0x9E3779B97F4A7C15) & MASK
        z = self.s
        z = ((z ^ (z >> 30)) * 0xBF58476D1CE4E5B9) & MASK
        z = ((z ^ (z >> 27)) * 0x94D049BB133111EB) & MASK
        return z ^ (z >> 31)

    def unit(self):
        return (self.next() >> 11) / 9007199254740992.0


# ------------------------------------------------------------------ shape
def parse(art):
    rows = [r for r in art.strip("\n").split("\n")]
    return {(r, c) for r, row in enumerate(rows) for c, ch in enumerate(row) if ch == "#"}


def slots_of(cells):
    """Return (slots, errors). slot = (dir, [cells])."""
    slots, errs = [], []
    inrun = set()
    for d, (dr, dc) in (("H", (0, 1)), ("V", (1, 0))):
        for (r, c) in sorted(cells):
            if (r - dr, c - dc) in cells:
                continue
            run = [(r, c)]
            while (run[-1][0] + dr, run[-1][1] + dc) in cells:
                run.append((run[-1][0] + dr, run[-1][1] + dc))
            if len(run) >= 2:
                if not 3 <= len(run) <= 8:
                    errs.append(("run length %d" % len(run), run))
                slots.append((d, run))
                inrun.update(run)
    lone = sorted(cells - inrun)
    if lone:
        errs.append(("cell in no run", lone))
    if cells:
        start = min(cells)
        seen, st = {start}, [start]
        while st:
            r, c = st.pop()
            for q in ((r + 1, c), (r - 1, c), (r, c + 1), (r, c - 1)):
                if q in cells and q not in seen:
                    seen.add(q); st.append(q)
        if len(seen) != len(cells):
            errs.append(("disconnected", sorted(cells - seen)))
    return slots, errs


# ------------------------------------------------------------------ share code
B32 = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"  # Crockford


def share_code(cells, seed, cap_idx, version=1, dict_version=1, extra=0):
    """bits: gen version 4 | dict version 4 | cap 3 | wheel extra 2 | H-1 4 | W-1 4 |
    H*W cell bits | seed 24 | crc8; Crockford base32."""
    minr = min(r for r, _ in cells); minc = min(c for _, c in cells)
    H = max(r for r, _ in cells) - minr + 1; W = max(c for _, c in cells) - minc + 1
    bits = [(version, 4), (dict_version, 4), (cap_idx, 3), (extra, 2), (H - 1, 4), (W - 1, 4)]
    v, n = 0, 0
    for val, k in bits:
        v = (v << k) | val; n += k
    for r in range(H):
        for c in range(W):
            v = (v << 1) | ((r + minr, c + minc) in cells); n += 1
    v = (v << 24) | (seed & 0xFFFFFF); n += 24
    crc = 0
    for byte in v.to_bytes((n + 7) // 8, "big"):
        crc ^= byte
        for _ in range(8):
            crc = ((crc << 1) ^ 0x07) & 0xFF if crc & 0x80 else (crc << 1) & 0xFF
    v = (v << 8) | crc; n += 8
    pad = (-n) % 5
    v <<= pad; n += pad
    return "".join(B32[(v >> (n - 5 * (i + 1))) & 31] for i in range(n // 5))


def decode_share(code):
    """Inverse of share_code; raises ValueError on a bad checksum."""
    v = 0
    for ch in code:
        v = (v << 5) | B32.index(ch)
    n = 5 * len(code)
    head = 21
    # find H, W first to know the payload length
    def bits(off, k):
        return (v >> (n - off - k)) & ((1 << k) - 1)
    version, dver, cap_idx, extra = bits(0, 4), bits(4, 4), bits(8, 3), bits(11, 2)
    H, W = bits(13, 4) + 1, bits(17, 4) + 1
    used = head + H * W + 24 + 8
    cells = {(i // W, i % W) for i in range(H * W) if bits(head + i, 1)}
    seed = bits(head + H * W, 24)
    crc_got = bits(head + H * W + 24, 8)
    payload = v >> (n - used + 8)
    plen = used - 8
    crc = 0
    for byte in payload.to_bytes((plen + 7) // 8, "big"):
        crc ^= byte
        for _ in range(8):
            crc = ((crc << 1) ^ 0x07) & 0xFF if crc & 0x80 else (crc << 1) & 0xFF
    if crc != crc_got:
        raise ValueError("bad checksum")
    return dict(version=version, dict_version=dver, cap_idx=cap_idx, extra=extra, cells=cells, seed=seed)


# ------------------------------------------------------------------ lexicon
class Lex:
    def __init__(self, data):
        self.size = {}
        for ln in open(os.path.join(data, "answers.tsv")):
            w, s = ln.split()
            self.size[w] = int(s)
        self.by_key = {}
        for w in sorted(self.size):
            self.by_key.setdefault("".join(sorted(w)), []).append(w)


def sub_keys(letters):
    s = "".join(sorted(letters))
    distinct = sorted(set(s))
    counts = [s.count(ch) for ch in distinct]
    out = []

    def rec(i, acc):
        if i == len(distinct):
            if len(acc) >= 3:
                out.append(acc)
            return
        for k in range(counts[i] + 1):
            rec(i + 1, acc + distinct[i] * k)
    rec(0, "")
    return out


# ------------------------------------------------------------------ fill
def near(a, b):
    """Variety conflict: plural pair or shared prefix >= max(3, shorter - 1)."""
    s, l = (a, b) if len(a) <= len(b) else (b, a)
    if l in (s + "s", s + "es", s + "d", s + "ed"):
        return True
    p = 0
    while p < len(s) and s[p] == l[p]:
        p += 1
    return p >= max(3, len(s) - 1)


def fill(lex, cells, seed, cap=35, root_cap=None, extra=0):
    """Strict pass (variety caps as hard constraints), then relaxed pass."""
    r = _fill(lex, cells, seed, cap, root_cap, extra, strict=True)
    if not r["ok"] and r.get("reason") != "invalid shape":
        r2 = _fill(lex, cells, seed, cap, root_cap, extra, strict=False)
        r2["nodes"] += r["nodes"]; r2["ms"] += r["ms"]; r2["roots_tried"] += r["roots_tried"]
        r2["relaxed"] = True
        return r2
    r["relaxed"] = False
    return r


def _fill(lex, cells, seed, cap, root_cap, extra, strict):
    root_cap = root_cap or cap
    t0 = time.perf_counter()
    slots, errs = slots_of(cells)
    if errs:
        return dict(ok=False, reason="invalid shape", errors=errs, nodes=0, ms=0, roots_tried=0)
    n = len(slots)
    lens = [len(s[1]) for s in slots]
    L = max(lens) + extra
    need = Counter(lens)
    # crossings: per slot, list of (pos, other slot, other pos)
    where = {}
    for i, (_, run) in enumerate(slots):
        for p, cell in enumerate(run):
            where.setdefault(cell, []).append((i, p))
    nbr = [[] for _ in range(n)]
    for cell, lst in where.items():
        if len(lst) == 2:
            (i, p), (j, q) = lst
            nbr[i].append((p, j, q)); nbr[j].append((q, i, p))
    code = share_code(cells, seed, SIZE_IDX[cap], extra=extra)
    h = int.from_bytes(hashlib.sha256(code.encode()).digest()[:8], "big")
    rng = SplitMix64(h)
    # roots: one per anagram class, needs >= need[L] anagrams in the cap
    classes = sorted(k for k, ws in lex.by_key.items() if len(k) == L)
    roots, static_fail = [], Counter()
    for k in classes:
        anag = [w for w in lex.by_key[k] if lex.size[w] <= cap]
        if not any(lex.size[w] <= root_cap for w in anag):
            continue
        if len(anag) < need.get(L, 0):
            static_fail["too few anagrams of the wheel for %d slots of length %d" % (need[L], L)] += 1
            continue
        roots.append(min(anag))
    if ORDER.startswith("rich"):
        import math
        keyed = []
        pool = roots
        if ORDER == "rich200" and len(roots) > 200:
            # device variant: rank only a seeded sample of 200 roots
            pool = [r for _, r in sorted((rng.unit(), r) for r in roots)[:200]]
        for r in pool:
            cnt = Counter()
            for k in sub_keys(r):
                if len(k) in need:
                    cnt[len(k)] += sum(1 for w in lex.by_key.get(k, ()) if lex.size[w] <= cap)
            # slack per length: log of candidates beyond the slots that need them
            sc = sum(c * math.log(1 + max(0, cnt[l] - c)) for l, c in need.items())
            keyed.append((-(sc + 1.5 * rng.unit()), r))
        keyed.sort()
    else:
        keyed = sorted((rng.unit(), r) for r in roots)
    order = [r for _, r in keyed]
    nodes_total, tried = 0, 0
    wipe = Counter()
    for root in order:
        if tried >= ROOTS_MAX:
            break
        # candidates by length
        cands = {}
        for k in sub_keys(root):
            if len(k) in need:
                for w in lex.by_key.get(k, ()):
                    if lex.size[w] <= cap:
                        cands.setdefault(len(k), []).append(w)
        if any(len(cands.get(l, ())) < c for l, c in need.items()):
            static_fail["too few words of some slot length"] += 1
            continue
        tried += 1
        words = {}
        for l, ws in cands.items():
            ws = sorted(ws, key=lambda w: (SIZE_IDX[lex.size[w]] + 1.5 * rng.unit(), w))
            words[l] = ws
        # bitsets: pos_letter[l][p][ch] = mask of word indices with ch at p
        pl = {}
        for l, ws in words.items():
            tab = [dict() for _ in range(l)]
            for idx, w in enumerate(ws):
                for p, ch in enumerate(w):
                    tab[p][ch] = tab[p].get(ch, 0) | (1 << idx)
            pl[l] = tab
        dom = [(1 << len(words[lens[i]])) - 1 for i in range(n)]
        assign = [None] * n
        budget = [NODES_PER_ROOT]

        def solve(dom):
            if budget[0] <= 0:
                return None
            budget[0] -= 1
            best, bk = None, None
            for i in range(n):
                if assign[i] is None:
                    k = (bin(dom[i]).count("1"), -len(nbr[i]), i)
                    if bk is None or k < bk:
                        best, bk = i, k
            if best is None:
                return True
            i = best
            l = lens[i]
            d = dom[i]
            while d:
                b = d & -d
                d ^= b
                idx = b.bit_length() - 1
                w = words[l][idx]
                nd = list(dom)
                nd[i] = b
                ok = True
                for p, j, q in nbr[i]:
                    if assign[j] is None:
                        nd[j] &= pl[lens[j]][q].get(w[p], 0)
                        if not nd[j]:
                            wipe[j] += 1; ok = False; break
                if ok:
                    for j in range(n):
                        if j != i and assign[j] is None and lens[j] == l:
                            nd[j] &= ~b
                            if not nd[j]:
                                wipe[j] += 1; ok = False; break
                if ok and strict:
                    for j in range(n):
                        a = assign[j]
                        if a is not None and (near(w, a) or (len(w) < L and "".join(sorted(a)) == "".join(sorted(w))
                                                             and sum(1 for x in assign if x and sorted(x) == sorted(w)) >= 1)):
                            ok = False; break
                if not ok:
                    continue
                assign[i] = w
                r = solve(nd)
                if r:
                    return r
                assign[i] = None
                if r is None:
                    return None
            return False

        res = solve(dom)
        nodes_total += NODES_PER_ROOT - budget[0]
        if res:
            ms = (time.perf_counter() - t0) * 1000
            return dict(ok=True, root=root, words=list(assign), slots=slots, roots_tried=tried,
                        nodes=nodes_total, ms=ms, code=code, L=L)
    ms = (time.perf_counter() - t0) * 1000
    worst = wipe.most_common(1)
    region = slots[worst[0][0]][1] if worst else None
    return dict(ok=False, reason="no fill found within budget" if tried else
                "no fill exists (static proof: no root passes the anagram/length counts)",
                static=dict(static_fail), worst_slot=region, worst_count=worst[0][1] if worst else 0,
                roots_tried=tried, roots_available=len(order), nodes=nodes_total, ms=ms, code=code, L=L)


def render(cells, slots, words):
    g = {}
    for (d, run), w in zip(slots, words):
        for cell, ch in zip(run, w):
            g[cell] = ch
    H = max(r for r, _ in cells) + 1; W = max(c for _, c in cells) + 1
    return ["".join(g.get((r, c), ".") for c in range(W)) for r in range(H)]


SHAPES = {
    "plus 5x5": """
..#..
..#..
#####
..#..
..#..""",
    "plus 7x5": """
...#...
...#...
#######
...#...
...#...""",
    "block 3x3": """
###
###
###""",
    "block 3x4": """
####
####
####""",
    "block 3x5": """
#####
#####
#####""",
    "ring 5x4": """
#####
#...#
#...#
#####""",
    "ring 6x5": """
######
#....#
#....#
#....#
######""",
    "staircase": """
####....
...#....
...#####
.......#
.......#""",
    "hash 7x5": """
.#...#.
#######
.#...#.
#######
.#...#.""",
    "comb 7": """
#######
#.#.#.#
#.#.#.#""",
    "frame 8x4": """
########
#..#...#
#..#...#
########""",
    "dense corner 6": """
######
###...
###...
#.....""",
    "mockup (S2-legal)": """
#####.
#..#..
#..#..
####..
...###
.....#
.....#""",
}


def main(data, cap=35, nseeds=20, extra=0):
    lex = Lex(data)
    print(f"Custom fill, cap {cap}, wheel = longest run + {extra}, ORDER {ORDER}, NODES_PER_ROOT {NODES_PER_ROOT}, "
          f"ROOTS_MAX {ROOTS_MAX} per pass (strict pass, then relaxed), seeds 1..{nseeds}\n")
    sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "proto"))
    from validate import scan
    bad = 0
    print("| Shape | Slots (lengths) | Wheel | Filled (strict) | Roots tried p50/max | Nodes p50/max | Python ms p50/max |")
    print("|---|---|---|---|---|---|---|")
    examples = []
    for name, art in SHAPES.items():
        cells = parse(art)
        slots, errs = slots_of(cells)
        if errs:
            print(f"| {name} | invalid: {errs[0][0]} | | | | | |")
            continue
        R = [fill(lex, cells, s, cap, extra=extra) for s in range(1, nseeds + 1)]
        ok = [r for r in R if r["ok"]]
        for r in ok:  # independent check: every run of the filled grid is a slot word, all distinct, all spellable
            rows = render(cells, r["slots"], r["words"])
            runs = sorted(w for w, *_ in scan(rows))
            from collections import Counter as C
            if runs != sorted(r["words"]) or len(set(r["words"])) != len(r["words"]) or \
                    any(C(w) - C(r["root"]) for w in r["words"]) or any(lex.size.get(w, 99) > cap for w in r["words"]):
                bad += 1

        def pq(k, xs):
            xs = sorted(xs)
            return f"{xs[len(xs)//2]:.0f}/{xs[-1]:.0f}"
        lens = sorted((len(r) for _, r in slots), reverse=True)
        print(f"| {name} | {len(slots)} ({','.join(map(str, lens))}) | {max(lens) + extra} | {len(ok)}/{nseeds} "
              f"({sum(1 for r in ok if not r['relaxed'])}) | "
              f"{pq('r', [r['roots_tried'] for r in R])} | {pq('n', [r['nodes'] for r in R])} | "
              f"{pq('m', [r['ms'] for r in R])} |")
        examples.append((name, cells, R))
    print()
    for name, cells, R in examples:
        r = next((x for x in R if x["ok"]), None)
        if r:
            print(f"{name}: seed {R.index(r)+1}, code {r['code']}, root {r['root']}{' (relaxed)' if r['relaxed'] else ''}: {' '.join(r['words'])}")
            print("\n".join("    " + " ".join(row) for row in render(cells, r["slots"], r["words"])))
        else:
            f = R[0]
            print(f"{name}: NO FILL. {f['reason']}; static {f['static']}; roots tried {f['roots_tried']} of "
                  f"{f['roots_available']}; most wiped slot {f['worst_slot']} ({f['worst_count']} wipeouts); code {f['code']}")
    print(f"\nindependent validation of filled grids (runs == slot words, distinct, spellable, within cap): {bad} errors")
    # determinism
    a = [fill(lex, parse(SHAPES["frame 8x4"]), s, cap).get("words") for s in range(1, 6)]
    b = [fill(lex, parse(SHAPES["frame 8x4"]), s, cap).get("words") for s in range(1, 6)]
    print("\ndeterminism (frame 8x4, seeds 1-5, two calls):", "identical" if a == b else "DIFFERENT")


if __name__ == "__main__":
    main(sys.argv[1], int(sys.argv[2]) if len(sys.argv) > 2 else 35,
         int(sys.argv[3]) if len(sys.argv) > 3 else 20, int(sys.argv[4]) if len(sys.argv) > 4 else 0)
