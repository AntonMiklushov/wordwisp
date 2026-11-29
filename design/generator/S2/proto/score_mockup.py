#!/usr/bin/env python3
"""Score the owner-rejected mockup level (design/mockup.html) with S2 metrics."""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gen

# Copied from design/mockup.html lines 383-388 (r, c, d: H=0, V=1).
MOCK = [('stone', 0, 0, 0), ('notes', 0, 3, 1), ('sent', 0, 0, 1),
        ('tone', 3, 0, 0), ('set', 4, 3, 0), ('ton', 4, 5, 1)]

lex = gen.Lexicon()
lay = gen.Layout()
for w in MOCK:
    x = lay.check(*w, W=99, H=99) if lay.words else 0
    assert x >= 0, ('illegal', w)
    lay.place(*w)
lay = gen.normalize(lay)
m = gen.metrics(lay, lex)
print('\n'.join('    ' + ' '.join(r) for r in gen.render_rows(lay)))
print(' '.join('%s=%s' % (k, ('%.2f' % v) if isinstance(v, float) else v) for k, v in m.items()))
print('score %.1f' % gen.level_score(m))
for t in gen.TIERS:
    print('%-7s gates failed: %s' % (t, gen.gate(m, gen.TIERS[t]) or 'none'))
