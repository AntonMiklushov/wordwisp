#!/usr/bin/env python3
"""Bloom: growing wheel on a fixed-orientation open grid. Reuses gen.check/put.
usage: python3 -I bloom.py RUNS STAGES"""
import hashlib, json, os, re, sys, time
from collections import Counter
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gen

BOX = tuple(int(x) for x in os.environ.get("BLOOM_BOX", "10x8").split("x"))   # columns x rows, never transposed
T = dict(dense=False, box=BOX, fixed=True)
SCOWL3 = int(os.environ.get("BLOOM_SCOWL3", "35"))   # SCOWL gate of 3-letter words (as in tier levels)
CAP = {4: 8000, 5: 10000, 6: 15000, 7: 25000, 8: 40000}    # rank cap of new words by wheel length
SCOWL = 50
TABU = 6           # wheels not revisited within the last TABU stages
NEXT_MAX = 30      # candidate wheels tried per stage
GROW = 2.0         # bbox growth penalty of a move (keeps room for 8)
SWAP_MIN = 3       # an 8-letter wheel needs >= 3 swap neighbours (fewer led to restarts, FINAL §8.2)

BUDGET = 20_000    # op budget of one attach call (gen.search counts ops)


def ok(lex, w, k):
    return 0 < lex.rank[w] <= CAP[k]


def growable(lex, swaps=SWAP_MIN):
    """Build time: sorted-letter keys of length 4..8 that have an answer word
    within the stage cap and from which +1 steps reach 8; an 8-key must have
    at least `swaps` one-letter-swap neighbours in the set (fixpoint)."""
    keys = {k: {} for k in range(4, 9)}
    for key_, ws in lex.by_key.items():
        if 4 <= len(key_) <= 8 and any(ok(lex, w, len(key_)) for w in ws):
            keys[len(key_)][key_] = 1
    abc = gen.ALPHABET

    def nb(k, pool, swap):
        out = {}
        for i in range(len(k) if swap else 1):
            base = k[:i] + k[i + 1:] if swap else k
            for ch in abc:
                x = gen.key(base + ch)
                if x != k and x in pool:
                    out[x] = 1
        return len(out)
    g8 = dict(keys[8])
    while True:
        keep = {k: 1 for k in g8 if nb(k, g8, True) >= swaps}
        if len(keep) == len(g8):
            break
        g8 = keep
    G = {8: g8}
    for k in (7, 6, 5, 4):
        G[k] = {x: 1 for x in keys[k] if nb(x, G[k + 1], False) >= 1}
    return G


def next_wheels(G, wheel, tabu, mode):
    """Candidate keys, sorted, each with its must-use letter (the multiset
    difference new - old): grow = old + 1 letter; bridge = old - 1 + 2 (still
    one longer); swap = old - 1 + 1. Tabu is ignored if it empties the list."""
    abc = gen.ALPHABET
    k = len(wheel)
    out = {}
    drops = [wheel] if mode == "grow" else [wheel[:i] + wheel[i + 1:] for i in range(k)]
    adds = [a + b for a in abc for b in abc if a <= b] if mode == "bridge" else list(abc)
    size = k if mode == "swap" else k + 1
    for base in drops:
        for ch in adds:
            x = gen.key(base + ch)
            if len(x) == size and x != gen.key(wheel) and x in G.get(size, {}):
                out.setdefault(x, max(Counter(x) - Counter(wheel)))
    items = sorted(out.items())
    return [kv for kv in items if kv[0] not in tabu] or items


def attach(lex, st, wheel, new_ch, rng, ops, ban=(), min_new=1, max_new=3, **overrides):
    """Use an incoming letter and add words to the frozen grid within the stage bounds."""
    n0 = len(st.words)
    t = dict(T, rank=CAP[len(wheel)], scowl=SCOWL, scowl3=SCOWL3, min_len=3, n=(0, 99),
             max_words=n0 + max_new, min_new=min_new, family=2, ndup=0, s3=99, beam=1,
             moves=1, restarts=1, budget=BUDGET, lenw=1.0, grow=GROW, rank_weight=0.1,
             gate=dict(loops=-99, fullx=99), ban=set(ban))
    t.update(overrides)
    o = [0]
    best, _ = gen.search(lex, t, wheel, rng, o, start=st, must=new_ch)
    ops[0] += o[0]
    if best is None:
        return []
    st2 = rebuild(best[2])
    st.cells, st.words, st.bbox, st.nd, st.n3 = st2.cells, st2.words, st2.bbox, st2.nd, st2.n3
    return [w[0] for w in best[2][n0:]]


def hanging(st, added):
    """Hanging words among `added` (None = all words)."""
    out = []
    for w, r, c, d in st.words:
        if added is None or w in added:
            idx = [j for j, p in enumerate(gen.word_cells(w, r, c, d)) if st.cells[p][1] == 3]
            if len(idx) == 1 and idx[0] in (0, len(w) - 1):
                out.append(w)
    return out


def rebuild(words):
    st = gen.new_state(words[0][0])
    st.words, st.cells, st.nd, st.n3 = [], {}, 0, 0
    for w in words:
        gen.put(st, *w)
    rs = [p[0] for p in st.cells]
    cs = [p[1] for p in st.cells]
    st.bbox = (min(rs), max(rs), min(cs), max(cs))
    return st


def dissolve(st):
    """Remove the oldest word whose removal, together with any word left
    hanging by it (cascade), keeps the grid connected, every run a word, and
    at least 2 words. Returns (new state, removed words) or (None, None)."""
    for i in range(len(st.words)):
        rest = st.words[:i] + st.words[i + 1:]
        gone = [st.words[i][0]]
        while len(rest) >= 2:
            hs = hanging(rebuild(rest), None)
            if not hs:
                break
            gone.append(hs[0])
            rest = [x for x in rest if x[0] != hs[0]]
        if len(rest) < 2:
            continue
        cells = {}
        for w in rest:
            for p in gen.word_cells(*w):
                cells[p] = 1
        start = next(iter(cells))
        seen, stack = {start: 1}, [start]
        while stack:
            r, c = stack.pop()
            for q in ((r + 1, c), (r - 1, c), (r, c + 1), (r, c - 1)):
                if q in cells and q not in seen:
                    seen[q] = 1
                    stack.append(q)
        if len(seen) == len(cells) and runs_ok(rest):
            return rebuild(rest), gone
    return None, None


def runs_ok(words):
    """Every run of 2+ letters is one of the words, at its position."""
    cells = {}
    for w in words:
        for j, p in enumerate(gen.word_cells(*w)):
            cells[p] = w[0][j]
    r0, c0 = min(p[0] for p in cells), min(p[1] for p in cells)
    H, W = max(p[0] for p in cells) - r0 + 1, max(p[1] for p in cells) - c0 + 1
    g = ["".join(cells.get((r + r0, c + c0), ".") for c in range(W)) for r in range(H)]
    actual = [(m.group(), r, m.start(), 0) for r, row in enumerate(g) for m in re.finditer(r"[а-я]{2,}", row)]
    for c, column in enumerate(zip(*g)):
        actual.extend((m.group(), m.start(), c, 1) for m in re.finditer(r"[а-я]{2,}", "".join(column)))
    return sorted(actual) == sorted((w, r - r0, c - c0, d) for w, r, c, d in words)


def start(lex, G, rng, ops, used=()):
    """Find a board of two or three unused words on a four-letter wheel."""
    available = [(key, sorted((w for w in lex.by_key[key] if ok(lex, w, 4) and w not in used),
                              key=lex.rank.get)) for key in sorted(G[4])]
    starts = [(key, ws[0]) for key, ws in available if ws and lex.rank[ws[0]] <= 2000]
    if starts:
        for _ in range(64):
            key, root = starts[rng.below(len(starts))]
            st = gen.new_state(root)
            added = attach(lex, st, key, root[0], rng, ops, used, max_new=2)
            if added:
                return key, st, [root] + added
    for key, ws in available:
        for root in ws:
            st = gen.new_state(root)
            added = attach(lex, st, key, None, rng, ops, used, max_new=2, n=(2, 99), beam=48 * 16,
                           moves=2**31 - 1, budget=2**31 - 1)
            if added:
                return key, st, [root] + added
    return None


def unused_board(lex, wheel, ban):
    """Open a single unused root when no unused crossing board fits."""
    roots = [w for w in lex.words if w not in ban and 4 <= len(w) <= 8 and
             w in lex.by_key.get(gen.key(w), ()) and ok(lex, w, len(w))]
    if not roots:
        raise RuntimeError("Bloom vocabulary exhausted")
    root = next((w for w in roots if Counter(w) - Counter(wheel)), roots[0])
    return gen.key(root), gen.new_state(root), [root]


def grow_keys(lex):
    """Build flags from the same noun-key graph as the tools."""
    if not hasattr(lex, "grow_keys_cache"):
        lex.grow_keys_cache = growable(lex)
    return lex.grow_keys_cache


def first_stage(lex, G, seed):
    ops = [0]
    rng = gen.Rng(gen.mix(gen.GEN_VERSION, 9, seed, 1))
    wheel, st, added = start(lex, G, rng, ops)
    return dict(stage=1, kind="start", wheel=wheel, added=added, dissolved=[], ops=ops[0], tried=1,
                words=[list(x) for x in st.words], tabu=[wheel], used=list(added))


def next_stage(lex, G, seed, prev):
    """bloomNext: stage prev.stage+1 from (seed, prev) only. prev carries the
    wheel, the visible words, the tabu list (last TABU wheels) and the run's
    used words (no word is placed twice in a run); that is the whole save state."""
    s = prev["stage"] + 1
    ops = [0]
    rng = gen.Rng(gen.mix(gen.GEN_VERSION, 9, seed, s))
    wheel, words, tabu, used = prev["wheel"], [tuple(x) for x in prev["words"]], prev["tabu"], prev["used"]
    ban = set(used)
    # fallback chain; "dissolve" (dissolving before 8 letters) is the
    # declared last resort that keeps the run alive
    # (stage kind, candidate wheels); the dissolve steps retry every candidate kind
    chain = ((("grow", "grow"), ("bridge", "bridge"), ("swap", "swap"),
              ("dissolve", "grow"), ("dissolve", "bridge"), ("dissolve", "swap")) if len(wheel) < 8
             else (("swap8", "swap"),))
    res, tried = None, 0
    swapping = len(wheel) == 8
    minimums = (2 if s < 16 else 3, 1) if swapping else (1,)
    max_new = 4 if swapping else 3
    for min_new in minimums:
        for mode, cmode in chain:
            cands = next_wheels(G, wheel, tabu, cmode)
            cands.sort(key=lambda kv: (rng.unit(), kv[0]))
            for x, ch in cands[:NEXT_MAX]:
                tried += 1
                trial, dissolved = rebuild(words), []
                if mode == "swap8":            # the oldest part dissolves at 8 letters
                    t2, gone = dissolve(trial)
                    if t2:
                        trial, dissolved = t2, list(gone)
                added = attach(lex, trial, x, ch, rng, ops, ban, min_new, max_new)
                while not added and mode in ("swap8", "dissolve"):
                    t2, gone = dissolve(trial)
                    if t2 is None:
                        break
                    trial = t2
                    dissolved += gone
                    added = attach(lex, trial, x, ch, rng, ops, ban, min_new, max_new)
                if added:
                    # label by net change: a bridge that re-adds the dropped letter is a grow
                    res = ("grow" if mode == "bridge" and not Counter(wheel) - Counter(x) else mode, x, trial, added, dissolved)
                    break
            if res:
                break
        if res:
            break
    if res is None:
        wheel, st, added = start(lex, G, rng, ops, ban) or unused_board(lex, wheel, ban)
        res = ("reset", wheel, st, added, [w[0] for w in words])
    kind, wheel, st, added, dissolved = res
    return dict(stage=s, kind=kind, wheel=wheel, added=added, dissolved=dissolved, ops=ops[0], tried=tried,
                words=[list(x) for x in st.words], tabu=(tabu + [wheel])[-TABU:], used=used + added)


def run(lex, G, seed, stages):
    log = [first_stage(lex, G, seed)]
    while len(log) < stages:
        log.append(next_stage(lex, G, seed, log[-1]))
    return log


def check_stage(lex, entry):
    """Invariants: every run is a word, connected, rows/columns within BOX
    (no transposition), no hanging word, new words spellable."""
    import oracle
    ws = [tuple(x) for x in entry["words"]]
    r0 = min(x[1] for x in ws)
    c0 = min(x[2] for x in ws)
    ws = [(w, r - r0, c - c0, d) for w, r, c, d in ws]
    H = max(r + (len(w) - 1) * d for w, r, c, d in ws) + 1
    W = max(c + (len(w) - 1) * (1 - d) for w, r, c, d in ws) + 1
    g = [["."] * W for _ in range(H)]
    for w, r, c, d in ws:
        for j in range(len(w)):
            g[r + j * d][c + j * (1 - d)] = w[j]
    g = ["".join(x) for x in g]
    errs = []
    if sorted(oracle.runs(g)) != sorted(ws):
        errs.append("runs")
    if H > BOX[1] or W > BOX[0]:
        errs.append("box")
    cells = {(r, c) for r in range(H) for c in range(W) if g[r][c] != "."}
    seen, stack = {min(cells)}, [min(cells)]
    while stack:
        r, c = stack.pop()
        for q in ((r + 1, c), (r - 1, c), (r, c + 1), (r, c - 1)):
            if q in cells and q not in seen:
                seen.add(q)
                stack.append(q)
    if seen != cells:
        errs.append("disconnected")
    cnt = {}
    for w, r, c, d in ws:
        for j in range(len(w)):
            cnt[(r + j * d, c + j * (1 - d))] = cnt.get((r + j * d, c + j * (1 - d)), 0) + 1
    for w, r, c, d in ws:
        idx = [j for j in range(len(w)) if cnt[(r + j * d, c + j * (1 - d))] == 2]
        if len(idx) == 1 and idx[0] in (0, len(w) - 1):
            errs.append("hanging " + w)
    for w in entry["added"]:
        if any(w.count(ch) > entry["wheel"].count(ch) for ch in w):
            errs.append("unspellable new word " + w)
    return errs, g


if __name__ == "__main__":
    lex = gen.Lexicon()
    runs, stages = int(sys.argv[1]), int(sys.argv[2])
    t0 = time.time()
    G = grow_keys(lex)
    assert G == growable(lex), "lexicon G flags disagree with growable()"
    print(f"growable keys by length: {[len(G[k]) for k in range(4, 9)]} (build {time.time() - t0:.1f} s python)")
    from multiprocessing import Pool

    allr = []
    with Pool(16) as p:
        allr = p.starmap(run, [(lex, G, s, stages) for s in range(runs)], chunksize=4)
    json.dump(allr[:3], open(os.path.join(gen.HERE, "out", "bloom_runs3.json"), "w"))
    errs = 0
    stat = {}
    for log in allr:
        prev = None
        for e in log:
            if e["kind"] == "start":
                errs += bool(check_stage(lex, e)[0])
                prev = e
                continue
            ee, _ = check_stage(lex, e)
            errs += bool(ee)
            if ee and errs <= 3:
                print("ERR", e["stage"], e["kind"], ee)
            k0, k1 = len(prev["wheel"]), len(e["wheel"])
            lab = f"{k0}->{k1} {e['kind']}"
            if e["kind"] == "swap8":
                lab = "8 swap"
            s_ = stat.setdefault(lab, dict(n=0, primary=0, ops=[], dis=0, words=[], cells=[]))
            s_["n"] += 1
            s_["primary"] += e.get("tried", 1) == 1
            s_["ops"].append(e["ops"])
            s_["dis"] += len(e.get("dissolved", []))
            s_["words"].append(len(e["words"]))
            s_["cells"].append(len({tuple(p) for x in e["words"] for p in gen.word_cells(*x)}))
            # frozen invariant, every stage: old words that were not dissolved keep
            # letters and positions; no word is placed twice in a run
            kept = {tuple(x) for x in prev["words"] if x[0] not in e["dissolved"]}
            if not kept <= {tuple(x) for x in e["words"]} or set(prev["used"]) & set(e["added"]) \
                    or e["used"] != prev["used"] + e["added"]:
                errs += 1
                if errs <= 3:
                    print("ERR frozen", e["stage"], e["kind"])
            prev = e
    print(f"{runs} runs x {stages} stages; invariant errors: {errs}; runs reaching stage {stages}: "
          f"{sum(len(l) == stages for l in allr)}")
    print("resets (terminal step):", sum(e["kind"] == "reset" for l in allr for e in l))
    dev = sum(any(e["kind"] in ("bridge", "dissolve") for e in l) for l in allr)
    early = sum(any(e["kind"] == "dissolve" for e in l) for l in allr)
    print(f"runs with a growth stage that is not 'old letters + 1': {dev}/{runs}; runs that dissolved before 8 letters: {early}/{runs}")
    growth = [(len(prev_["wheel"]), e["kind"]) for l in allr for prev_, e in zip(l, l[1:]) if len(prev_["wheel"]) < 8]
    brk = [k for _, k in growth if k != "grow"]
    print(f"box {BOX[0]} cols x {BOX[1]} rows (fixed), 3-letter SCOWL <= {SCOWL3}: growth stages {len(growth)}, "
          f"not 'old + 1' {len(brk)} ({100 * len(brk) / max(1, len(growth)):.1f}%): bridge {brk.count('bridge')}, "
          f"swap below 8 {brk.count('swap')}, early dissolve {brk.count('dissolve')}, reset {brk.count('reset')}")
    old_only = sum(1 for l in allr for p_, e in zip(l, l[1:]) if e["kind"] != "reset" and all(
        not Counter(w) - Counter(p_["wheel"]) for w in e["added"]))
    print(f"stages whose new words are all spellable from the previous wheel (a duplicate new letter "
          f"served by its old copy): {old_only}/{sum(len(l) - 1 for l in allr)}")
    # n1: a stage labelled bridge must not contain the old wheel; some new word must hold the must letter
    fake = sum(1 for l in allr for p_, e in zip(l, l[1:]) if e["kind"] == "bridge" and not Counter(p_["wheel"]) - Counter(e["wheel"]))
    nomust = sum(1 for l in allr for p_, e in zip(l, l[1:]) if e["kind"] != "reset" and not any(
        max(Counter(e["wheel"]) - Counter(p_["wheel"])) in w for w in e["added"]))
    print(f"bridges that are really old + 1: {fake}; stages whose new words miss the must letter: {nomust}")
    print("digest", hashlib.sha256(json.dumps(allr, sort_keys=True).encode()).hexdigest()[:12])
    # save/resume: the stage record is the whole state (JSON round trip at the middle stage)
    bad = 0
    for sd in range(min(runs, 20)):
        mid = json.loads(json.dumps(allr[sd][stages // 2 - 1]))
        tail = [mid]
        while len(tail) < stages - stages // 2 + 1:
            tail.append(next_stage(lex, G, sd, tail[-1]))
        bad += json.dumps(tail[1:]) != json.dumps(allr[sd][stages // 2:])
    print(f"resume from a JSON-saved stage {stages // 2} equals the uninterrupted run: {min(runs, 20) - bad}/{min(runs, 20)}")
    q = lambda a, p: sorted(a)[min(len(a) - 1, int(p * len(a)))]
    print("| Stage | Count | First candidate wheel worked | Dissolved words | Checks p50/p95/max | Visible words p50 | Cells p50 |")
    print("|---|---|---|---|---|---|---|")
    for lab in sorted(stat):
        s_ = stat[lab]
        print(f"| {lab} | {s_['n']} | {s_['primary']} | {s_['dis']} | {q(s_['ops'], .5)}/{q(s_['ops'], .95)}/{max(s_['ops'])} "
              f"| {q(s_['words'], .5)} | {q(s_['cells'], .5)} |")
