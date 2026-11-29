#!/usr/bin/env python3
"""S2 review: S1 determinism under shuffled call order + same-machine timing of S1 and S2.

usage: PYTHONHASHSEED=<k> python3 -B det_time.py N
- Regenerates N seeds per tier of S1 via generate_with_fallback in a shuffled
  interleaved order (exposes call-order state such as rich_cache / INFL global)
  and compares a content hash with S1's stored delivered_*.jsonl rows.
- Times S1 and S2 single-process on the same machine, one after the other.
"""
import hashlib, json, os, sys, time, random
import cProfile, pstats, io

HERE = os.path.dirname(os.path.abspath(__file__))
S1P = os.path.join(HERE, '..', '..', 'S1', 'proto')
S2P = os.path.join(HERE, '..', 'proto')
N = int(sys.argv[1])

sys.path.insert(0, S1P)
import gen as g1
import validate  # S1 gen imports it lazily
sys.path.pop(0); del sys.modules['gen']
sys.path.insert(0, S2P)
import gen as g2
sys.path.pop(0)

KEYS = ('wheel', 'grid', 'words', 'bonus', 'reveal', 'ok')


def h(lv):
    return hashlib.sha256(json.dumps({k: lv.get(k) for k in KEYS}, sort_keys=True).encode()).hexdigest()[:16]


stored = {}
for t in g1.TIERS:
    for l in open(os.path.join(S1P, 'out', f'delivered_{t}.jsonl')):
        r = json.loads(l)
        stored[(t, r['seed'])] = h(r)

lex1, roots1 = g1.load(os.path.join(S1P, '..', 'data', 'built'))
lex2 = g2.Lexicon()
jobs = [(t, s) for t in g1.TIERS for s in range(1, N + 1)]
random.Random(int(os.environ.get('PYTHONHASHSEED', '0') or 0) + 7).shuffle(jobs)
mism = []
t1 = {t: [] for t in g1.TIERS}
c1 = {t: [] for t in g1.TIERS}
for t, s in jobs:
    a = time.perf_counter()
    lv = g1.generate_with_fallback(lex1, roots1, t, s)
    t1[t].append((time.perf_counter() - a) * 1000)
    c1[t].append(lv['checks'])
    if h(lv) != stored[(t, s)]:
        mism.append((t, s))
print(f'S1 shuffled-order regen of {len(jobs)} levels vs stored delivered rows: {len(mism)} mismatches {mism[:10]}')

t2 = {t: [] for t in g2.TIERS}
c2 = {t: [] for t in g2.TIERS}
for t in g2.TIERS:
    for s in range(1, N + 1):
        a = time.perf_counter()
        lv = g2.generate(lex2, t, s)
        t2[t].append((time.perf_counter() - a) * 1000)
        c2[t].append(lv['checks'])


def pct(xs, q):
    xs = sorted(xs); return xs[min(len(xs) - 1, int(q * len(xs)))]


print('single process, same machine, seeds 1..%d; ms p50/p90/max; checks p50/max' % N)
for t in g1.TIERS:
    print(f'  {t:7s} S1 {pct(t1[t],.5):6.0f}/{pct(t1[t],.9):6.0f}/{max(t1[t]):6.0f} ms  {pct(c1[t],.5):>8}/{max(c1[t]):>8} chk'
          f' | S2 {pct(t2[t],.5):5.0f}/{pct(t2[t],.9):5.0f}/{max(t2[t]):5.0f} ms  {pct(c2[t],.5):>7}/{max(c2[t]):>7} chk'
          f' | us/check S1 {1000*sum(t1[t])/sum(c1[t]):.1f} S2 {1000*sum(t2[t])/sum(c2[t]):.1f}')

# where does S1's time go? profile expert seeds 1..5
pr = cProfile.Profile(); pr.enable()
for s in range(1, 6):
    g1.generate_with_fallback(lex1, roots1, 'expert', s)
pr.disable()
st = pstats.Stats(pr); tot = st.total_tt
rows = []
for (f, ln, fn), (cc, nc, tt, ct, callers) in st.stats.items():
    if fn in ('check', 'metrics', 'copy', 'spellable', 'richness', 'layout_search', 'apply', 'caps_ok', 'level_score', 'key', 'rows', 'scan'):
        rows.append((fn, os.path.basename(f), nc, tt, ct))
print(f'S1 expert seeds 1-5 profile: total {tot:.2f}s; function: calls, self s, cumulative s')
for r in sorted(rows, key=lambda r: -r[4]):
    print(f'  {r[0]:13s} {r[1]:12s} {r[2]:>9} {r[3]:7.2f} {r[4]:7.2f}')
