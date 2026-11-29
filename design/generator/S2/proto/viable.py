#!/usr/bin/env python3
"""Build-time step: flag roots that yield a gated level for one probe seed.

Writes data/viable/<tier>_<wheel>.txt. The device generator draws roots only
from these lists (one flag bit per word in the shipped asset).
"""
import os, sys
from multiprocessing import Pool

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gen

PROBE_SEED = 0xC0FFEE
LEX = None


def init():
    global LEX
    LEX = gen.Lexicon()
    gen.ROOT_TRIES = 1


def job(a):
    tier, ws, root = a
    lv = gen.generate(LEX, tier, PROBE_SEED, wheel_size=ws, roots=[root])
    return tier, ws, root, lv['ok']


def main():
    os.environ['S2_NO_VIABLE'] = '1'
    lex = gen.Lexicon()
    jobs = []
    for t, p in gen.TIERS.items():
        for ws in range(4 if t == 'easy' else p['wheel'][0], p['wheel'][1] + 1):
            if len(sys.argv) > 1 and '%s_%d' % (t, ws) not in sys.argv[1:]:
                continue
            for r in lex.root_list(ws, p['root_cap']):
                jobs.append((t, ws, r))
    with Pool(min(14, os.cpu_count() or 2), initializer=init) as pool:
        res = pool.map(job, jobs, chunksize=16)
    out = {}
    tot = {}
    for t, ws, r, ok in res:
        tot[(t, ws)] = tot.get((t, ws), 0) + 1
        if ok:
            out.setdefault((t, ws), []).append(r)
    d = os.path.join(gen.DATA, 'viable')
    os.makedirs(d, exist_ok=True)
    for k in sorted(tot):
        rs = sorted(out.get(k, []))
        with open(os.path.join(d, '%s_%d.txt' % k), 'w') as f:
            f.write('\n'.join(rs) + '\n')
        print('%s wheel %d: %d viable of %d roots' % (k[0], k[1], len(rs), tot[k]))


if __name__ == '__main__':
    main()
