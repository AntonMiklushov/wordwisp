#!/usr/bin/env python3
"""S2 review, second pass (advisor-requested): python3 -B extra_checks.py
1. fully-crossed words and 2x2 blocks in S2's own corpus;
2. S2 score with cyc_open (loops minus 2x2 blocks) on S1 levels; blocks/cyc_open gate pass rates on S1 Hard/Expert;
3. the rest of S1's gates recomputed independently (hang, leaves4, tail, plural, ndup, anag_max, infl);
4. Custom Grid known-answer test: S1 Hard seed 2 shape with its own root class at cap 40;
5. determinism digests for Custom Grid (incl. decode->fill) and Bloom (print; compare across PYTHONHASHSEED)."""
import hashlib, json, os, sys
from collections import Counter
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import check_s1 as C
import custom_fill as CF
import bloom as B
g2 = CF.g2
lex = g2.Lexicon()
S1O = os.path.join(HERE, '..', '..', 'S1', 'proto', 'out')

def blocks(g):
    return sum(1 for r in range(len(g)-1) for c in range(len(g[0])-1) if '.' not in g[r][c]+g[r+1][c]+g[r][c+1]+g[r+1][c+1])

def struct(g):
    runs = C.runs_of(g); cov = Counter(p for x in runs for p in C.cells_of(*x))
    fx = sum(1 for x in runs if all(cov[p] == 2 for p in C.cells_of(*x)))
    return runs, cov, fx

# 1
d2 = json.load(open(os.path.join(HERE, '..', 'proto', 'out', 'batch500.json')))['levels']
for t in ('easy', 'medium', 'hard', 'expert'):
    ls = [l for l in d2 if l['tier'] == t and l['ok']]
    fx = [struct(l['rows'])[2] for l in ls]; bl = [blocks(l['rows']) for l in ls]
    print(f'1. S2 {t}: fully-crossed words {sum(fx)} in {sum(1 for x in fx if x)}/{len(ls)} levels; levels with 2x2 blocks {sum(1 for b in bl if b)}')
# 2 + 3
def pct(xs, q): xs = sorted(xs); return xs[min(len(xs)-1, int(q*len(xs)))]
for t in ('easy', 'medium', 'hard', 'expert'):
    T = C.TIER[t]
    rows = [json.loads(l) for l in open(os.path.join(S1O, f'delivered_{t}.jsonl'))]
    raw, adj = [], []; g_bl1 = g_bl_co1 = g_bl_co2 = 0; fails = Counter()
    for lv in rows:
        lay = g2.Layout()
        for x in lv['words']: lay.place(x['w'], x['r'], x['c'], 0 if x['d'] == 'H' else 1)
        m = g2.metrics(lay, lex); raw.append(g2.level_score(m))
        b = blocks(lv['grid']); m2 = dict(m, loops=m['loops'] - b); adj.append(g2.level_score(m2))
        co = m['loops'] - b
        g_bl1 += b >= 1; g_bl_co1 += b >= 1 and co >= 1; g_bl_co2 += b >= 1 and co >= 2
        # 3: remaining S1 gates, own implementation
        runs, cov, _ = struct(lv['grid'])
        hang = leaves4 = tail = 0
        for x in runs:
            fl = [cov[p] == 2 for p in C.cells_of(*x)]; k = sum(fl)
            if k == 1 and (fl[0] or fl[-1]): hang += 1
            if k == 1 and len(x[0]) >= 4: leaves4 += 1
            if k:
                a = fl.index(True); z = len(fl) - 1 - max(i for i, f in enumerate(fl) if f)
                tail += max(0, a-2) + max(0, z-2)
        ws = [x[0] for x in runs]
        pl = sum(1 for i in range(len(ws)) for j in range(i+1, len(ws)) if sorted([ws[i], ws[j]], key=len)[1] in (sorted([ws[i], ws[j]], key=len)[0]+'s', sorted([ws[i], ws[j]], key=len)[0]+'es'))
        def cp(a, b):
            k = 0
            while k < min(len(a), len(b)) and a[k] == b[k]: k += 1
            return k
        nd = sum(1 for i in range(len(ws)) for j in range(i+1, len(ws)) if cp(ws[i], ws[j]) >= max(3, min(len(ws[i]), len(ws[j]))-1) or sorted(ws[i]) == sorted(ws[j]))
        an = max(Counter(''.join(sorted(w)) for w in ws).values())
        S = C.size
        def infl(w):
            return (len(w) >= 4 and w.endswith('s') and (w[:-1] in S or (w.endswith('es') and w[:-2] in S) or (w.endswith('ies') and w[:-3]+'y' in S))) or \
                   (len(w) >= 5 and w.endswith('ed') and (w[:-2] in S or w[:-1] in S)) or (len(w) >= 6 and w.endswith('ing') and (w[:-3] in S or w[:-3]+'e' in S))
        inf = sum(infl(w) for w in ws) / len(ws)
        for k, bad in (('hang', hang > 0), ('leaves4', leaves4 > 1), ('tail', tail > 1), ('plural', pl > T['plural']),
                       ('ndup', nd > T['ndup']), ('anag_max', an > 2), ('infl', inf > 0.40 + 1e-9)):
            if bad and lv['ok']: fails[k] += 1
    N = len(rows)
    print(f'2. S1 {t}: S2 score p50 raw {pct(raw,.5):.0f} -> with cyc_open {pct(adj,.5):.0f} (p10 {pct(raw,.1):.0f}->{pct(adj,.1):.0f}); '
          f'blocks>=1 {g_bl1}/{N}, +cyc_open>=1 {g_bl_co1}/{N}, +cyc_open>=2 {g_bl_co2}/{N}')
    print(f'3. S1 {t}: remaining gates recomputed, ok-levels failing: {dict(fails) or "none"}')
# 4
F = CF.Filler(lex)
shape = CF.SHAPES['S1 hard 2 (dense)']
allc = F.root_classes(7, 40)
F.roots[(7, 40)] = [c for c in allc if c[0] == ''.join(sorted('roasted'))]
r = F.fill(shape, 0, cap=40, root_cap=40, max_roots=1, node_root=200000, node_total=200000)
print('4. known answer, S1 hard 2 shape, root class adeorst only, cap 40:', r['ok'], r.get('nodes'), r.get('root'),
      ' / '.join(CF.render(shape, r['words'])) if r['ok'] else r)
F.roots[(7, 40)] = allc
r = F.fill(shape, 0, cap=40, root_cap=40, max_roots=2000, node_root=4000, node_total=400000)
print('   same shape, cap 40, up to 2000 roots, any root:', r['ok'], 'roots', r.get('roots_tried'), 'nodes', r.get('nodes'))
# 5
h = hashlib.sha256()
for name, rows in CF.SHAPES.items():
    if rows is None: continue
    for s in range(5):
        for extra in (0, 1):
            if extra and max(len(x) for _, x in CF.slots_of(CF.parse(rows))[0]) >= 8: continue
            rr = F.fill(rows, s, extra=extra)
            h.update(repr((name, s, extra, rr.get('ok'), rr.get('words'))).encode())
code = CF.encode(CF.SHAPES['S1 hard 3 (dense)'], 777)
v, rows2, seed2, ok2 = CF.decode(code)
a = F.fill(CF.SHAPES['S1 hard 3 (dense)'], 777); b = F.fill(rows2, seed2)
print('5. custom fill digest', h.hexdigest()[:16], '| decode->fill identical:', a == b and ok2)
st = dict(how=Counter(), bad=0, ms=[], checks=[], added=Counter(), box=Counter(), maxW=0, maxH=0, phase={}, trace=[], dead=0)
for p in ['grow to 5', 'grow to 6', 'grow to 7', 'grow to 8', 'swap']: st['phase'][p] = Counter()
B.GROW = B.growable(lex)
for s in range(1, 21): B.run(lex, s, 12, st)
print('5. bloom digest (20 runs x 12 stages)', hashlib.sha256(repr(st['seq']).encode()).hexdigest()[:16])
dead_at = Counter((x[1]) for x in st['seq'])
