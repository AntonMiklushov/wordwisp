#!/usr/bin/env python3
"""Build S2 word data from raw sources (stdlib only).

Inputs (data/raw/):
  scowl-2020.12.07/final/{english,american}-words.{10..70}  (SCOWL v1, latin-1)
  enable/enable1.txt                                         (ENABLE, public domain)
  ldnoobw/en                                                 (LDNOOBW English, CC BY 4.0)
Outputs (data/):
  answers.tsv  word<TAB>scowl_level   (3..8 letters, in SCOWL<=70 AND ENABLE, not blocked)
  bonus.txt    ENABLE words 3..8 letters, not blocked
  blocked.txt  the expanded block list actually applied
  stats.txt    counts by length and cumulative level
"""
import os, re, sys

HERE = os.path.dirname(os.path.abspath(__file__))
DATA = os.path.join(HERE, '..', 'data')
RAW = os.path.join(DATA, 'raw')
LEVELS = [10, 20, 35, 40, 50, 55, 60, 70]
WORD_RE = re.compile(r'^[a-z]{3,8}$')
SUFFIXES = ['', 's', 'es', 'ed', 'ing']
# Inflection expansion false positives, reviewed by hand (S2).
ALLOW = {'spices', 'spiced', 'spicing', 'buttes', 'cocked', 'cocking'}


def read_lines(path, enc):
    with open(path, encoding=enc) as f:
        return [ln.strip() for ln in f]


def main():
    enable = {w for w in read_lines(os.path.join(RAW, 'enable', 'enable1.txt'), 'ascii')
              if WORD_RE.match(w)}
    # LDNOOBW: single tokens only, plus simple inflections. Coverage unverified.
    bad_roots = sorted({w.lower() for w in read_lines(os.path.join(RAW, 'ldnoobw', 'en'), 'utf-8')
                        if re.match(r'^[A-Za-z]+$', w)})
    blocked = set()
    for r in bad_roots:
        for suf in SUFFIXES:
            blocked.add(r + suf)
        if r.endswith('e'):
            blocked.add(r[:-1] + 'ing')
    blocked -= ALLOW
    level = {}
    for lv in LEVELS:
        for cat in ('english', 'american'):
            p = os.path.join(RAW, 'scowl-2020.12.07', 'final', '%s-words.%d' % (cat, lv))
            for w in read_lines(p, 'latin-1'):
                if WORD_RE.match(w) and w not in level:
                    level[w] = lv
    answers = sorted((w, lv) for w, lv in level.items() if w in enable and w not in blocked)
    bonus = sorted(w for w in enable if w not in blocked)
    with open(os.path.join(DATA, 'answers.tsv'), 'w') as f:
        for w, lv in answers:
            f.write('%s\t%d\n' % (w, lv))
    with open(os.path.join(DATA, 'bonus.txt'), 'w') as f:
        f.write('\n'.join(bonus) + '\n')
    with open(os.path.join(DATA, 'blocked.txt'), 'w') as f:
        f.write('\n'.join(sorted(blocked & (enable | set(level)))) + '\n')
    out = []
    out.append('roots in LDNOOBW single-token: %d; expanded block hits in ENABLE|SCOWL: %d'
               % (len(bad_roots), len(blocked & (enable | set(level)))))
    out.append('scowl<=70 3-8 letters: %d; in ENABLE: %d; answers after block: %d; bonus: %d'
               % (len(level), sum(1 for w in level if w in enable), len(answers), len(bonus)))
    out.append('cumulative answers by level x length (3..8):')
    out.append('level  ' + ' '.join('%6d' % n for n in range(3, 9)) + '   total')
    for cap in LEVELS:
        row = [sum(1 for w, lv in answers if lv <= cap and len(w) == n) for n in range(3, 9)]
        out.append('%5d  ' % cap + ' '.join('%6d' % c for c in row) + '  %6d' % sum(row))
    txt = '\n'.join(out) + '\n'
    with open(os.path.join(DATA, 'stats.txt'), 'w') as f:
        f.write(txt)
    sys.stdout.write(txt)


if __name__ == '__main__':
    main()
