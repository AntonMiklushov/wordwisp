#!/usr/bin/env python3
"""S2 level generator prototype (stdlib only, deterministic from seed).

Pipeline: pick wheel (root word) -> candidate words (anagram-key index over
sub-multisets) -> crossings-first randomized greedy layout, R restarts ->
prune dangling leaves -> metrics -> gates -> keep best score.
No wall-clock cutoffs: every loop is bounded by fixed counts.
"""
import os, sys, time

HERE = os.path.dirname(os.path.abspath(__file__))
DATA = os.path.join(HERE, '..', 'data')
MASK64 = (1 << 64) - 1
GEN_VERSION = 's2-proto-3'


class SplitMix64:
    def __init__(self, seed):
        self.s = seed & MASK64

    def next(self):
        self.s = (self.s + 0x9E3779B97F4A7C15) & MASK64
        z = self.s
        z = ((z ^ (z >> 30)) * 0xBF58476D1CE4E5B9) & MASK64
        z = ((z ^ (z >> 27)) * 0x94D049BB133111EB) & MASK64
        return z ^ (z >> 31)

    def below(self, n):
        return self.next() % n

    def unit(self):
        return (self.next() >> 11) / 9007199254740992.0


# ---------------------------------------------------------------- tiers
# n: grid-word range. cap: SCOWL size cap for grid words. root_cap: cap for
# the wheel's root word. W x H: max bounding box (W >= H, portrait grid area).
TIERS = {
    'easy': dict(salt=0x1E, wheel=(5, 5), cap=int(os.environ.get('S2_EASY_CAP', '35')), root_cap=20, minlen=3, n=(4, 7),
                 W=7, H=7, fam_cap=1, dup_cap=2, plural_cap=2, share3_max=0.5,
                 cpw_min=1.5, multi_min=0.25, dangle_max=2, rarity_pref=-1.0, infl_max=0.5,
                 n_by_wheel={4: (3, 5), 5: (4, 7)}, score_min=50.0,
                 loops_min=1, seed_cycle=True, over_by_wheel={4: dict(loops_min=0, score_min=0.0, fam_cap=2)}),
    'medium': dict(salt=0x2E, wheel=(6, 6), cap=35, root_cap=int(os.environ.get('S2_MED_ROOTCAP', '35')), minlen=3, n=(6, 9),
                   W=8, H=8, fam_cap=1, dup_cap=1, plural_cap=1, share3_max=0.34,
                   cpw_min=1.7, multi_min=0.4, dangle_max=1, rarity_pref=-0.5, score_min=42.0, loops_min=1, infl_max=0.34),
    'hard': dict(salt=0x3E, wheel=(6, 7), cap=40, root_cap=35, minlen=3, n=(8, 12),
                 W=9, H=9, fam_cap=1, dup_cap=1, plural_cap=1, share3_max=0.25,
                 cpw_min=1.8, multi_min=0.45, dangle_max=1, rarity_pref=0.0, score_min=45.0, loops_min=1, infl_max=0.34),
    'expert': dict(salt=0x4E, wheel=(7, 8), cap=50, root_cap=50, minlen=4, n=(10, 14),
                   W=10, H=10, fam_cap=1, dup_cap=0, plural_cap=0, share3_max=0.0,
                   cpw_min=1.8, multi_min=0.45, dangle_max=1, rarity_pref=0.25, score_min=50.0, loops_min=2, infl_max=0.3),
}
CORNER_MAX = 0.5     # share of crossings that are end-to-end "elbows" (staircase look)
ROOT_TRIES = int(os.environ.get('S2_ROOT_TRIES', '6'))     # wheels tried per level
RESTARTS = 16       # layout restarts per wheel
PICK_TOP = 3        # randomized choice among top placements
W_GROW = float(os.environ.get('S2_W_GROW', '0.6'))
W_CORNER = float(os.environ.get('S2_W_CORNER', '2.0'))


# ---------------------------------------------------------------- lexicon
class Lexicon:
    def __init__(self, data_dir=DATA):
        self.level = {}
        with open(os.path.join(data_dir, 'answers.tsv')) as f:
            for ln in f:
                w, lv = ln.split('\t')
                self.level[w] = int(lv)
        self.by_key = {}
        for w in sorted(self.level):
            self.by_key.setdefault(''.join(sorted(w)), []).append(w)
        self.bonus_by_key = {}
        with open(os.path.join(data_dir, 'bonus.txt')) as f:
            self.enable = [ln.strip() for ln in f if ln.strip()]
        self.enable_set = frozenset(self.enable)
        for w in self.enable:
            self.bonus_by_key.setdefault(''.join(sorted(w)), []).append(w)
        self.roots = {}  # (len, cap) -> sorted list, non-plural roots
        self.viable = {}  # (tier, len) -> sorted list, precomputed by viable.py
        for t in TIERS:
            for n in range(4, 9):
                p = os.path.join(data_dir, 'viable', '%s_%d.txt' % (t, n))
                if os.path.exists(p) and os.environ.get('S2_NO_VIABLE') != '1':
                    with open(p) as f:
                        self.viable[(t, n)] = [ln.strip() for ln in f if ln.strip()]

    def inflected(self, w):
        """Plural (-s/-es/-ies) or past (-ed/-ied/doubled) of another answer word."""
        L = self.level
        if w.endswith('s') and (w[:-1] in L or (w.endswith('es') and w[:-2] in L)
                                or (w.endswith('ies') and w[:-3] + 'y' in L)):
            return True
        if w.endswith('ed') and (w[:-2] in L or w[:-1] in L
                                 or (w.endswith('ied') and w[:-3] + 'y' in L)
                                 or (len(w) > 4 and w[-3] == w[-4] and w[:-3] in L)):
            return True
        return False

    def root_list(self, n, cap):
        k = (n, cap)
        if k not in self.roots:
            out = []
            for w in sorted(self.level):
                if len(w) != n or self.level[w] > cap:
                    continue
                if self.inflected(w) and w.endswith('s'):
                    continue  # plural roots seed S-heavy, pair-heavy wheels
                if w.count('s') > 1:
                    continue  # two S letters let every noun pluralize
                out.append(w)
            self.roots[k] = out
        return self.roots[k]


def sub_keys(letters, minlen):
    """All distinct sorted sub-multisets of `letters` with size >= minlen."""
    s = ''.join(sorted(letters))
    distinct = sorted(set(s))
    counts = [s.count(ch) for ch in distinct]
    out = []

    def rec(i, acc):
        if i == len(distinct):
            if len(acc) >= minlen:
                out.append(acc)
            return
        for k in range(counts[i] + 1):
            rec(i + 1, acc + distinct[i] * k)
    rec(0, '')
    return sorted(out)


def spellable(lex, letters, minlen, cap=None, bonus=False):
    idx = lex.bonus_by_key if bonus else lex.by_key
    out = []
    for k in sub_keys(letters, minlen):
        for w in idx.get(k, ()):
            if cap is None or lex.level[w] <= cap:
                out.append(w)
    return sorted(out, key=lambda w: (-len(w), w))


# ---------------------------------------------------------------- variety
INFL = ('s', 'es', 'ed', 'd', 'ing', 'er', 'r', 'ers', 'ly', 'y')


def is_plural_pair(a, b):
    s, l = (a, b) if len(a) <= len(b) else (b, a)
    return l == s + 's' or l == s + 'es' or (s.endswith('y') and l == s[:-1] + 'ies')


def is_near_dup(a, b):
    s, l = (a, b) if len(a) <= len(b) else (b, a)
    for suf in INFL:
        if l == s + suf:
            return True
    if s.endswith('e') and l in (s[:-1] + 'ing', s[:-1] + 'ion'):
        return True
    if s.endswith('y') and l in (s[:-1] + 'ies', s[:-1] + 'ied'):
        return True
    if l in (s + s[-1] + 'ing', s + s[-1] + 'ed', s + s[-1] + 'er'):
        return True
    p = 0
    while p < len(s) and s[p] == l[p]:
        p += 1
    return p >= 4 and p >= len(s) - 1


# ---------------------------------------------------------------- layout
class Layout:
    __slots__ = ('cells', 'dirs', 'words', 'minr', 'maxr', 'minc', 'maxc', 'by_letter', 'ends')

    def __init__(self):
        self.cells = {}      # (r,c) -> letter
        self.dirs = {}       # (r,c) -> bitmask 1=H 2=V
        self.words = []      # (word, r, c, d) d: 0=H 1=V
        self.minr = self.minc = 10 ** 9
        self.maxr = self.maxc = -10 ** 9
        self.by_letter = {}  # letter -> list of cells (insertion order)
        self.ends = set()    # first/last cells of placed words

    def copy(self):
        o = Layout()
        o.cells = dict(self.cells); o.dirs = dict(self.dirs); o.words = list(self.words)
        o.minr, o.maxr, o.minc, o.maxc = self.minr, self.maxr, self.minc, self.maxc
        o.by_letter = {k: list(v) for k, v in self.by_letter.items()}
        o.ends = set(self.ends)
        return o

    def check(self, w, r, c, d, W, H):
        """Return crossings (>=0) if legal, else -1."""
        dr, dc = (0, 1) if d == 0 else (1, 0)
        L = len(w)
        cells = self.cells
        if (r - dr, c - dc) in cells or (r + dr * L, c + dc * L) in cells:
            return -1
        bit = 1 << d
        x = 0
        for i in range(L):
            p = (r + dr * i, c + dc * i)
            ch = cells.get(p)
            if ch is not None:
                if ch != w[i] or self.dirs[p] & bit:
                    return -1
                x += 1
            else:
                if (p[0] + dc, p[1] + dr) in cells or (p[0] - dc, p[1] - dr) in cells:
                    return -1
        if self.words:
            r2, c2 = r + dr * (L - 1), c + dc * (L - 1)
            h = max(self.maxr, r2) - min(self.minr, r) + 1
            wd = max(self.maxc, c2) - min(self.minc, c) + 1
            if max(h, wd) > W or min(h, wd) > H:
                return -1
        return x

    def place(self, w, r, c, d):
        dr, dc = (0, 1) if d == 0 else (1, 0)
        for i in range(len(w)):
            p = (r + dr * i, c + dc * i)
            if p not in self.cells:
                self.cells[p] = w[i]
                self.dirs[p] = 0
                self.by_letter.setdefault(w[i], []).append(p)
            self.dirs[p] |= 1 << d
        self.words.append((w, r, c, d))
        self.ends.add((r, c)); self.ends.add((r + dr * (len(w) - 1), c + dc * (len(w) - 1)))
        self.minr = min(self.minr, r); self.minc = min(self.minc, c)
        self.maxr = max(self.maxr, r + dr * (len(w) - 1))
        self.maxc = max(self.maxc, c + dc * (len(w) - 1))

    def rebuild(self, words):
        o = Layout()
        for t in words:
            o.place(*t)
        return o


def word_cells(w, r, c, d):
    dr, dc = (0, 1) if d == 0 else (1, 0)
    return [(r + dr * i, c + dc * i) for i in range(len(w))]


def crossing_profile(lay):
    """Per word: list of crossing indices (cells used by both directions)."""
    out = []
    for (w, r, c, d) in lay.words:
        idx = [i for i, p in enumerate(word_cells(w, r, c, d)) if lay.dirs[p] == 3]
        out.append(idx)
    return out


def tail_of(L, idx):
    if not idx:
        return L
    return max(idx[0], L - 1 - idx[-1])


def is_dangling(L, idx):
    t = tail_of(L, idx)
    return t >= 2 and 2 * t > L     # more than half of the word hangs past its crossings


# ---------------------------------------------------------------- metrics
def metrics(lay, lex):
    words = [t[0] for t in lay.words]
    n = len(words)
    prof = crossing_profile(lay)
    X = sum(1 for v in lay.dirs.values() if v == 3)
    cells = len(lay.cells)
    h = lay.maxr - lay.minr + 1
    wd = lay.maxc - lay.minc + 1
    W, H = max(h, wd), min(h, wd)
    corners = 0
    for p, v in lay.dirs.items():
        if v != 3:
            continue
        ends = 0
        for (w, r, c, d), idx in zip(lay.words, prof):
            cs = word_cells(w, r, c, d)
            if p == cs[0] or p == cs[-1]:
                ends += 1
        if ends == 2:
            corners += 1
    lens = [len(w) for w in words]
    dup = plural = 0
    for i in range(n):
        for j in range(i + 1, n):
            if is_near_dup(words[i], words[j]):
                dup += 1
            if is_plural_pair(words[i], words[j]):
                plural += 1
    fams = {}
    for w in words:
        k = ''.join(sorted(w))
        fams[k] = fams.get(k, 0) + 1
    m = dict(
        n=n, X=X, cells=cells, W=W, H=H,
        cpw=2.0 * X / n,
        multi=sum(1 for v in prof if len(v) >= 2) / n,
        loops=X - n + 1,
        fill=cells / float(W * H),
        dangling=sum(1 for w, v in zip(words, prof) if is_dangling(len(w), v)),
        corners=corners,
        corner_share=corners / float(X) if X else 1.0,
        share3=sum(1 for L in lens if L == 3) / n,
        mean_len=sum(lens) / float(n),
        long5=sum(1 for L in lens if L >= 5),
        dup_pairs=dup, plural_pairs=plural,
        max_family=max(fams.values()),
        mean_level=sum(lex.level[w] for w in words) / float(n),
        infl_share=sum(1 for w in words if lex.inflected(w)) / float(n),
    )
    m['aspect'] = m['W'] / float(m['H'])
    return m


def clamp01(x):
    return 0.0 if x < 0 else 1.0 if x > 1 else x


W_COUNT = float(os.environ.get('S2_W_COUNT', '0'))
W_INFL = 2.0         # placement penalty for plural/past-tense filler words


def level_score(m):
    """0..100-ish. Rewards interlock and compactness, punishes tails/corners/dupes."""
    t_cpw = clamp01((m['cpw'] - 1.5) / 1.0)            # 1.5 -> 0, 2.5 -> 1
    t_multi = m['multi']
    t_loops = clamp01(m['loops'] / max(1.0, m['n'] / 3.0))
    t_fill = clamp01((m['fill'] - 0.30) / 0.25)        # 0.30 -> 0, 0.55 -> 1
    t_len = clamp01((m['mean_len'] - 3.5) / 2.0)       # 3.5 -> 0, 5.5 -> 1
    t_aspect = 1.0 if m['aspect'] <= 1.5 else clamp01(1.0 - (m['aspect'] - 1.5))
    s = 100.0 * (0.25 * t_cpw + 0.20 * t_multi + 0.15 * t_loops + 0.15 * t_fill
                 + 0.15 * t_len + 0.10 * t_aspect)
    s -= 30.0 * m['dangling'] / m['n']
    s -= 20.0 * m['corner_share']
    s -= 15.0 * m['dup_pairs'] / m['n']
    s += W_COUNT * min(m['n'], 14) / 14.0     # more words = richer level
    return s


def gate(m, t):
    """Return list of failed gate names (empty = pass)."""
    f = []
    if not (t['n'][0] <= m['n'] <= t['n'][1]): f.append('n')
    if m['W'] > t['W'] or m['H'] > t['H']: f.append('bbox')
    if m['cpw'] < t['cpw_min']: f.append('cpw')
    if m['multi'] < t['multi_min']: f.append('multi')
    if m['dangling'] > t['dangle_max']: f.append('dangling')
    if m['share3'] > t['share3_max'] + 1e-9: f.append('share3')
    if m['dup_pairs'] > t['dup_cap']: f.append('dup')
    if m['plural_pairs'] > t['plural_cap']: f.append('plural')
    if m['max_family'] > t['fam_cap']: f.append('family')
    if m['loops'] < t['loops_min']: f.append('loops')
    if m['corner_share'] > CORNER_MAX + 1e-9: f.append('corners')
    if m['infl_share'] > t['infl_max'] + 1e-9: f.append('inflected')
    if level_score(m) < t.get('score_min', 0.0): f.append('score')
    return f


# ---------------------------------------------------------------- search
class Counter:
    checks = 0


def allowed(w, placed, t):
    fam = ''.join(sorted(w))
    nf = sum(1 for p in placed if ''.join(sorted(p)) == fam)
    if nf >= t['fam_cap']:
        return False
    return True


def pair_counts(w, placed):
    d = pl = 0
    for p in placed:
        if is_near_dup(w, p): d += 1
        if is_plural_pair(w, p): pl += 1
    return d, pl


def build_once(root, cands, lex, t, rng, cnt):
    lay = Layout()
    lay.place(root, 0, 0, 0)
    placed = [root]
    target = t['n'][0] + rng.below(t['n'][1] - t['n'][0] + 1)
    dup = pl = 0
    n3 = 0
    # per-restart word preference jitter keeps restarts diverse
    pref = {}
    lvls = sorted(set(lex.level[w] for w in cands))
    for w in cands:
        rank = lvls.index(lex.level[w]) / float(max(1, len(lvls) - 1))
        pref[w] = t['rarity_pref'] * rank + 1.5 * rng.unit() - (W_INFL if lex.inflected(w) else 0.0)
    if t.get('seed_cycle') or os.environ.get('S2_SEED_ALL') == '1':
        seed_rectangle(lay, placed, root, cands, pref, t, rng, cnt)
        n3 = sum(1 for w in placed if len(w) == 3)
        dup = sum(1 for i in range(len(placed)) for j in range(i + 1, len(placed))
                  if is_near_dup(placed[i], placed[j]))
        pl = sum(1 for i in range(len(placed)) for j in range(i + 1, len(placed))
                 if is_plural_pair(placed[i], placed[j]))
    for _step in range(t['n'][1] + 4):
        if len(placed) >= target:
            break
        opts = []
        placed_set = set(placed)
        for w in cands:
            if w in placed_set or not allowed(w, placed, t):
                continue
            dd, pp = pair_counts(w, placed)
            if dup + dd > t['dup_cap'] or pl + pp > t['plural_cap']:
                continue
            if len(w) == 3 and (n3 + 1) > t['share3_max'] * target + 1e-9:
                continue
            seen = set()
            for i, ch in enumerate(w):
                for (r0, c0) in lay.by_letter.get(ch, ()):
                    dm = lay.dirs[(r0, c0)]
                    if dm == 3:
                        continue
                    d = 1 if dm == 1 else 0
                    r, c = (r0 - i, c0) if d == 1 else (r0, c0 - i)
                    key = (r, c, d)
                    if key in seen:
                        continue
                    seen.add(key)
                    cnt.checks += 1
                    x = lay.check(w, r, c, d, t['W'], t['H'])
                    if x < 1:
                        continue
                    # placement score
                    L = len(w)
                    wc = word_cells(w, r, c, d)
                    idx = [j for j, p in enumerate(wc) if p in lay.cells]
                    nc = sum(1 for j in idx if (j == 0 or j == L - 1) and wc[j] in lay.ends)
                    tl = tail_of(L, idx)
                    r2, c2 = (r + L - 1, c) if d == 1 else (r, c + L - 1)
                    grow = (max(lay.maxr, r2) - min(lay.minr, r) - (lay.maxr - lay.minr)) + \
                           (max(lay.maxc, c2) - min(lay.minc, c) - (lay.maxc - lay.minc))
                    sc = 10.0 * (x - 1) + 1.0 * L + pref[w] - W_GROW * grow - W_CORNER * nc \
                        - (3.0 if is_dangling(L, idx) else 0.0) - 0.3 * tl
                    opts.append((sc, w, r, c, d))
        if not opts:
            break
        opts.sort(key=lambda o: (-o[0], o[1], o[2], o[3], o[4]))
        u = rng.unit()
        k = 0 if u < 0.6 else (1 if u < 0.85 else 2)
        k = min(k, len(opts) - 1)
        _, w, r, c, d = opts[k]
        dd, pp = pair_counts(w, placed)
        dup += dd; pl += pp
        if len(w) == 3: n3 += 1
        lay.place(w, r, c, d)
        placed.append(w)
    return prune(lay, root, t)


SEED_K = 14          # words considered for the rectangle seed
SEED_MAX = 64        # rectangles collected before choosing one


def seed_rectangle(lay, placed, root, cands, pref, t, rng, cnt):
    """Place 3 words that close a 4-cycle with the root, if one exists.

    root is H at row 0. V1 crosses root at col c1, V2 at col c2 (c2 >= c1+2),
    H2 crosses V1 and V2 at row r (|r| >= 2). Bounded, deterministic order.
    """
    pool = sorted((w for w in cands if w != root), key=lambda w: (-pref[w], w))[:SEED_K]
    W, H = t['W'], t['H']
    vert = []  # (word, row0, col)
    for a in pool:
        for p, ch in enumerate(a):
            for c1, rc in enumerate(root):
                if rc == ch:
                    vert.append((a, -p, c1))
    found = []
    for i in range(len(vert)):
        a, ra, ca = vert[i]
        for j in range(len(vert)):
            b, rb, cb = vert[j]
            if cb < ca + 2 or b == a or ''.join(sorted(a)) == ''.join(sorted(b)):
                continue
            if is_near_dup(a, b) and t['dup_cap'] < 1:
                continue
            lo = max(ra, rb); hi = min(ra + len(a) - 1, rb + len(b) - 1)
            for r in range(lo, hi + 1):
                if -1 <= r <= 1:
                    continue
                la, lb = a[r - ra], b[r - rb]
                gap = cb - ca
                for h in pool:
                    cnt.checks += 1
                    if h in (a, b):
                        continue
                    for k in range(len(h) - gap):
                        if h[k] == la and h[k + gap] == lb:
                            found.append((a, ra, ca, b, rb, cb, h, r, ca - k))
                            if len(found) >= SEED_MAX * 4:
                                break
    rng_pick = list(range(len(found)))
    tries = 0
    while rng_pick and tries < SEED_MAX:
        tries += 1
        q = rng_pick.pop(rng.below(len(rng_pick)))
        a, ra, ca, b, rb, cb, h, r, ch0 = found[q]
        if len({''.join(sorted(x)) for x in (root, a, b, h)}) < 4 and t['fam_cap'] < 2:
            continue
        trial = lay.copy()
        ok = True
        for (w, rr, cc, d) in ((a, ra, ca, 1), (b, rb, cb, 1), (h, r, ch0, 0)):
            cnt.checks += 1
            if trial.check(w, rr, cc, d, W, H) < 1:
                ok = False
                break
            trial.place(w, rr, cc, d)
        if not ok:
            continue
        for (w, rr, cc, d) in ((a, ra, ca, 1), (b, rb, cb, 1), (h, r, ch0, 0)):
            lay.place(w, rr, cc, d)
            placed.append(w)
        return True
    return False


def prune(lay, root, t):
    """Drop dangling leaf words (one crossing) while the tier's dangling cap is
    exceeded and the word count stays at or above the minimum."""
    words = list(lay.words)
    changed = True
    while changed and len(words) > t['n'][0]:
        changed = False
        cur = lay.rebuild(words)
        prof = crossing_profile(cur)
        if sum(1 for (w, _r, _c, _d), idx in zip(cur.words, prof)
               if is_dangling(len(w), idx)) <= t['dangle_max']:
            break
        worst = None
        for i, ((w, r, c, d), idx) in enumerate(zip(cur.words, prof)):
            if w == root or len(idx) != 1 or not is_dangling(len(w), idx):
                continue
            key = (tail_of(len(w), idx), len(w), w)
            if worst is None or key > worst[0]:
                worst = (key, i)
        if worst is not None:
            del words[worst[1]]
            changed = True
    return lay.rebuild(words)


def normalize(lay):
    """Shift to origin; transpose so width >= height (portrait grid area)."""
    h = lay.maxr - lay.minr + 1
    wd = lay.maxc - lay.minc + 1
    words = []
    for (w, r, c, d) in lay.words:
        r -= lay.minr; c -= lay.minc
        if h > wd:
            r, c, d = c, r, 1 - d
        words.append((w, r, c, d))
    return lay.rebuild(words)


def render_rows(lay):
    rows = []
    for r in range(lay.minr, lay.maxr + 1):
        rows.append(''.join(lay.cells.get((r, c), '.') for c in range(lay.minc, lay.maxc + 1)))
    return rows


def wheel_ok(root, cands, t):
    if len(cands) < t['n'][0] + 2:
        return False
    fams = set(''.join(sorted(w)) for w in cands)
    if len(fams) < t['n'][0] + 1:
        return False
    # every distinct wheel letter is used by some non-root candidate
    for ch in set(root):
        need = root.count(ch)
        if not any(w.count(ch) >= min(need, 1) for w in cands if w != root):
            return False
    return True


def tier_for(tier, wheel_size):
    t = dict(TIERS[tier])
    if wheel_size in t.get('n_by_wheel', {}):
        t['n'] = t['n_by_wheel'][wheel_size]
    if wheel_size in t.get('cap_by_wheel', {}):
        t['cap'] = t['cap_by_wheel'][wheel_size]
    t.update(t.get('over_by_wheel', {}).get(wheel_size, {}))
    return t


def generate(lex, tier, seed, wheel_size=None, roots=None, restarts=None):
    t = TIERS[tier]
    rng = SplitMix64((seed * 0x100000001B3) ^ (t['salt'] << 56))
    cnt = Counter()
    t0 = time.perf_counter()
    if wheel_size is None:
        wheel_size = t['wheel'][0] + rng.below(t['wheel'][1] - t['wheel'][0] + 1)
    t = tier_for(tier, wheel_size)
    if roots is None:
        roots = lex.viable.get((tier, wheel_size)) or lex.root_list(wheel_size, t['root_cap'])
    best = None
    tried = 0
    fails = {}
    for _a in range(ROOT_TRIES):
        root = roots[rng.below(len(roots))]
        tried += 1
        cands = [w for w in spellable(lex, root, t['minlen'], t['cap'])]
        if root not in cands:
            cands.insert(0, root)
        if not wheel_ok(root, cands, t):
            fails['wheel'] = fails.get('wheel', 0) + 1
            continue
        for _r in range(restarts or RESTARTS):
            lay = normalize(build_once(root, cands, lex, t, rng, cnt))
            m = metrics(lay, lex)
            g = gate(m, t)
            if g:
                for x in g:
                    fails[x] = fails.get(x, 0) + 1
                continue
            s = level_score(m)
            if best is None or s > best[0]:
                best = (s, root, cands, lay, m)
        if best is not None:
            break
    ms = (time.perf_counter() - t0) * 1000.0
    if best is None:
        return dict(ok=False, seed=seed, tier=tier, wheel_size=wheel_size, roots_tried=tried,
                    checks=cnt.checks, ms=ms, fails=fails)
    s, root, cands, lay, m = best
    grid_words = [w for (w, r, c, d) in lay.words]
    gw = set(grid_words)
    bonus = [w for w in spellable(lex, root, 3, None, bonus=True) if w not in gw]
    letters = list(root.upper())
    for i in range(len(letters) - 1, 0, -1):     # Fisher-Yates display order
        j = rng.below(i + 1)
        letters[i], letters[j] = letters[j], letters[i]
    return dict(ok=True, seed=seed, tier=tier, wheel_size=wheel_size, root=root,
                wheel=''.join(letters), rows=render_rows(lay), words=lay.words,
                bonus=bonus, n_cands=len(cands), metrics=m, score=s, roots_tried=tried,
                checks=cnt.checks, ms=ms, fails=fails, version=GEN_VERSION)


# ---------------------------------------------------------------- validator
def validate(level, lex, t):
    """Independent of the layout code: works from the rendered rows only."""
    errs = []
    rows = level['rows']
    Hh, Ww = len(rows), len(rows[0])
    cell = {(r, c): rows[r][c] for r in range(Hh) for c in range(Ww) if rows[r][c] != '.'}
    runs = []
    for r in range(Hh):
        c = 0
        while c < Ww:
            if (r, c) in cell:
                s = c
                while (r, c) in cell: c += 1
                if c - s >= 2: runs.append(''.join(cell[(r, k)] for k in range(s, c)))
            else:
                c += 1
    for c in range(Ww):
        r = 0
        while r < Hh:
            if (r, c) in cell:
                s = r
                while (r, c) in cell: r += 1
                if r - s >= 2: runs.append(''.join(cell[(k, c)] for k in range(s, r)))
            else:
                r += 1
    gw = sorted(w for (w, _, _, _) in level['words'])
    if sorted(runs) != gw: errs.append('runs!=words %s vs %s' % (sorted(runs), gw))
    if len(set(gw)) != len(gw): errs.append('duplicate word')
    # connectivity
    start = next(iter(sorted(cell)))
    seen = {start}; st = [start]
    while st:
        r, c = st.pop()
        for q in ((r + 1, c), (r - 1, c), (r, c + 1), (r, c - 1)):
            if q in cell and q not in seen:
                seen.add(q); st.append(q)
    if len(seen) != len(cell): errs.append('disconnected')
    wheel = level['wheel'].lower()
    for w in gw:
        if any(w.count(ch) > wheel.count(ch) for ch in set(w)): errs.append('unspellable ' + w)
        if w not in lex.enable_set: errs.append('not in ENABLE ' + w)
        if w not in lex.level or lex.level[w] > t['cap']: errs.append('over cap ' + w)
        if len(w) < t['minlen']: errs.append('short ' + w)
    for w in level['bonus']:
        if w not in lex.enable_set: errs.append('bonus not ENABLE ' + w)
        if w in gw: errs.append('bonus in grid ' + w)
    if max(Hh, Ww) > t['W'] or min(Hh, Ww) > t['H'] or Hh > Ww: errs.append('bbox %dx%d' % (Ww, Hh))
    if level['root'] not in gw: errs.append('root missing')
    return errs


if __name__ == '__main__':
    lex = Lexicon()
    tier = sys.argv[1] if len(sys.argv) > 1 else 'medium'
    seeds = range(int(sys.argv[2]) if len(sys.argv) > 2 else 5)
    for sd in seeds:
        lv = generate(lex, tier, sd)
        if not lv['ok']:
            print('seed', sd, 'FAIL', lv['fails'], '%.0fms' % lv['ms'])
            continue
        m = lv['metrics']
        print('seed %d wheel %s root %s score %.1f  %.0fms checks %d' % (
            sd, lv['wheel'], lv['root'], lv['score'], lv['ms'], lv['checks']))
        print('  ' + ' '.join(sorted(w for w, *_ in lv['words'])), '| bonus', len(lv['bonus']))
        print('  ' + ' '.join('%s=%s' % (k, ('%.2f' % v) if isinstance(v, float) else v)
                              for k, v in m.items()))
        for row in lv['rows']:
            print('    ' + ' '.join(row))
        e = validate(lv, lex, tier_for(tier, lv['wheel_size']))
        if e: print('  VALIDATION', e)
