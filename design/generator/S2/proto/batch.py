#!/usr/bin/env python3
"""Run N seeds per tier in parallel, validate every level, summarise.

usage: batch.py N [out.json] [tiers...]
Times are Python wall-clock per level (dictionary load excluded), measured in
worker processes; they are not phone timings.
"""
import json, os, sys, hashlib
from multiprocessing import Pool

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gen

LEX = None


def init():
    global LEX
    LEX = gen.Lexicon()


def job(a):
    tier, seed = a
    real = 'easy' if tier == 'easy4' else tier
    lv = gen.generate(LEX, real, seed, wheel_size=4 if tier == 'easy4' else None)
    lv['tier'] = tier
    if lv['ok']:
        lv['errors'] = gen.validate(lv, LEX, gen.tier_for(real, lv['wheel_size']))
        lv['n_bonus'] = len(lv['bonus'])
        del lv['bonus']
        lv['words'] = [list(x) for x in lv['words']]
    return lv


def pct(xs, p):
    xs = sorted(xs)
    if not xs:
        return float('nan')
    k = min(len(xs) - 1, max(0, int(round(p / 100.0 * (len(xs) - 1)))))
    return xs[k]


def summarize(levels, tier):
    ok = [l for l in levels if l['ok']]
    out = []
    out.append('## %s: %d/%d ok (%.1f%%), validator errors in %d levels' % (
        tier, len(ok), len(levels), 100.0 * len(ok) / len(levels),
        sum(1 for l in ok if l['errors'])))
    by_ws = {}
    for l in levels:
        a = by_ws.setdefault(l['wheel_size'], [0, 0])
        a[0] += 1; a[1] += 1 if l['ok'] else 0
    out.append('  success by wheel size: ' + ', '.join(
        '%d: %d/%d' % (k, v[1], v[0]) for k, v in sorted(by_ws.items())))
    ms = [l['ms'] for l in levels]
    ch = [l['checks'] for l in levels]
    out.append('  python ms/level p50 %.0f p90 %.0f max %.0f | placement checks p50 %d p90 %d max %d' % (
        pct(ms, 50), pct(ms, 90), max(ms), pct(ch, 50), pct(ch, 90), max(ch)))
    keys = ['n', 'cpw', 'multi', 'loops', 'fill', 'dangling', 'corner_share', 'share3',
            'mean_len', 'dup_pairs', 'plural_pairs', 'infl_share', 'mean_level', 'W', 'H']
    for ws in sorted(by_ws):
        sub = [l for l in ok if l['wheel_size'] == ws]
        if sub:
            out.append('  wheel %d: n=%d score p50 %.1f loops mean %.2f cpw mean %.2f' % (
                ws, len(sub), pct([l['score'] for l in sub], 50),
                sum(l['metrics']['loops'] for l in sub) / len(sub),
                sum(l['metrics']['cpw'] for l in sub) / len(sub)))
    out.append('  metric          p10    p50    p90   mean')
    for k in keys + ['score', 'n_bonus', 'n_cands']:
        xs = [l['metrics'][k] if k in l['metrics'] else l[k] for l in ok] if ok else []
        if not xs:
            continue
        out.append('  %-12s %6.2f %6.2f %6.2f %6.2f' % (k, pct(xs, 10), pct(xs, 50), pct(xs, 90),
                                                      sum(xs) / len(xs)))
    roots = {}
    for l in ok:
        roots[l['root']] = roots.get(l['root'], 0) + 1
    top = sorted(roots.items(), key=lambda kv: (-kv[1], kv[0]))[:3]
    out.append('  distinct roots %d of %d ok; most repeated %s' % (len(roots), len(ok), top))
    letters = {}
    for l in ok:
        for ch in l['root']:
            letters[ch] = letters.get(ch, 0) + 1
    tot = sum(letters.values()) or 1
    out.append('  wheel letter share: ' + ' '.join('%s%.0f' % (k, 100.0 * v / tot) for k, v in
                                                  sorted(letters.items(), key=lambda kv: -kv[1])[:10]))
    fails = {}
    for l in levels:
        if not l['ok']:
            for k, v in l['fails'].items():
                fails[k] = fails.get(k, 0) + v
    if fails:
        out.append('  gate failures in failed levels: %s' % sorted(fails.items(), key=lambda kv: -kv[1]))
    return '\n'.join(out)


def main():
    n = int(sys.argv[1])
    outp = sys.argv[2] if len(sys.argv) > 2 else None
    tiers = sys.argv[3:] or (list(gen.TIERS) + ['easy4'])
    jobs = [(t, s) for t in tiers for s in range(n)]
    with Pool(int(os.environ.get('S2_WORKERS', min(14, os.cpu_count() or 2))), initializer=init) as p:
        res = p.map(job, jobs, chunksize=4)
    by = {}
    for lv in res:
        by.setdefault(lv['tier'], []).append(lv)
    txt = []
    for t in tiers:
        txt.append(summarize(by[t], t))
    dig = hashlib.sha256(json.dumps([[l['tier'], l['seed'], l.get('rows'), l.get('wheel')]
                                     for l in res], sort_keys=True).encode()).hexdigest()
    txt.append('determinism digest (tier, seed, rows, wheel): %s' % dig)
    txt.append('roots viable/available: ' + ', '.join(
        '%s/%d=%d/%d' % (t, ws, len(LEX_main().viable.get((t, ws), [])),
                         len(LEX_main().root_list(ws, gen.TIERS[t]['root_cap'])))
        for t in gen.TIERS for ws in range(4 if t == 'easy' else gen.TIERS[t]['wheel'][0],
                                           gen.TIERS[t]['wheel'][1] + 1)))
    s = '\n'.join(txt)
    print(s)
    if outp:
        with open(outp, 'w') as f:
            json.dump(dict(summary=s, levels=res), f)


_LM = None


def LEX_main():
    global _LM
    if _LM is None:
        _LM = gen.Lexicon()
    return _LM


if __name__ == '__main__':
    main()
