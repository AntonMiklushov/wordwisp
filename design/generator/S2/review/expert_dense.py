#!/usr/bin/env python3
"""S2 review: can S1's dense mode make blocks in Expert? Expert with min_len 4 (S1 as shipped)
vs incidental runs allowed at 3 letters (min_len 3, s3max .2), box 10x7. usage: python3 -B expert_dense.py N"""
import os, sys, time
HERE = os.path.dirname(os.path.abspath(__file__))
S1P = os.path.join(HERE, '..', '..', 'S1', 'proto')
sys.path.insert(0, os.path.join(HERE, 's1_patched')); sys.path.insert(1, S1P)
import gen_box as g
N = int(sys.argv[1])
lex, roots = g.load(os.path.join(S1P, '..', 'data', 'built'))
for L in (7, 8): roots[(35, 3, L)] = roots[(35, 4, L)]  # same list; key only carries min_len
def blocks(grid):
    H, W = len(grid), len(grid[0])
    return sum(1 for r in range(H-1) for c in range(W-1) if '.' not in (grid[r][c]+grid[r+1][c]+grid[r][c+1]+grid[r+1][c+1]))
base = dict(g.TIERS['expert'])
for label, over in (('shipped min_len4 s3max0', {}), ('min_len3 s3max.2', dict(min_len=3, s3max=0.2))):
    g.TIERS['expert'] = dict(base, **over)
    ok = blk = 0; ms = []; ex = None
    for s in range(1, N+1):
        a = time.perf_counter(); lv = g.generate_with_fallback(lex, roots, 'expert', s); ms.append((time.perf_counter()-a)*1000)
        ok += bool(lv.get('ok')); b = blocks(lv['grid']); blk += b > 0
        if b and ex is None: ex = lv
    ms.sort()
    print(f'{label}: ok {ok}/{N}, levels with 2x2 blocks {blk}/{N}, ms p50 {ms[N//2]:.0f} max {ms[-1]:.0f}')
    if ex:
        print('   e.g. seed', ex['seed'], ex['wheel'], [x['w'] for x in ex['words']])
        for r in ex['grid']: print('     ', ' '.join(r))
