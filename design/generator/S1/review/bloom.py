#!/usr/bin/env python3
"""Bloom mode growth prototype (S1 review, stdlib only).

usage: python3 -B -s bloom.py DATA_DIR RUNS > out/bloom.txt

A run: stage 0 = 4-letter wheel + small open grid (root + up to 2 words).
Growth stage (wheel k -> k+1, k < 8): next wheel = an answer class whose
letters are the old multiset plus one letter. Attach 1-3 new words to the
FIXED filled grid, each crossing >= 1 old letter (classic open rules), new
words not yet in the grid, spellable from the new wheel, longer/rarer floor
per stage. Swap stage (wheel 8): next wheel = old minus one letter plus one
letter; first dissolve the oldest words while the rest stays valid
(every run is a word, connected), then attach.
Fallback ladder on failure: (1) next candidate wheel (up to WHEELS_MAX),
(2) dissolve oldest words to make room and retry, (3) relax the stage
(min length -1, cap +1 step), (4) fresh board with the new wheel.
Budgets are counts (placement checks), so cost per stage is bounded.
"""
import os, sys, time, hashlib
from collections import Counter

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "proto"))
from validate import scan  # S1 independent scanner

MASK = (1 << 64) - 1
BOX_W, BOX_H = 8, 7       # grid must stay inside this box (360x640-safe rows)
WHEELS_MAX = 8            # candidate next wheels tried per stage
STAGE = {  # wheel length -> (min new-word length, SCOWL cap for new words, cap for wheel word)
    4: (3, 20, 20), 5: (3, 20, 20), 6: (4, 35, 35), 7: (4, 35, 35), 8: (5, 40, 40)}
SWAP = (5, 50, 50)        # stages after reaching 8 letters
CAPS = [10, 20, 35, 40, 50, 55, 60, 70]


class SplitMix64:
    def __init__(self, s):
        self.s = s & MASK

    def next(self):
        self.s = (self.s + 0x9E3779B97F4A7C15) & MASK
        z = self.s
        z = ((z ^ (z >> 30)) * 0xBF58476D1CE4E5B9) & MASK
        z = ((z ^ (z >> 27)) * 0x94D049BB133111EB) & MASK
        return z ^ (z >> 31)

    def unit(self):
        return (self.next() >> 11) / 9007199254740992.0

    def below(self, n):
        return self.next() % n


class Lex:
    def __init__(self, data):
        self.size = {}
        for ln in open(os.path.join(data, "answers.tsv")):
            w, s = ln.split()
            self.size[w] = int(s)
        self.by_key = {}
        for w in sorted(self.size):
            self.by_key.setdefault("".join(sorted(w)), []).append(w)


def sub_keys(s, minlen):
    s = "".join(sorted(s))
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
    rec(0, "")
    return out


def spell(lex, letters, minlen, cap):
    return sorted(w for k in sub_keys(letters, minlen) for w in lex.by_key.get(k, ()) if lex.size[w] <= cap)


class Grid:
    def __init__(self):
        self.cells, self.dirs, self.words = {}, {}, []   # words: (w, r, c, d, stage)

    def copy(self):
        g = Grid(); g.cells = dict(self.cells); g.dirs = dict(self.dirs); g.words = list(self.words)
        return g

    def bbox(self):
        rs = [r for r, _ in self.cells]; cs = [c for _, c in self.cells]
        return min(rs), max(rs), min(cs), max(cs)

    def check(self, w, r, c, d, cnt):
        cnt[0] += 1
        dr, dc = (0, 1) if d == 0 else (1, 0)
        if (r - dr, c - dc) in self.cells or (r + dr * len(w), c + dc * len(w)) in self.cells:
            return -1
        x = 0
        for i, ch in enumerate(w):
            p = (r + dr * i, c + dc * i)
            q = self.cells.get(p)
            if q is not None:
                if q != ch or self.dirs[p] & (1 << d):
                    return -1
                x += 1
            elif (p[0] + dc, p[1] + dr) in self.cells or (p[0] - dc, p[1] - dr) in self.cells:
                return -1
        r0, r1, c0, c1 = self.bbox()
        r2, c2 = r + dr * (len(w) - 1), c + dc * (len(w) - 1)
        if max(r1, r2) - min(r0, r) + 1 > BOX_H or max(c1, c2) - min(c0, c) + 1 > BOX_W:
            return -1
        return x

    def place(self, w, r, c, d, stage):
        dr, dc = (0, 1) if d == 0 else (1, 0)
        for i, ch in enumerate(w):
            p = (r + dr * i, c + dc * i)
            self.cells[p] = ch
            self.dirs[p] = self.dirs.get(p, 0) | (1 << d)
        self.words.append((w, r, c, d, stage))

    def rebuild(self, words):
        g = Grid()
        for t in words:
            g.place(*t)
        return g

    def rows(self):
        r0, r1, c0, c1 = self.bbox()
        return ["".join(self.cells.get((r, c), ".") for c in range(c0, c1 + 1)) for r in range(r0, r1 + 1)]

    def valid(self):
        """Independent: runs of the rendered grid == words with positions; connected."""
        r0, _, c0, _ = self.bbox()
        runs = sorted(scan(self.rows()))
        want = sorted((w, r - r0, c - c0, "H" if d == 0 else "V") for w, r, c, d, _ in self.words)
        if runs != want:
            return False
        start = next(iter(self.cells)); seen = {start}; st = [start]
        while st:
            r, c = st.pop()
            for q in ((r + 1, c), (r - 1, c), (r, c + 1), (r, c - 1)):
                if q in self.cells and q not in seen:
                    seen.add(q); st.append(q)
        return len(seen) == len(self.cells)


def attach(g, cands, target, stage, rng, cnt, new_letter=None):
    """Greedy: add up to `target` words, each crossing >= 1 placed letter."""
    added = []
    inwords = {t[0] for t in g.words}
    for _ in range(target):
        opts = []
        byl = {}
        for p, ch in g.cells.items():
            byl.setdefault(ch, []).append(p)
        for w in cands:
            if w in inwords:
                continue
            seen = set()
            for i, ch in enumerate(w):
                for (r0, c0) in byl.get(ch, ()):
                    if g.dirs[(r0, c0)] == 3:
                        continue
                    d = 1 if g.dirs[(r0, c0)] == 1 else 0
                    r, c = (r0 - i, c0) if d == 1 else (r0, c0 - i)
                    if (r, c, d) in seen:
                        continue
                    seen.add((r, c, d))
                    x = g.check(w, r, c, d, cnt)
                    if x < 1:
                        continue
                    sc = 6 * (x - 1) + len(w) + (2 if new_letter and new_letter in w else 0) + 1.5 * rng.unit()
                    opts.append((-sc, w, r, c, d))
        if not opts:
            break
        opts.sort()
        _, w, r, c, d = opts[0]
        g.place(w, r, c, d, stage)
        inwords.add(w)
        added.append(w)
    return added


def dissolve(g, k, keep_min=3):
    """Remove up to k oldest words, skipping any whose removal breaks validity."""
    removed = 0
    while removed < k and len(g.words) > keep_min:
        for i in range(len(g.words)):
            trial = g.rebuild(g.words[:i] + g.words[i + 1:])
            if trial.valid():
                g = trial; removed += 1
                break
        else:
            break
    return g, removed


def next_wheels(lex, wheel, swap, cap, rng, bridge=False):
    """grow: old + 1 letter. swap: old - 1 + 1. bridge (dead-end fallback,
    k < 8): old - 1 + 2 letters, so the wheel still grows by one."""
    out = []
    letters = "abcdefghijklmnopqrstuvwxyz"
    if bridge:
        bases = [(wheel.replace(x, "", 1) + y, x) for x in sorted(set(wheel)) for y in letters]
    else:
        bases = [(wheel, None)] if not swap else [(wheel.replace(x, "", 1), x) for x in sorted(set(wheel))]
    seen = set()
    for base, drop in bases:
        for ch in letters:
            if ch == drop:
                continue
            key = "".join(sorted(base + ch))
            if key in seen or key == "".join(sorted(wheel)):
                continue
            ws = [w for w in lex.by_key.get(key, ()) if lex.size[w] <= cap]
            if ws:
                seen.add(key)
                out.append((key, ch, drop))
    return out


EXT = {}
TABU = set()   # wheels used in the last 4 stages (stops swap ping-pong)


def ext_count(lex, key):
    """Lookahead: how many next wheels exist from `key` (cached; build-time table on device)."""
    if key not in EXT:
        EXT[key] = len(next_wheels(lex, key, len(key) == 8, 50, None))
    return EXT[key]


def stage_step(lex, g, wheel, swap, params, rng, cnt, stage, bridge=False):
    import math
    minlen, cap, wcap = params
    cands_w = next_wheels(lex, wheel, swap, wcap, rng, bridge)
    # rank wheels: number of new attachable words that use the new letter, + jitter
    ranked = []
    inw = {t[0] for t in g.words}
    for key, ch, drop in cands_w:
        if key in TABU:
            continue
        new = [w for w in spell(lex, key, minlen, cap) if w not in inw and ch in w]
        look = 3 * math.log(1 + ext_count(lex, key)) if len(key) < 8 else 0
        ranked.append((-(len(new) + look + 2 * rng.unit()), key, ch, new))
    ranked.sort()
    target = 1 + rng.below(3)
    for _, key, ch, new in ranked[:WHEELS_MAX]:
        trial = g.copy()
        added = attach(trial, new, target, stage, rng, cnt, ch)
        if added:
            return trial, key, added
    return None, None, []


def run(lex, seed, stages=12):
    h = int.from_bytes(hashlib.sha256(b"bloom%d" % seed).digest()[:8], "big")
    rng = SplitMix64(h)
    roots = sorted(k for k, ws in lex.by_key.items() if len(k) == 4 and any(lex.size[w] <= 10 for w in ws)
                   and ext_count(lex, k) >= 3)
    log = []
    for _ in range(50):
        key = roots[rng.below(len(roots))]
        root = min(w for w in lex.by_key[key] if lex.size[w] <= 10)
        g = Grid(); g.place(root, 0, 0, 0, 0)
        cnt = [0]
        attach(g, spell(lex, key, 3, 20), 2, 0, rng, cnt)
        if len(g.words) >= 3:
            break
    wheel = key
    hist = [wheel]
    log.append(dict(stage=0, kind="start", wheel=wheel, words=len(g.words), checks=cnt[0], fb="", ms=0))
    for s in range(1, stages + 1):
        swap = len(wheel) == 8
        TABU.clear(); TABU.update(hist[-4:])
        params = SWAP if swap else STAGE[len(wheel)]
        cnt = [0]
        t0 = time.perf_counter()
        fb = ""
        if swap:
            g, _ = dissolve(g, 1 + rng.below(2))
        ng, key, added = stage_step(lex, g, wheel, swap, params, rng, cnt, s)
        if ng is None:
            fb = "dissolve"
            g2, rem = dissolve(g, 2)
            if rem:
                ng, key, added = stage_step(lex, g2, wheel, swap, params, rng, cnt, s)
        if ng is None:
            fb = "relax"
            minlen, cap, wcap = params
            relaxed = (max(3, minlen - 1), CAPS[min(len(CAPS) - 1, CAPS.index(cap) + 1)],
                       CAPS[min(len(CAPS) - 1, CAPS.index(wcap) + 1)])
            ng, key, added = stage_step(lex, g, wheel, swap, relaxed, rng, cnt, s)
        if ng is None and not swap:
            fb = "bridge"
            ng, key, added = stage_step(lex, g, wheel, swap, params, rng, cnt, s, bridge=True)
        if ng is None and not swap:
            fb = "same-length swap"
            ng, key, added = stage_step(lex, g, wheel, True, params, rng, cnt, s)
        if ng is None:
            fb = "fresh board"
            # pick any next wheel and start a new small board from its word
            nw = next_wheels(lex, wheel, swap, 50, rng) or next_wheels(lex, wheel, True, 50, rng)
            if not nw:
                log.append(dict(stage=s, kind="swap 8" if swap else f"grow {len(wheel)}->{len(wheel)+1}",
                                wheel=wheel, fb="DEAD END", checks=cnt[0], words=len(g.words), ms=0))
                break
            key = nw[rng.below(len(nw))][0]
            root = min(lex.by_key[key])
            ng = Grid(); ng.place(root, 0, 0, 0, s)
            attach(ng, spell(lex, key, 3, 35), 2, s, rng, cnt)
            added = [root]
        assert ng.valid(), "invalid grid"
        # new (unsolved) words must be spellable from the new wheel; solved words are frozen
        assert all(not (Counter(w) - Counter(key)) for w in added), "new word not spellable"
        r0, r1, c0, c1 = ng.bbox()
        log.append(dict(stage=s, kind="swap 8" if swap else f"grow {len(wheel)}->{len(key)}", wheel=key, swap=swap, added=added, words=len(ng.words), fb=fb,
                        checks=cnt[0], ms=(time.perf_counter() - t0) * 1000, box=(c1 - c0 + 1, r1 - r0 + 1)))
        g, wheel = ng, key
        hist.append(wheel)
    return log, g


def main(data, runs):
    lex = Lex(data)
    allst = []
    example = None
    for seed in range(1, runs + 1):
        log, g = run(lex, seed)
        allst.append(log)
        if seed == 1:
            example = (log, g)
    print(f"Bloom prototype: {runs} runs x 12 stages (4->8 growth, then swaps), box {BOX_W}x{BOX_H}, "
          f"WHEELS_MAX {WHEELS_MAX}\n")
    print("| Stage kind | Stages | Primary success | Fallback: dissolve / relax / bridge / same-length swap / fresh board / dead end | "
          "Words added p50 | Checks p50 / p95 / max | Python ms p50 / p95 |")
    print("|---|---|---|---|---|---|---|")
    groups = {}
    for log in allst:
        for st in log[1:]:
            k = st["kind"]
            groups.setdefault(k, []).append(st)
    q = lambda xs, p: sorted(xs)[min(len(xs) - 1, int(p * len(xs)))]
    for k in sorted(groups, key=lambda k: (k.startswith("swap"), k)):
        G = groups[k]
        fbc = Counter(st["fb"] for st in G)
        ad = [len(st.get("added", [])) for st in G]
        ch = [st["checks"] for st in G]; ms = [st["ms"] for st in G]
        print(f"| {k} | {len(G)} | {fbc[''] / len(G):.0%} | {fbc['dissolve']} / {fbc['relax']} / "
              f"{fbc['bridge']} / {fbc['same-length swap']} / {fbc['fresh board']} / {fbc['DEAD END']} | {q(ad, .5)} | {q(ch, .5)} / {q(ch, .95)} / {max(ch)} | "
              f"{q(ms, .5):.0f} / {q(ms, .95):.0f} |")
    rb = [sum(1 for st in log if st["fb"] in ("bridge", "same-length swap", "fresh board")) for log in allst]
    fresh = [sum(1 for st in log if st["fb"] == "fresh board") for log in allst]
    print(f"\nRuns that break the owner's 'old multiset + 1' rule at least once (bridge, same-length swap or fresh board): "
          f"{sum(1 for x in rb if x) / len(rb):.0%}; per run mean {sum(rb) / len(rb):.2f} of 12 stages. "
          f"Runs with a fresh board: {sum(1 for x in fresh if x) / len(fresh):.0%}.")
    print("Assertions held in every stage: grid valid (every run a word, connected) and every new word spellable from the new wheel.")
    log, g = example
    print("\nExample run, seed 1:")
    for st in log:
        print(f"  stage {st['stage']}: wheel {st['wheel']} {'(swap)' if st.get('swap') else ''} "
              f"added {st.get('added', '')} words {st['words']} {('fallback ' + st['fb']) if st['fb'] else ''}")
    print("  final grid:")
    print("\n".join("    " + " ".join(r) for r in g.rows()))
    a = [[(st["wheel"], tuple(st.get("added", []))) for st in run(lex, s)[0]] for s in (1, 2, 3)]
    b = [[(st["wheel"], tuple(st.get("added", []))) for st in run(lex, s)[0]] for s in (1, 2, 3)]
    print("\ndeterminism (seeds 1-3, two calls):", "identical" if a == b else "DIFFERENT")


if __name__ == "__main__":
    main(sys.argv[1], int(sys.argv[2]))
