#!/usr/bin/env python3
"""S2 review: Bloom mode growth-step prototype (open/classic attach mode).

usage: python3 -B bloom.py RUNS STAGES
Stage 0: 4-letter root placed across, up to 2 words attached.
Growth (k<8): next wheel = a word of length k+1 whose letters are old multiset + 1.
Swap (k=8): next wheel = an 8-letter word sharing 7 letters (drop one, add one);
  first the oldest leaf words dissolve until the box has room (W<=8, H<=5 of 10x7).
Attach: 1..3 new words crossing existing letters (classic rules, box 10x7); the first
  must contain the new letter. Candidate wheels tried in seeded order, most new words first.
Fallbacks: (1) next candidate wheel, up to 12; (2) dissolve one more oldest leaf word, retry;
  (3) reset: new small grid from the chosen wheel (counted as a failure of growth).
Found words are history: never re-checked against later wheels. After every stage
an independent check rescans the grid: every run of 2+ is a grid word, connected.
"""
import os, sys, time
from collections import Counter

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, '..', 'proto'))
import gen as g2

BOXW, BOXH = 10, 7
CAP = {4: 20, 5: 20, 6: 35, 7: 35, 8: 50}
MINLEN = {4: 3, 5: 3, 6: 3, 7: 4, 8: 4}
LET = 'abcdefghijklmnopqrstuvwxyz'


def runs_ok(lay):
    cells = lay.cells
    words = sorted(w for w, *_ in lay.words)
    runs = []
    for d, (dr, dc) in ((0, (0, 1)), (1, (1, 0))):
        for p in sorted(cells):
            if (p[0] - dr, p[1] - dc) in cells:
                continue
            q = p; s = ''
            while q in cells:
                s += cells[q]; q = (q[0] + dr, q[1] + dc)
            if len(s) >= 2:
                runs.append(s)
    st = [min(cells)]; seen = {st[0]}
    while st:
        r, c = st.pop()
        for q in ((r + 1, c), (r - 1, c), (r, c + 1), (r, c - 1)):
            if q in cells and q not in seen:
                seen.add(q); st.append(q)
    return sorted(runs) == words and len(seen) == len(cells)


def rebuild(words):
    lay = g2.Layout()
    for t in words:
        lay.place(*t)
    return lay


def dissolve_one(lay, order):
    """Remove the oldest word whose removal keeps the grid connected. order: word -> stage index."""
    words = list(lay.words)
    for t in sorted(words, key=lambda t: (order[t[0]], t[0])):
        rest = [x for x in words if x != t]
        if not rest:
            return None
        nl = rebuild(rest)
        if runs_ok(nl):
            return nl
    return None


def attach(lay, wheel, new_letter, used, lex, k, rng, cnt):
    """Place 1..3 new words; first must use new_letter. Returns (layout, placed) or None."""
    cands = [w for w in g2.spellable(lex, wheel, MINLEN[k], CAP[k]) if w not in used]
    jit = {w: rng.unit() for w in cands}
    placed = []
    lay = lay.copy()
    for step in range(3):
        best = None
        for w in cands:
            if w in used or w in placed:
                continue
            if step == 0 and new_letter is not None and new_letter not in w:
                continue
            seen = set()
            for i, ch in enumerate(w):
                for (r0, c0) in lay.by_letter.get(ch, ()):
                    dm = lay.dirs[(r0, c0)]
                    if dm == 3:
                        continue
                    d = 1 if dm == 1 else 0
                    r, c = (r0 - i, c0) if d == 1 else (r0, c0 - i)
                    if (r, c, d) in seen:
                        continue
                    seen.add((r, c, d)); cnt[0] += 1
                    x = lay.check(w, r, c, d, BOXW, BOXH)
                    if x < 1:
                        continue
                    sc = 10 * (x - 1) + len(w) + (3 if len(w) == len(wheel) else 0) + jit[w]
                    if best is None or sc > best[0]:
                        best = (sc, w, r, c, d)
        if best is None:
            break
        _, w, r, c, d = best
        lay.place(w, r, c, d)
        placed.append(w)
        if step >= 1 and rng.unit() < 0.4:
            break
    if not placed:
        return None
    return lay, placed


def next_wheels(wheel, lex, k_new, rng, used):
    keys = set()
    if k_new > len(wheel):
        for ch in LET:
            keys.add((''.join(sorted(wheel + ch)), ch))
    else:
        for i in sorted(set(wheel)):
            base = wheel.replace(i, '', 1)
            for ch in LET:
                if ch != i:
                    keys.add((''.join(sorted(base + ch)), ch))
    out = []
    for key, ch in sorted(keys):
        ws = [w for w in lex.by_key.get(key, ()) if lex.level[w] <= CAP[min(k_new, 8)]]
        if ws and GROW and k_new <= 8 and k_new > len(wheel) and key not in GROW[k_new]:
            continue
        if ws:
            fresh = sum(1 for w in g2.spellable(lex, key, MINLEN[min(k_new, 8)], CAP[min(k_new, 8)]) if w not in used and ch in w)
            out.append((-(fresh + 3 * rng.unit()), key, ch, ws[0]))
    out.sort()
    return out


GROW = None


def growable(lex):
    """Build-time: multiset keys from which the +1-letter chain can reach 8 within caps."""
    G = {8: {k for k, ws in lex.by_key.items() if len(k) == 8 and any(lex.level[w] <= CAP[8] for w in ws)}}
    for k in (7, 6, 5, 4):
        up = G[k + 1]
        G[k] = set()
        for key, ws in lex.by_key.items():
            if len(key) == k and any(lex.level[w] <= CAP[k] for w in ws):
                if any(''.join(sorted(key + ch)) in up for ch in LET):
                    G[k].add(key)
    return G


def run(lex, seed, stages, stats):
    rng = g2.SplitMix64(seed * 0x9E3779B97F4A7C15 + 0xB100)
    roots = lex.root_list(4, 20)
    if GROW:
        roots = [w for w in roots if ''.join(sorted(w)) in GROW[4]]
    root = roots[rng.below(len(roots))]
    lay = g2.Layout(); lay.place(root, 0, 0, 0)
    order = {root: 0}
    cnt = [0]
    r = attach(lay, root, None, {root}, lex, 4, rng, cnt)
    if r:
        lay = rebuild(list(r[0].words))
        for w in r[1]: order[w] = 0
    wheel = ''.join(sorted(root))
    used = {w for w, *_ in lay.words}
    for st in range(1, stages + 1):
        k_new = min(len(wheel) + 1, 8)
        swap = len(wheel) == 8
        t0 = time.perf_counter(); cnt[0] = 0
        dissolved = 0
        if swap:
            while True:
                m = g2.metrics(g2.normalize(lay), lex)
                if m['W'] <= 8 and m['H'] <= 5:
                    break
                nl = dissolve_one(lay, order)
                if nl is None: break
                lay = nl; dissolved += 1
        res = None; how = None
        cands = next_wheels(wheel, lex, k_new, rng, used)
        for tries in range(2):
            for j, (_, key, ch, wword) in enumerate(cands[:12]):
                r = attach(lay, key, ch, used, lex, k_new, rng, cnt)
                if r:
                    res = (key, r); how = 'first wheel' if (j == 0 and tries == 0) else ('other wheel' if tries == 0 else 'after extra dissolve')
                    break
            if res or not cands:
                break
            nl = dissolve_one(lay, order)
            if nl is None:
                break
            lay = nl; dissolved += 1
        if res is None:
            how = 'reset' if cands else 'no next wheel'
            if not cands:
                stats['how'][how] += 1; stats['dead'] += 1
                return
            key, ch = cands[0][1], cands[0][2]
            w0 = cands[0][3]
            lay = g2.Layout(); lay.place(w0, 0, 0, 0); order[w0] = st
            r = attach(lay, key, None, used | {w0}, lex, k_new, rng, cnt)
            if r: lay = r[0]
            res = (key, (lay, [w0] + (r[1] if r else [])))
        key, (lay2, placed) = res
        lay = g2.normalize(lay2) if hasattr(g2, 'normalize') else lay2
        lay = rebuild(list(lay.words))
        for w in placed: order[w] = st
        used |= set(placed)
        wheel = key
        ok = runs_ok(lay)
        m = g2.metrics(lay, lex)
        stats.setdefault('seq', []).append((seed, st, wheel, tuple(placed), tuple(sorted(w for w, *_ in lay.words))))
        stats['how'][how] += 1
        stats['bad'] += not ok
        stats['ms'].append((time.perf_counter() - t0) * 1000)
        stats['checks'].append(cnt[0])
        stats['added'][len(placed)] += 1
        stats['box'][(m['W'], m['H'])] += 0
        stats['maxW'] = max(stats['maxW'], m['W']); stats['maxH'] = max(stats['maxH'], m['H'])
        stats['phase']['swap' if swap else f'grow to {k_new}'][how] += 1
        if seed == 1:
            stats['trace'].append(f'  stage {st}: wheel {wheel} {"swap" if swap else "grow"}, +{placed}, dissolved {dissolved}, '
                                  f'{len(lay.words)} words, box {m["W"]}x{m["H"]}, {how}')


def main():
    global GROW
    RUNS, STAGES = int(sys.argv[1]), int(sys.argv[2])
    lex = g2.Lexicon()
    if len(sys.argv) > 3 and sys.argv[3] == 'growable':
        t = time.perf_counter(); GROW = growable(lex)
        print('growable keys by length:', {k: len(v) for k, v in sorted(GROW.items())},
              f'4-letter roots kept {sum(1 for w in lex.root_list(4, 20) if "".join(sorted(w)) in GROW[4])}/{len(lex.root_list(4, 20))}',
              f'build {1000*(time.perf_counter()-t):.0f} ms')
    stats = dict(how=Counter(), bad=0, ms=[], checks=[], added=Counter(), box=Counter(), maxW=0, maxH=0,
                 phase={}, trace=[], dead=0)
    for p in ['grow to 5', 'grow to 6', 'grow to 7', 'grow to 8', 'swap']:
        stats['phase'][p] = Counter()
    for s in range(1, RUNS + 1):
        run(lex, s, STAGES, stats)
    ms = sorted(stats['ms']); ch = sorted(stats['checks'])
    n = len(ms)
    print(f'Bloom: {RUNS} runs x {STAGES} stages (4 grows to 8, then swaps); box {BOXW}x{BOXH}; open mode')
    print('  outcome per stage:', dict(stats['how']), f'; runs ended with no next wheel: {stats["dead"]}')
    for p, c in stats['phase'].items():
        print(f'    {p:10s}', dict(c))
    print('  words added per stage:', dict(sorted(stats['added'].items())))
    print(f'  rule violations after a stage (independent rescan): {stats["bad"]}')
    print(f'  per stage Python ms p50 {ms[n//2]:.1f} p95 {ms[int(n*.95)]:.1f} max {ms[-1]:.1f}; '
          f'placement checks p50 {ch[n//2]} p95 {ch[int(n*.95)]} max {ch[-1]}; max box seen {stats["maxW"]}x{stats["maxH"]}')
    print('  trace, seed 1:')
    print('\n'.join(stats['trace']))


if __name__ == '__main__':
    main()
