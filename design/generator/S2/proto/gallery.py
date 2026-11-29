#!/usr/bin/env python3
"""Render ../gallery.html: seeds 0,1,2 for each tier at a fixed wheel size
(easy 5, medium 6, hard 7, expert 8), plus the rejected mockup for contrast.
Seeds are not hand-picked."""
import html, os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gen
import score_mockup as SM  # noqa: E402  (prints its own report on import)

PLAN = [('easy', 5), ('medium', 6), ('hard', 7), ('expert', 8)]
SEEDS = [0, 1, 2]
HUE = {'easy': 150, 'medium': 210, 'hard': 280, 'expert': 20, 'mockup': 0}


def grid_svg(rows, hue):
    cs, gap = 30, 3
    H, W = len(rows), len(rows[0])
    w = W * (cs + gap) - gap
    h = H * (cs + gap) - gap
    out = ['<svg class="grid" viewBox="0 0 %d %d" width="%d" height="%d" role="img">' % (w, h, w, h)]
    for r, row in enumerate(rows):
        for c, ch in enumerate(row):
            x, y = c * (cs + gap), r * (cs + gap)
            if ch == '.':
                continue
            out.append('<rect x="%d" y="%d" width="%d" height="%d" rx="6" fill="hsl(%d 60%% 86%%)"/>'
                       % (x, y, cs, cs, hue))
            out.append('<text x="%d" y="%d" text-anchor="middle" dominant-baseline="central">%s</text>'
                       % (x + cs // 2, y + cs // 2 + 1, ch.upper()))
    out.append('</svg>')
    return ''.join(out)


def wheel_svg(letters, hue):
    import math
    R, r0 = 58, 38
    out = ['<svg class="wheel" viewBox="0 0 %d %d" width="%d" height="%d">' % (2 * R, 2 * R, 2 * R, 2 * R),
           '<circle cx="%d" cy="%d" r="%d" fill="hsl(%d 45%% 93%%)"/>' % (R, R, R - 2, hue)]
    n = len(letters)
    for i, ch in enumerate(letters):
        a = -math.pi / 2 + 2 * math.pi * i / n
        x, y = R + r0 * math.cos(a), R + r0 * math.sin(a)
        out.append('<circle cx="%.1f" cy="%.1f" r="13" fill="hsl(%d 55%% 80%%)"/>' % (x, y, hue))
        out.append('<text x="%.1f" y="%.1f" text-anchor="middle" dominant-baseline="central">%s</text>'
                   % (x, y + 1, ch))
    out.append('</svg>')
    return ''.join(out)


def metric_table(m, score):
    rows = [('score', '%.1f' % score), ('words', m['n']), ('crossings', m['X']),
            ('crossings/word', '%.2f' % m['cpw']), ('words with 2+ crossings', '%.0f%%' % (100 * m['multi'])),
            ('loops', m['loops']), ('fill', '%.0f%%' % (100 * m['fill'])),
            ('grid', '%dx%d' % (m['W'], m['H'])), ('dangling', m['dangling']),
            ('elbow crossings', '%d (%.0f%%)' % (m['corners'], 100 * m['corner_share'])),
            ('3-letter share', '%.0f%%' % (100 * m['share3'])), ('mean length', '%.2f' % m['mean_len']),
            ('near-dup pairs', m['dup_pairs']), ('plural pairs', m['plural_pairs']),
            ('largest anagram family', m['max_family'])]
    return '<table class="m">' + ''.join('<tr><th>%s</th><td>%s</td></tr>' % (k, v) for k, v in rows) + '</table>'


def card(title, sub, hue, rows, wheel, words, nbonus, bonus_sample, m, score, note=''):
    wl = ', '.join(w.upper() for w in sorted(words, key=lambda w: (-len(w), w)))
    return '''<section class="card" style="--h:%d">
<header><h2>%s</h2><p>%s</p></header>
<div class="row">%s%s</div>
<p class="words"><b>Grid words (%d):</b> %s</p>
<p class="bonus"><b>Bonus words:</b> %d%s</p>
%s%s</section>''' % (hue, html.escape(title), html.escape(sub), grid_svg(rows, hue), wheel_svg(wheel, hue),
                     len(words), html.escape(wl), nbonus,
                     (' &middot; e.g. ' + html.escape(', '.join(bonus_sample))) if bonus_sample else '',
                     metric_table(m, score), note)


def main():
    lex = gen.Lexicon()
    cards = []
    for tier, ws in PLAN:
        for sd in SEEDS:
            lv = gen.generate(lex, tier, sd, wheel_size=ws)
            assert lv['ok'], (tier, sd)
            errs = gen.validate(lv, lex, gen.tier_for(tier, ws))
            assert not errs, errs
            words = [w for (w, *_r) in lv['words']]
            sample = [b.upper() for b in sorted(lv['bonus'], key=lambda w: (-len(w), w))[:6]]
            cards.append(card('%s · seed %d' % (tier.capitalize(), sd),
                              'wheel %d · root %s · %.0f ms (Python)' % (ws, lv['root'].upper(), lv['ms']),
                              HUE[tier], lv['rows'], lv['wheel'], words, len(lv['bonus']), sample,
                              lv['metrics'], lv['score']))
    # mockup for contrast
    lay = gen.normalize(SM.lay) if hasattr(SM, 'lay') else None
    m = gen.metrics(lay, lex)
    s = gen.level_score(m)
    fails = {t: gen.gate(m, gen.tier_for(t, gen.TIERS[t]['wheel'][0])) for t in gen.TIERS}
    note = '<p class="fail">Fails gates: ' + html.escape('; '.join('%s: %s' % (t, ', '.join(f)) for t, f in fails.items())) + '</p>'
    bonus = [w for w in gen.spellable(lex, 'stone', 3, None, bonus=True)
             if w not in ('stone', 'notes', 'sent', 'tone', 'set', 'ton')]
    cards.append(card('Rejected mockup (for contrast)', 'design/mockup.html · wheel 5 · not generated',
                      HUE['mockup'], gen.render_rows(lay), 'STONE',
                      [t[0] for t in lay.words], len(bonus), [], m, s, note))
    page = '''<!doctype html><html lang="en"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>S2 generator gallery</title>
<style>
body{margin:0;font:15px/1.45 system-ui,sans-serif;background:#f7f6f3;color:#2b2b30}
main{max-width:1200px;margin:0 auto;padding:24px}
h1{font-size:22px;margin:0 0 4px}.lead{color:#666;margin:0 0 20px;max-width:75ch}
.cards{display:grid;grid-template-columns:repeat(auto-fill,minmax(360px,1fr));gap:16px}
.card{background:hsl(var(--h) 40%% 98%%);border:1px solid hsl(var(--h) 30%% 88%%);border-radius:14px;padding:14px 16px}
.card h2{font-size:16px;margin:0}.card header p{margin:2px 0 10px;color:#777;font-size:13px}
.row{display:flex;gap:14px;align-items:center;flex-wrap:wrap}
.grid text,.wheel text{font-weight:600;font-size:15px;fill:#33323a}
.words,.bonus{margin:8px 0 4px;font-size:13px}
table.m{border-collapse:collapse;font-size:12px;margin-top:6px;width:100%%}
table.m th{text-align:left;font-weight:500;color:#666;padding:1px 8px 1px 0}
table.m td{text-align:right;font-variant-numeric:tabular-nums}
table.m tr:nth-child(odd){background:hsl(var(--h) 30%% 95%%)}
.fail{color:#a33;font-size:12px}
</style></head><body><main>
<h1>S2 level generator · gallery</h1>
<p class="lead">Seeds 0, 1 and 2 for each tier at a fixed wheel size (Easy 5, Medium 6, Hard 7, Expert 8). Not hand-picked.
Generated by <code>proto/gen.py</code> version %s. Every level passed the independent validator. The last card is the
rejected mockup level, scored with the same metrics.</p>
<div class="cards">%s</div></main></body></html>''' % (gen.GEN_VERSION, '\n'.join(cards))
    outp = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'gallery.html')
    with open(outp, 'w') as f:
        f.write(page)
    print('wrote', os.path.normpath(outp))


if __name__ == '__main__':
    main()
