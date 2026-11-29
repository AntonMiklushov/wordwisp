#!/usr/bin/env python3
"""S2 review: independent static checks over S1's stored delivered levels.

usage: python3 -B check_s1.py  > out/check_s1.txt
Reads S1/proto/out/delivered_*.jsonl and S1/data/built/*; imports nothing from S1.
Written from scratch (own run scanner, own metrics) so S1 bugs cannot hide.
"""
import json, os, sys
from collections import Counter

HERE = os.path.dirname(os.path.abspath(__file__))
S1 = os.path.join(HERE, '..', '..', 'S1')
S2D = os.path.join(HERE, '..', 'data')
TIER = {  # copied from S1/proto/gen.py TIERS (caps, gates)
    'easy':   dict(cap=20, root_cap=20, min_len=3, n=(5, 7), s3=0.50, plural=1, ndup=2, cyc=1, X2=.5, F=.45),
    'medium': dict(cap=35, root_cap=20, min_len=3, n=(6, 9), s3=0.40, plural=1, ndup=2, cyc=2, X2=.6, F=.45),
    'hard':   dict(cap=40, root_cap=35, min_len=3, n=(8, 11), s3=0.30, plural=1, ndup=2, cyc=3, X2=.6, F=.42),
    'expert': dict(cap=50, root_cap=35, min_len=4, n=(10, 14), s3=0.0, plural=0, ndup=1, cyc=4, X2=.6, F=.40),
}
size = {}
for l in open(os.path.join(S1, 'data/built/answers.tsv')):
    w, s = l.split(); size[w] = int(s)
bonus_dict = [l.strip() for l in open(os.path.join(S1, 'data/built/bonus.txt')) if l.strip()]
enable_raw = set(l.strip() for l in open(os.path.join(S1, 'data/dl_enable/enable1.txt')) if l.strip())
s1_filter = set(l.strip() for l in open(os.path.join(S1, 'data/built/filter.txt')) if l.strip())
s2_block = set(l.strip() for l in open(os.path.join(S2D, 'blocked.txt')) if l.strip() and not l.startswith('#'))
SIZES = [10, 20, 35, 40, 50, 55, 60, 70]
from itertools import combinations
BIDX = {}
for b in bonus_dict:
    BIDX.setdefault(''.join(sorted(b)), []).append(b)


def spellable_bonus(wheel):
    out = set()
    for k in range(3, len(wheel) + 1):
        for comb in set(combinations(sorted(wheel), k)):
            out.update(BIDX.get(''.join(comb), ()))
    return out


def runs_of(g):
    H, W = len(g), len(g[0])
    out = []
    for r in range(H):
        c = 0
        while c < W:
            if g[r][c] == '.': c += 1; continue
            s = c
            while c < W and g[r][c] != '.': c += 1
            if c - s >= 2: out.append((g[r][s:c], r, s, 'H'))
    for c in range(W):
        r = 0
        while r < H:
            if g[r][c] == '.': r += 1; continue
            s = r
            while r < H and g[r][c] != '.': r += 1
            if r - s >= 2: out.append((''.join(g[k][c] for k in range(s, r)), s, c, 'V'))
    return out


def cells_of(w, r, c, d):
    return [(r, c + i) if d == 'H' else (r + i, c) for i in range(len(w))]


def spell(w, wc):
    return not (Counter(w) - wc)


def pct(xs, q):
    xs = sorted(xs); return xs[min(len(xs) - 1, int(q * len(xs)))] if xs else float('nan')


def main():
    allrows = {}
    for t in TIER:
        allrows[t] = [json.loads(l) for l in open(os.path.join(S1, f'proto/out/delivered_{t}.jsonl'))]
    for t, rows in allrows.items():
        T = TIER[t]
        err = Counter(); ex = {}
        H_hist = Counter(); blocks_lv = 0; cyc_only_blocks = 0; full_x = 0; full_x_lv = 0
        word_freq = Counter(); wheels = Counter(); wl_mix = Counter()
        blk_rar = []; out_rar = []; blk3 = [0, 0]; out3 = [0, 0]; blocked_hits = Counter()
        gate_recheck = 0; tallH = 0; n_eff = []; mstore_bad = 0
        for lv in rows:
            g = lv['grid']; H, W = len(g), len(g[0])
            def bad(k, msg):
                err[k] += 1; ex.setdefault(k, (lv['seed'], msg))
            if any(len(r) != W for r in g): bad('ragged', '')
            runs = runs_of(g)
            decl = sorted((x['w'], x['r'], x['c'], x['d']) for x in lv['words'])
            if sorted(runs) != decl: bad('runs!=declared', (sorted(runs), decl))
            words = [x[0] for x in runs]
            if len(set(words)) != len(words): bad('dup word', words)
            cellset = {(r, c) for r in range(H) for c in range(W) if g[r][c] != '.'}
            cov = Counter(p for x in runs for p in cells_of(*x))
            if set(cov) != cellset: bad('uncovered cell', '')
            # connectivity
            st = [min(cellset)]; seen = {st[0]}
            while st:
                r, c = st.pop()
                for q in ((r+1, c), (r-1, c), (r, c+1), (r, c-1)):
                    if q in cellset and q not in seen: seen.add(q); st.append(q)
            if len(seen) != len(cellset): bad('disconnected', '')
            wc = Counter(lv['wheel'])
            if sorted(lv['wheel']) != sorted(lv['root']): bad('wheel!=root letters', lv['wheel'])
            if size.get(lv['root'], 99) > T['root_cap']: bad('root over root_cap', (lv['root'], size.get(lv['root'])))
            if lv['root'] not in words: bad('root not in grid', lv['root'])
            for w in words:
                if not spell(w, wc): bad('unspellable', w)
                if w not in size: bad('not in answers', w)
                elif size[w] > T['cap']: bad('over tier cap', (w, size[w]))
                if len(w) < T['min_len']: bad('under min_len', w)
                if w not in enable_raw: bad('not in ENABLE', w)
                if w in s2_block or w in s1_filter: blocked_hits[w] += 1
                word_freq[w] += 1
            exp_bonus = [b for b in spellable_bonus(lv['wheel']) if b not in set(words)]
            if sorted(lv['bonus']) != sorted(exp_bonus): bad('bonus != (ENABLE spellable - grid)',
                                                            (set(lv['bonus']) ^ set(exp_bonus)))
            if set(lv['bonus']) & set(words): bad('bonus overlaps grid', '')
            for b in lv['bonus']:
                if b in s2_block: blocked_hits['bonus:' + b] += 1
            for rc in lv.get('reveal', []):
                if tuple(rc) not in cellset: bad('reveal on empty', rc)
                elif cov[tuple(rc)] != 2: bad('reveal not crossing', rc)
            # structure
            n = len(runs); C = sum(1 for v in cov.values() if v == 2)
            if any(v > 2 for v in cov.values()): bad('cell in >2 words', '')
            cyc = C - n + 1
            sq = [(r, c) for (r, c) in cellset if {(r+1, c), (r, c+1), (r+1, c+1)} <= cellset]
            if sq: blocks_lv += 1
            if cyc >= T['cyc'] and cyc - len(sq) < T['cyc']: cyc_only_blocks += 1
            sqcells = {q for (r, c) in sq for q in ((r, c), (r+1, c), (r, c+1), (r+1, c+1))}
            fx = [x for x in runs if all(cov[p] == 2 for p in cells_of(*x))]
            full_x += len(fx); full_x_lv += bool(fx); n_eff.append(n - len(fx))
            for x in runs:
                inb = any(p in sqcells for p in cells_of(*x))
                (blk_rar if inb else out_rar).append(SIZES.index(size.get(x[0], 70)))
                b = blk3 if inb else out3
                b[0] += len(x[0]) == 3; b[1] += 1
            H_hist[min(H, W)] += 1  # rows after transpose = smaller side (W >= H)
            tallH += min(H, W) >= 8
            # recompute S1 gates independently (X2, F, cyc, n, s3)
            X2 = sum(1 for x in runs if sum(cov[p] == 2 for p in cells_of(*x)) >= 2) / n
            F = len(cellset) / (H * W)
            s3 = sum(len(w) == 3 for w in words) / n
            fails = []
            if not (T['n'][0] <= n <= T['n'][1]): fails.append('n')
            if cyc < T['cyc']: fails.append('cyc')
            if X2 < T['X2']: fails.append('X2')
            if F < T['F'] - 1e-9: fails.append('F')
            if s3 > T['s3'] + 1e-9: fails.append('s3')
            if lv['ok'] and fails: gate_recheck += 1; ex.setdefault('gate recheck', (lv['seed'], fails))
            sm = lv['metrics']
            if sm['cyc'] != cyc or abs(sm['F'] - F) > 1e-9 or sm['n'] != n: mstore_bad += 1
            wheels[''.join(sorted(lv['wheel']))] += 1
            wl_mix[lv['wheel_len']] += 1
        N = len(rows)
        print(f'== {t}: {N} delivered levels, ok={sum(r["ok"] for r in rows)}')
        print('  rule/accounting errors:', dict(err) or 'none')
        for k, v in ex.items(): print('    e.g.', k, v)
        print(f'  S1 gates recomputed independently: {gate_recheck} ok-levels fail; stored metrics mismatch {mstore_bad}')
        print(f'  levels with >=1 filled 2x2 block: {blocks_lv}/{N}; pass cyc gate only via 2x2 blocks: {cyc_only_blocks}/{N}')
        print(f'  fully-crossed words (every cell shared): {full_x} words in {full_x_lv}/{N} levels;'
              f' effective n p10/p50 {pct(n_eff,.1)}/{pct(n_eff,.5)}')
        if blk_rar:
            print(f'  rarity (SCOWL size idx) mean: block words {sum(blk_rar)/len(blk_rar):.2f} (n={len(blk_rar)}), '
                  f'others {sum(out_rar)/max(1,len(out_rar)):.2f} (n={len(out_rar)}); 3-letter share block '
                  f'{blk3[0]/max(1,blk3[1]):.2f} vs others {out3[0]/max(1,out3[1]):.2f}')
        print('  rows (smaller side) histogram:', dict(sorted(H_hist.items())), f'>=8 rows: {tallH}/{N}')
        print('  wheel length mix delivered:', dict(sorted(wl_mix.items())),
              f'; distinct wheels {len(wheels)}, max repeats {wheels.most_common(1)}')
        print('  blocked-list hits (S2 blocked or S1 filter):', dict(blocked_hits) or 'none')
        odd = [(w, c, size[w]) for w, c in word_freq.most_common() if size.get(w, 0) >= 35][:25]
        print('  most frequent grid words with SCOWL size >= 35:', odd)
        print('  top grid words:', word_freq.most_common(12))
    for w in ('pis', 'haler', 'fer', 'genii', 'redid', 'turds', 'jabots'):
        tiers = [t for t in allrows if any(w in [x['w'] for x in lv['words']] for lv in allrows[t])]
        print(f'  word {w}: SCOWL size {size.get(w)}, in S1 grids of tiers {tiers}')


if __name__ == '__main__':
    main()
