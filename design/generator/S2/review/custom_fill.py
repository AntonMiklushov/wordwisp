#!/usr/bin/env python3
"""S2 review: Custom Grid mode prototype. Fill a player-drawn shape with words.

usage: python3 -B custom_fill.py [SEEDS]
Shape rules: maximal H/V runs of 2+ cells are slots of 3..8; every cell in a slot;
connected. Wheel size = longest slot. Roots of that length (one per anagram class)
are tried in a seeded order; each root's wheel is filled by a slot CSP:
  - domains = per-length bitsets over candidate words (spellable, under cap), ordered
    common-first with seeded jitter, so "lowest set bit" = preferred value;
  - MRV slot choice (smallest domain, ties: most crossings), forward checking by
    AND with a (position, letter) bitset index, all-different by clearing the bit in
    same-length domains, root word must occupy one longest slot;
  - fixed node budgets per root and in total: deterministic, no clock.
Failure report: the slot whose domain was wiped out most often across all roots.
Share code: version | W | H | bitmap | seed | crc8, Crockford base32.
Uses S2 data (answers.tsv: SCOWL<=70 & ENABLE - blocked) and S2's SplitMix64.
"""
import os, sys, time, zlib
from collections import Counter

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, '..', 'proto'))
import gen as g2

SIZE_IDX = {10: 0, 20: 1, 35: 2, 40: 3, 50: 4, 55: 5, 60: 6, 70: 7}


# ------------------------------------------------------------ shape
def parse(rows):
    return {(r, c) for r, row in enumerate(rows) for c, ch in enumerate(row) if ch == '#'}


def slots_of(cells):
    """Return (slots, errors). slot = (dir, [cells])."""
    errs, slots = [], []
    for d, (dr, dc) in (('H', (0, 1)), ('V', (1, 0))):
        for p in sorted(cells):
            if (p[0] - dr, p[1] - dc) in cells:
                continue
            run = [p]
            while (run[-1][0] + dr, run[-1][1] + dc) in cells:
                run.append((run[-1][0] + dr, run[-1][1] + dc))
            if len(run) == 2 or len(run) > 8:
                errs.append(f'{d} run of {len(run)} at {run[0]} (must be 3..8)')
            elif len(run) >= 3:
                slots.append((d, run))
    covered = {p for _, s in slots for p in s}
    for p in sorted(cells - covered):
        if not any(p in s for _, s in [(None, x) for x in []]):
            pass
    lone = sorted(cells - covered - {p for e in [] for p in e})
    # a cell in a run of 2 is already reported; report cells in no run at all
    in2 = set()
    for d, (dr, dc) in ((0, (0, 1)), (1, (1, 0))):
        for p in cells:
            if (p[0] + dr, p[1] + dc) in cells or (p[0] - dr, p[1] - dc) in cells:
                in2.add(p)
    for p in sorted(cells - in2):
        errs.append(f'cell {p} is in no run')
    if cells:
        st = [min(cells)]; seen = {st[0]}
        while st:
            r, c = st.pop()
            for q in ((r + 1, c), (r - 1, c), (r, c + 1), (r, c - 1)):
                if q in cells and q not in seen:
                    seen.add(q); st.append(q)
        if len(seen) != len(cells):
            errs.append(f'not connected: {len(cells) - len(seen)} cells apart from {min(cells)}')
    return slots, errs


# ------------------------------------------------------------ share code
B32 = '0123456789ABCDEFGHJKMNPQRSTVWXYZ'


def encode(rows, seed, version=1):
    H, W = len(rows), max(len(r) for r in rows)
    assert 1 <= W <= 16 and 1 <= H <= 16
    bits = [version >> 3 & 1, version >> 2 & 1, version >> 1 & 1, version & 1]
    bits += [(W - 1) >> k & 1 for k in (3, 2, 1, 0)] + [(H - 1) >> k & 1 for k in (3, 2, 1, 0)]
    bits += [1 if c < len(rows[r]) and rows[r][c] == '#' else 0 for r in range(H) for c in range(W)]
    bits += [seed >> k & 1 for k in range(31, -1, -1)]
    crc = zlib.crc32(bytes(bits)) & 0xFF
    bits += [crc >> k & 1 for k in range(7, -1, -1)]
    bits += [0] * (-len(bits) % 5)
    s = ''.join(B32[int(''.join(map(str, bits[i:i + 5])), 2)] for i in range(0, len(bits), 5))
    return '-'.join(s[i:i + 5] for i in range(0, len(s), 5))


def decode(code):
    s = code.replace('-', '').upper().replace('O', '0').replace('I', '1').replace('L', '1')
    bits = [int(b) for ch in s for b in format(B32.index(ch), '05b')]
    v = int(''.join(map(str, bits[0:4])), 2)
    W = int(''.join(map(str, bits[4:8])), 2) + 1
    H = int(''.join(map(str, bits[8:12])), 2) + 1
    k = 12 + W * H
    rows = [''.join('#' if bits[12 + r * W + c] else '.' for c in range(W)) for r in range(H)]
    seed = int(''.join(map(str, bits[k:k + 32])), 2)
    crc = int(''.join(map(str, bits[k + 32:k + 40])), 2)
    ok = (zlib.crc32(bytes(bits[:k + 32])) & 0xFF) == crc
    return v, rows, seed, ok


# ------------------------------------------------------------ fill
class Filler:
    def __init__(self, lex):
        self.lex = lex
        self.roots = {}

    def root_classes(self, L, root_cap):
        k = (L, root_cap)
        if k not in self.roots:
            seen = {}
            for w in sorted(self.lex.level):
                if len(w) == L and self.lex.level[w] <= root_cap:
                    seen.setdefault(''.join(sorted(w)), []).append(w)
            self.roots[k] = sorted(seen.items())
        return self.roots[k]

    def fill(self, rows, seed, cap=35, root_cap=35, max_roots=400, node_root=4000, node_total=60000,
             require_root=True, extra=0):
        """extra=0: wheel = longest slot (owner rule; root must sit in a longest slot).
        extra=1: wheel one letter longer than the longest slot; root not placed."""
        if extra:
            require_root = False
        cells = parse(rows)
        slots, errs = slots_of(cells)
        if errs:
            return dict(ok=False, reason='invalid shape', errors=errs)
        n = len(slots)
        lens = [len(s) for _, s in slots]
        L = max(lens)
        pos = {}
        for i, (_, s) in enumerate(slots):
            for j, p in enumerate(s):
                pos.setdefault(p, []).append((i, j))
        cross = [[] for _ in range(n)]
        for p, v in pos.items():
            if len(v) == 2:
                (a, ja), (b, jb) = v
                cross[a].append((ja, b, jb)); cross[b].append((jb, a, ja))
        rng = g2.SplitMix64(zlib.crc32(('|'.join(rows)).encode()) ^ (seed * 0x9E3779B97F4A7C15 & ((1 << 64) - 1)))
        classes = self.root_classes(L + extra, root_cap)
        nlong = lens.count(L)
        if extra == 0:   # prefilter: k longest slots need k distinct anagrams of the wheel
            classes = [c for c in classes if len(c[1]) >= nlong] if cap >= root_cap else classes
        order = list(range(len(classes)))
        for i in range(len(order) - 1, 0, -1):
            j = rng.below(i + 1); order[i], order[j] = order[j], order[i]
        nodes_total = 0
        wipe = Counter()
        tried = 0
        lenset = sorted(set(lens))
        for ci in order[:max_roots]:
            if nodes_total >= node_total:
                break
            tried += 1
            key, rootwords = classes[ci]
            cand = {}
            for l in lenset:
                ws = [w for k in g2.sub_keys(key, l) if len(k) == l for w in self.lex.by_key.get(k, ())
                      if self.lex.level[w] <= cap or w in rootwords]
                ws = sorted(set(ws))
                ws.sort(key=lambda w: (SIZE_IDX[self.lex.level[w]] + 1.5 * rng.unit(), w))
                cand[l] = ws
            if any(len(cand[l]) < lens.count(l) for l in lenset):
                nodes_total += 0
                continue
            idx = {}
            for l in lenset:
                ix = {}
                for b, w in enumerate(cand[l]):
                    for j, ch in enumerate(w):
                        ix[(j, ch)] = ix.get((j, ch), 0) | (1 << b)
                idx[l] = ix
            rootmask = 0
            for b, w in enumerate(cand[L] if not extra else ()):
                if w in rootwords:
                    rootmask |= 1 << b
            dom = [(1 << len(cand[l])) - 1 for l in lens]
            assign = [None] * n
            budget = [node_root]

            def dfs(dom, has_root):
                best = None
                for i in range(n):
                    if assign[i] is None:
                        k = (dom[i].bit_count(), -len(cross[i]), i)
                        if best is None or k < best[0]:
                            best = (k, i)
                if best is None:
                    return has_root or not require_root
                i = best[1]
                li = lens[i]
                d = dom[i]
                if require_root and not has_root and li == L:
                    open_long = sum(1 for k in range(n) if assign[k] is None and lens[k] == L)
                    if open_long == 1:
                        d &= rootmask
                while d:
                    if budget[0] <= 0:
                        return False
                    budget[0] -= 1
                    low = d & -d
                    d ^= low
                    b = low.bit_length() - 1
                    w = cand[li][b]
                    nd = list(dom)
                    nd[i] = low
                    okk = True
                    for (j, t, jt) in cross[i]:
                        if assign[t] is None:
                            nd[t] &= idx[lens[t]].get((jt, w[j]), 0)
                            if not nd[t]:
                                wipe[t] += 1; okk = False; break
                    if okk:
                        for t in range(n):
                            if t != i and assign[t] is None and lens[t] == li:
                                nd[t] &= ~low
                                if not nd[t]:
                                    wipe[t] += 1; okk = False; break
                    if not okk:
                        continue
                    assign[i] = w
                    if dfs(nd, has_root or (li == L and bool(low & rootmask))):
                        return True
                    assign[i] = None
                return False

            ok = dfs(dom, False)
            nodes_total += node_root - budget[0]
            if ok:
                return dict(ok=True, root=rootwords[0], wheel=key, roots_tried=tried, nodes=nodes_total,
                            words=[(assign[i], slots[i][0], slots[i][1][0]) for i in range(n)])
        hot = wipe.most_common(1)
        where = None
        if hot:
            i = hot[0][0]
            where = dict(slot=slots[i][0], cells=slots[i][1], wipeouts=hot[0][1],
                         crossings=len(cross[i]))
        return dict(ok=False, reason='no fill within budget', roots_tried=tried, nodes=nodes_total,
                    most_constrained=where)


def render(rows, words):
    g = [list(r.replace('#', '?')) for r in rows]
    for w, d, (r, c) in words:
        for j, ch in enumerate(w):
            if d == 'H': g[r][c + j] = ch
            else: g[r + j][c] = ch
    return [''.join(x) for x in g]


SHAPES = {
    'plus 7': ['...#...', '...#...', '...#...', '#######', '...#...', '...#...', '...#...'],
    'ring 6x5': ['######', '#....#', '#....#', '#....#', '######'],
    'staircase 4s': ['####...', '...#...', '...#...', '...####', '......#', '......#', '......#'],
    'hash 6': ['.#..#.', '######', '.#..#.', '.#..#.', '######', '.#..#.'],
    'comb 8': ['########', '#.#.#.#.', '#.#.#.#.', '#.#.#.#.'],
    'lattice 7': ['#######', '#..#..#', '#..#..#', '#######', '#..#..#', '#..#..#', '#######'],
    'block 3x3': ['###', '###', '###'],
    'block 3x3 + row 6': ['######', '###...', '###...'],
    'block 3x5': ['#####', '#####', '#####'],
    'S1 hard 2 (dense)': ['....#.#.', '.######.', '..#.####', '#######.', '#.#.#...', '######..', '#.......'],
    'S1 hard 3 (dense)': ['####....', '#.#.####', '#####.#.', '.#..#.#.', '.#######', '.#..#.#.', '.####...'],
    'S2 expert 0 (open)': None,
}


def main():
    SEEDS = int(sys.argv[1]) if len(sys.argv) > 1 else 20
    lex = g2.Lexicon()
    import json
    for lv in json.load(open(os.path.join(HERE, '..', 'proto', 'out', 'batch500.json')))['levels']:
        if lv['tier'] == 'expert' and lv['ok']:
            SHAPES['S2 expert 0 (open)'] = [''.join('#' if ch != '.' else '.' for ch in r) for r in lv['rows']]
            break
    F = Filler(lex)
    print('Custom Grid fill. Budgets: <=400 roots, 4000 nodes/root, 60000 nodes total. Python ms.')
    for cap, extra in ((35, 0), (50, 0), (35, 1)):
        rule = 'wheel = longest slot, root in a longest slot' if extra == 0 else 'wheel = longest slot + 1 (variant)'
        print(f'== grid-word cap SCOWL {cap}, root cap {cap}; {rule}')
        for name, rows in SHAPES.items():
            slots, errs = slots_of(parse(rows))
            if errs:
                print(f'  {name}: INVALID {errs}'); continue
            L = max(len(s) for _, s in slots)
            ok = 0; tr = []; nd = []; ms = []; ex = None; fail = None; roots_all = 0
            for s in range(SEEDS):
                a = time.perf_counter()
                r = F.fill(rows, s, cap=cap, root_cap=cap, extra=extra)
                ms.append((time.perf_counter() - a) * 1000)
                nd.append(r.get('nodes', 0)); roots_all += r.get('roots_tried', 0)
                if r['ok']:
                    ok += 1; tr.append(r['roots_tried']); ex = ex or r
                else:
                    fail = fail or r
            ncls = len(F.root_classes(L + extra, cap))
            nlong = sum(1 for _, x in slots if len(x) == L)
            elig = ncls if extra else sum(1 for c in F.root_classes(L, cap) if len(c[1]) >= nlong)
            ms.sort(); nd.sort()
            print(f'  {name:20s} slots {len(slots):2d} longest {L} x{nlong}: filled {ok}/{SEEDS}; per-root fill share '
                  f'{ok}/{roots_all}; eligible root classes {elig}/{ncls}; nodes p50 {nd[len(nd)//2]} max {nd[-1]}; ms p50 {ms[len(ms)//2]:.0f} max {ms[-1]:.0f}')
            if ex and cap == 35:
                print('     e.g.', ex['root'], '|', ' / '.join(render(rows, ex['words'])))
            if fail and cap == 35 and ok < SEEDS:
                mc = fail.get('most_constrained')
                print('     fail report:', fail['reason'], f"roots {fail['roots_tried']} nodes {fail['nodes']};",
                      'most constrained:', (mc and f"{mc['slot']} slot at {mc['cells'][0]} len {len(mc['cells'])}, "
                      f"{mc['crossings']} crossings, {mc['wipeouts']} wipeouts") or 'none (no root passed the length/anagram prefilter)')
    print('== share codes (a 10x7 editor shape would be 25 chars; seed 12345)')
    for name in ('plus 7', 'lattice 7', 'S1 hard 2 (dense)'):
        code = encode(SHAPES[name], 12345)
        v, rows, seed, ok = decode(code)
        print(f'  {name}: {code}  (len {len(code.replace("-", ""))}) roundtrip {rows == SHAPES[name] and seed == 12345 and ok}')
    bad = encode(SHAPES['plus 7'], 12345)
    bad = ('1' if bad[3] != '1' else '2').join([bad[:3], bad[4:]])
    print('  one-char typo detected by crc8:', not decode(bad)[3])


if __name__ == '__main__':
    main()
