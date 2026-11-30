#!/usr/bin/env python3
"""Custom Grid: shape check, slot-CSP fill, share code. Stdlib only.
usage: python3 -I custom.py [seeds]   -> fill rates on the hand-drawn suite"""
import os, sys, time
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gen

CAP = {k: gen.TIERS["hard"][k] for k in ("rank", "scowl")}   # Hard caps; no scowl3 (a 4-letter wheel needs its 3-letter words)
ROOT_RANK = gen.TIERS["hard"]["root_rank"]
SAMPLE, ROOTS_MAX, NODES = 1 << 30, 40, 300   # rank every root (a 400-root sample filled dense Hard-like 11/20, all roots 20/20)
FAMILY = 1        # strict pass: one word per anagram class


def slots_of(cells):
    """(slots, errors). slot = (d, [cells]); errors = [(message, cells)]."""
    slots, errs, inrun = [], [], {}
    for d, (dr, dc) in enumerate(gen.STEP):
        for (r, c) in sorted(cells):
            if (r - dr, c - dc) in cells:
                continue
            run = [(r, c)]
            while (run[-1][0] + dr, run[-1][1] + dc) in cells:
                run.append((run[-1][0] + dr, run[-1][1] + dc))
            if len(run) >= 2:
                if not 3 <= len(run) <= 8:
                    errs.append((f"run of {len(run)}", run))
                slots.append((d, run))
                for p in run:
                    inrun[p] = 1
    lone = sorted(p for p in cells if p not in inrun)
    if lone:
        errs.append(("cell in no run", lone))
    if cells:
        start = min(cells)
        seen, st = {start: 1}, [start]
        while st:
            r, c = st.pop()
            for q in ((r + 1, c), (r - 1, c), (r, c + 1), (r, c - 1)):
                if q in cells and q not in seen:
                    seen[q] = 1
                    st.append(q)
        if len(seen) != len(cells):
            errs.append(("not connected", sorted(p for p in cells if p not in seen)))
    rs, cs = [p[0] for p in cells], [p[1] for p in cells]
    if cells and (max(cs) - min(cs) >= gen.BOX[0] or max(rs) - min(rs) >= gen.BOX[1]):
        errs.append(("larger than the 9x7 box", []))
    return slots, errs


# ------------------------------------------------------------------ share code
B32 = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"   # Crockford; decode maps I,L->1, O->0


def crc8(v, nbits):
    crc = 0
    for byte in v.to_bytes((nbits + 7) // 8, "big"):
        crc ^= byte
        for _ in range(8):
            crc = ((crc << 1) ^ 0x07) & 0xFF if crc & 0x80 else (crc << 1) & 0xFF
    return crc


def encode(cells, seed, gv=gen.GEN_VERSION, dv=None, russian=False):
    """gen version 4 | dict version 4 | W-1 4 | H-1 3 | W*H cells | seed 24 | crc8."""
    if dv is None:
        dv = 3 if russian else 1
    r0, c0 = min(p[0] for p in cells), min(p[1] for p in cells)
    H, W = max(p[0] for p in cells) - r0 + 1, max(p[1] for p in cells) - c0 + 1
    v, n = 0, 0
    for val, k in ((gv, 4), (dv, 4), (W - 1, 4), (H - 1, 3)):
        v, n = (v << k) | val, n + k
    for r in range(H):
        for c in range(W):
            v, n = (v << 1) | ((r + r0, c + c0) in cells), n + 1
    v, n = (v << 24) | (seed & 0xFFFFFF), n + 24
    v, n = (v << 8) | (crc8(v, n) ^ russian), n + 8
    pad = (-n) % 5
    v, n = v << pad, n + pad
    return ("U" if russian else "") + "".join(B32[(v >> (n - 5 * (i + 1))) & 31] for i in range(n // 5))


def decode(code):
    code = code.upper().replace("I", "1").replace("L", "1").replace("O", "0").replace("-", "")
    russian = code.startswith("U")
    code = code.removeprefix("U")
    v = 0
    for ch in code:
        v = (v << 5) | B32.index(ch)
    n = 5 * len(code)
    bits = lambda off, k: (v >> (n - off - k)) & ((1 << k) - 1)
    gv, dv, W, H = bits(0, 4), bits(4, 4), bits(8, 4) + 1, bits(12, 3) + 1
    used = 15 + W * H + 24
    if len(code) != (used + 8 + 4) // 5:
        raise ValueError("length does not match the encoded size")
    if (crc8(v >> (n - used), used) ^ russian) != bits(used, 8):
        raise ValueError("bad checksum")
    cells = {(i // W, i % W) for i in range(W * H) if bits(15 + i, 1)}
    return dict(gen_version=gv, dict_version=dv, language="ru" if russian else "en", cells=cells, seed=bits(15 + W * H, 24))


# ------------------------------------------------------------------ fill
def fill(lex, cells, seed, sample=None):
    t0 = time.perf_counter()
    r0, c0 = min(p[0] for p in cells), min(p[1] for p in cells)
    cells = {(r - r0, c - c0) for r, c in cells}        # the share code crops, so fill must too
    seed &= 0xFFFFFF
    slots, errs = slots_of(cells)
    if errs:
        return dict(ok=False, reason="invalid shape", errors=errs)
    n = len(slots)
    lens = [len(s[1]) for s in slots]
    L = min(8, max(lens) + 1)
    need = {}
    for l in lens:
        need[l] = need.get(l, 0) + 1
    where = {}
    for i, (_, run) in enumerate(slots):
        for p, cell in enumerate(run):
            where.setdefault(cell, []).append((i, p))
    nbr = [[] for _ in range(n)]
    for lst in where.values():
        if len(lst) == 2:
            (i, p), (j, q) = lst
            nbr[i].append((p, j, q))
            nbr[j].append((q, i, p))
    rng = gen.Rng(gen.mix(gen.GEN_VERSION, 5, seed, *sorted(r * 16 + c for r, c in cells)))
    t = dict(CAP, root_rank=ROOT_RANK)
    roots = [next(w for w in ws if lex.rank[w] > 0) for k, ws in sorted(lex.by_key.items()) if len(k) == L
             and any(lex.ok(w, t, ROOT_RANK) for w in ws)]
    # rank a seeded sample of roots by slack per needed slot length
    sample = [r for _, r in sorted((rng.unit(), r) for r in roots)[:sample or SAMPLE]]
    keyed = []
    ops = 0
    for r in sample:
        cnt = {}
        for k in gen.sub_keys(r, 3):
            ops += 1
            if len(k) in need:
                cnt[len(k)] = cnt.get(len(k), 0) + sum(lex.ok(w, t) for w in lex.by_key.get(k, ()))
        sc = sum(c * gen.log_rank(1 + max(0, cnt.get(l, 0) - c)) for l, c in need.items())   # integer slack
        keyed.append((-(sc + 1.5 * rng.unit()), r))
    keyed.sort()
    wipe = [0] * n
    nodes_total = tried = 0
    for strict in (True, False):
        for _, root in keyed[:ROOTS_MAX]:
            words = {}
            for w in lex.spell(root, 3):
                if len(w) in need and lex.ok(w, t):
                    words.setdefault(len(w), []).append(w)
            if any(len(words.get(l, ())) < c for l, c in need.items()):
                continue
            tried += 1
            for l in words:
                words[l] = sorted(words[l], key=lambda w: (gen.log_rank(lex.rank[w]) / 20 + 1.5 * rng.unit(), w))
            tab = {l: [{} for _ in range(l)] for l in words}
            for l, ws in words.items():
                for idx, w in enumerate(ws):
                    for p, ch in enumerate(w):
                        tab[l][p][ch] = tab[l][p].get(ch, 0) | (1 << idx)
            assign = [None] * n
            budget = [NODES]

            def solve(dom):
                if budget[0] <= 0:
                    return None
                budget[0] -= 1
                i = min((k for k in range(n) if assign[k] is None),
                        key=lambda k: (bin(dom[k]).count("1"), -len(nbr[k]), k), default=None)
                if i is None:
                    return True
                l, d = lens[i], dom[i]
                while d:
                    b = d & -d
                    d ^= b
                    w = words[l][b.bit_length() - 1]
                    if strict and (any(a and gen.near_dup(a, w) for a in assign)
                                   or sum(a is not None and gen.key(a) == gen.key(w) for a in assign) >= FAMILY):
                        continue
                    nd = list(dom)
                    nd[i] = b
                    ok = True
                    for p, j, q in nbr[i]:
                        if assign[j] is None:
                            nd[j] &= tab[lens[j]][q].get(w[p], 0)
                            ok = ok and nd[j] != 0
                            wipe[j] += not nd[j]
                    for j in range(n):
                        if ok and j != i and assign[j] is None and lens[j] == l:
                            nd[j] &= ~b
                            ok = nd[j] != 0
                            wipe[j] += not ok
                    if not ok:
                        continue
                    assign[i] = w
                    res = solve(nd)
                    if res:
                        return res
                    assign[i] = None
                    if res is None:
                        return None
                return False

            res = solve([(1 << len(words[lens[i]])) - 1 for i in range(n)])
            nodes_total += NODES - budget[0]
            if res:
                return dict(ok=True, root=root, wheel_len=L, strict=strict, slots=slots, words=list(assign),
                            tried=tried, nodes=nodes_total, ops=ops + nodes_total,
                            ms=(time.perf_counter() - t0) * 1000, code=encode(cells, seed))
    worst = max(range(n), key=lambda k: (wipe[k], -k))
    return dict(ok=False, reason="no fill found", region=slots[worst][1], wheel_len=L, tried=tried,
                nodes=nodes_total, ms=(time.perf_counter() - t0) * 1000, code=encode(cells, seed))


def grid_of(cells, slots, words):
    r0, c0 = min(p[0] for p in cells), min(p[1] for p in cells)
    H, W = max(p[0] for p in cells) - r0 + 1, max(p[1] for p in cells) - c0 + 1
    g = [["."] * W for _ in range(H)]
    for (d, run), w in zip(slots, words):
        for (r, c), ch in zip(run, w):
            g[r - r0][c - c0] = ch
    return ["".join(x) for x in g]


SHAPES = {
    "plus 5x5": "..#..\n..#..\n#####\n..#..\n..#..",
    "plus 7x5": "...#...\n...#...\n#######\n...#...\n...#...",
    "ring 5x4": "#####\n#...#\n#...#\n#####",
    "ring 6x5": "######\n#....#\n#....#\n#....#\n######",
    "staircase": "####....\n...#....\n...#####\n.......#\n.......#",
    "hash 7x5": ".#...#.\n#######\n.#...#.\n#######\n.#...#.",
    "comb 7": "#######\n#.#.#.#\n#.#.#.#",
    "frame 8x4": "########\n#..#...#\n#..#...#\n########",
    "lattice 7": "#.#.#.#\n#######\n#.#.#.#\n#######\n#.#.#.#\n#######\n#.#.#.#",
    "dense corner 6": "######\n###...\n###...\n#.....",
    "block 3x3": "###\n###\n###",
    "block 3x3 + row 6": "######\n###...\n###...",
    "mockup shape": "#####.\n#..#..\n#..#..\n####..\n...###\n.....#\n.....#",
    "dense Hard-like": "#######\n#.#.#..\n#######\n..#.#..\n#######",
    "S2 suite: S1 hard 2 (dense)": "....#.#.\n.######.\n..#.####\n#######.\n#.#.#...\n######..\n#.......",
    "S2 suite: S1 hard 3 (dense)": "####....\n#.#.####\n#####.#.\n.#..#.#.\n.#######\n.#..#.#.\n.####...",
}


def parse(art):
    return {(r, c) for r, row in enumerate(art.split("\n")) for c, ch in enumerate(row) if ch == "#"}


if __name__ == "__main__":
    import oracle
    lex = gen.Lexicon()
    nseeds = int(sys.argv[1]) if len(sys.argv) > 1 else 20
    print(f"Custom Grid fill, wheel = longest run + 1 (max 8), caps rank<={CAP['rank']} scowl<={CAP['scowl']}, "
          f"root rank<={ROOT_RANK}; all roots ranked by slack, try {ROOTS_MAX}, {NODES} nodes each, "
          f"strict pass (no near-duplicates, anagram class <= {FAMILY}) then relaxed; seeds 1..{nseeds}\n")
    print("| Shape | Slots | Wheel | Filled | strict | Roots tried p50/max | Nodes p50/max | Python ms p50/max | Example |")
    print("|---|---|---|---|---|---|---|---|---|")
    bad = 0
    for name, art in SHAPES.items():
        cells = parse(art)
        slots, errs = slots_of(cells)
        if errs:
            print(f"| {name} | invalid: {errs[0][0]} | | | | | | | |")
            continue
        R = [fill(lex, cells, s) for s in range(1, nseeds + 1)]
        ok = [r for r in R if r["ok"]]
        for r in ok:   # independent rescan: every run is the slot word, wheel spells all
            g = grid_of(cells, r["slots"], r["words"])
            runs = sorted(x[0] for x in oracle.runs(g))
            if runs != sorted(r["words"]) or len(set(r["words"])) != len(r["words"]) or any(
                    any(w.count(ch) > r["root"].count(ch) for ch in w) for w in r["words"]):
                bad += 1
        q = lambda a: f"{sorted(a)[len(a) // 2]}/{max(a)}" if a else "-"
        ex = f"{ok[0]['root']}: {' '.join(ok[0]['words'])} `{ok[0]['code']}`" if ok else R[0].get("reason", "")
        lens = sorted(len(s[1]) for s in slots)
        print(f"| {name} | {len(slots)} ({','.join(map(str, lens))}) | {R[0]['wheel_len']} | {len(ok)}/{nseeds} | "
              f"{sum(r['strict'] for r in ok)} | {q([r['tried'] for r in R])} | {q([r['nodes'] for r in R])} | "
              f"{q([round(r['ms']) for r in R])} | {ex} |")
    # share code: round trip, shifted shapes fill identically after decode,
    # and every single-character substitution at every position
    rt = shift_ok = total = undetected = subs = 0
    for name, art in SHAPES.items():
        cells = parse(art)
        for s in (1, 77, 0xABCDEF):
            code = encode(cells, s)
            d = decode(code)
            rt += d["cells"] == cells and d["seed"] == s
            total += 1
            for k in range(len(code)):
                for v in range(32):
                    if B32[v] == code[k]:
                        continue
                    subs += 1
                    try:
                        d2 = decode(code[:k] + B32[v] + code[k + 1:])
                        undetected += not (d2["cells"] == d["cells"] and d2["seed"] == s)
                    except (ValueError, IndexError):
                        pass
        moved = {(r + 2, c + 1) for r, c in cells}
        if max(c for _, c in moved) < 9 and max(r for r, _ in moved) < 7:
            a1, a2 = fill(lex, moved, 5), None
            d = decode(encode(moved, 5))
            a2 = fill(lex, d["cells"], d["seed"])
            shift_ok += a1.get("words") == a2.get("words")
    lens = [len(encode(parse(a), 1)) for a in SHAPES.values()]
    nshift = sum(1 for a in SHAPES.values() if max(c for _, c in parse(a)) < 8 and max(r for r, _ in parse(a)) < 5)
    print(f"\nindependent rescan errors: {bad}; share code round trips {rt}/{total}; shifted shape -> code -> fill "
          f"identical {shift_ok}/{nshift}; single-character substitutions decoding to a different puzzle without "
          f"error: {undetected}/{subs}; code length {min(lens)}-{max(lens)} chars")
    part = [fill(lex, parse(SHAPES["dense Hard-like"]), s, sample=400)["ok"] for s in range(1, 21)]
    print(f"dense Hard-like with only a 400-root seeded sample ranked: {sum(part)}/20")
