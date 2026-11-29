#!/usr/bin/env python3
"""S2 review: sensitive-word scan of both corpora; S1 tier overlap by wheel length. python3 -B misc.py"""
import json, os, re
from collections import Counter, defaultdict
HERE = os.path.dirname(os.path.abspath(__file__))
S1O = os.path.join(HERE, '..', '..', 'S1', 'proto', 'out')
SENS = re.compile(r'^(molest|rape|raping|kill|murder|slave|nazi|suicid|abort|drug|opium|heroin|cocaine|corpse|gun|shoot|stab|lynch|torture|hooker|pimp|bomb|terror|abuse|incest|grope|pervert|gay|dyke|homo|retard|cripple|negro|jew|gypsy|piss|turd|crap|damn|hell|bastard|sex|nude|naked|breast|bra|virgin|whore|tit|anal|semen|sperm|urine|feces|vomit|bloody|die|dead|death)')
def scan(words_by_level):
    hits = Counter()
    for ws in words_by_level:
        for w in ws:
            if SENS.match(w): hits[w] += 1
    return hits
s1 = {t: [json.loads(l) for l in open(os.path.join(S1O, f'delivered_{t}.jsonl'))] for t in ('easy','medium','hard','expert')}
s2 = json.load(open(os.path.join(HERE, '..', 'proto', 'out', 'batch500.json')))['levels']
print('sensitive-prefix grid words, S1 (2000 levels):', dict(scan([[x['w'] for x in lv['words']] for t in s1 for lv in s1[t]]).most_common(40)))
print('sensitive-prefix grid words, S2 (2500 levels):', dict(scan([[x[0] for x in lv['words']] for lv in s2 if lv['ok']]).most_common(40)))
print('S1 by tier and wheel length: n p50, D p10/p50/p90, Lbar p50')
for t, rows in s1.items():
    by = defaultdict(list)
    for lv in rows: by[lv['wheel_len']].append(lv)
    for L, ls in sorted(by.items()):
        D = sorted(x['difficulty'] for x in ls); n = sorted(x['metrics']['n'] for x in ls); lb = sorted(x['metrics']['Lbar'] for x in ls)
        k = len(D)
        print(f'  {t:7s} wheel {L}: {k:3d} levels, n p50 {n[k//2]}, D {D[k//10]:.2f}/{D[k//2]:.2f}/{D[9*k//10]:.2f}, Lbar {lb[k//2]:.2f}')
