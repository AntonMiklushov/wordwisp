#!/usr/bin/env python3
"""Bloom audit with S1's bloom.run (read only). usage:
  python3 -I -B bloom2.py RUNS STAGES PATCHSPEC [--box WxH] [--grow G]
Reports: growth-stage rule breaks, bridges that are really old+1, stages
whose rows exceed 7 or columns exceed 9 (frozen cells are never transposed),
disconnected stages, hanging words, and a digest over all logs."""
import collections, hashlib, json, os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import patched
from multiprocessing import Pool
A = sys.argv[1:]
def opt(k, d=None):
    if k in A:
        i = A.index(k); v = A[i + 1]; del A[i:i + 2]; return v
    return d
BOX, GROW = opt("--box"), opt("--grow")
RUNS, STAGES, SPEC = int(A[0]), int(A[1]), A[2]
gen = patched.load(patched.spec(SPEC))
import bloom
if BOX:
    gen.BOX_W, gen.BOX_H = map(int, BOX.split("x"))
if GROW:
    bloom.GROW = float(GROW)
LEX = G = None
def init():
    global LEX, G
    LEX = gen.Lexicon()
    G = bloom.growable(LEX)
def one(s):
    return bloom.run(LEX, G, s, STAGES)
def extent(ws):
    cells = {p for w in ws for p in gen.word_cells(*w)}
    rs, cs = [p[0] for p in cells], [p[1] for p in cells]
    return cells, max(rs) - min(rs) + 1, max(cs) - min(cs) + 1
def connected(cells):
    st = [min(cells)]; seen = {st[0]}
    while st:
        r, c = st.pop()
        for q in ((r + 1, c), (r - 1, c), (r, c + 1), (r, c - 1)):
            if q in cells and q not in seen:
                seen.add(q); st.append(q)
    return len(seen) == len(cells)
if __name__ == "__main__":
    with Pool(16, init) as p:
        logs = p.map(one, range(RUNS), chunksize=2)
    LEX0 = gen.Lexicon()
    dig = hashlib.sha256(json.dumps(logs, sort_keys=True).encode()).hexdigest()[:12]
    kinds = collections.Counter()
    fake_bridge = tall = wide = disc = brk_runs = early_runs = errs = frozen = 0
    tall_runs, both_runs = set(), set()
    nwords = collections.Counter()
    for i, log in enumerate(logs):
        prev = None
        brk = early = False
        hs, ws_ = [], []
        for e in log:
            ws = [tuple(x) for x in e["words"]]
            cells, h, w = extent(ws)
            hs.append(h); ws_.append(w)
            if h > gen.BOX_H: tall += 1; tall_runs.add(i)
            if w > gen.BOX_W: wide += 1
            disc += not connected(cells)
            ee, _ = bloom.check_stage(LEX0, e)
            errs += bool([x for x in ee if x != "box"])
            if prev is not None and e["kind"] not in ("swap8", "dissolve", "reset") and \
                    not {tuple(x) for x in prev["words"]} <= {tuple(x) for x in e["words"]}:
                frozen += 1
            if prev is not None:
                k0, k1 = len(prev["wheel"]), len(e["wheel"])
                if k0 < 8:
                    kinds[f"{k0}->{k1} {e['kind']}"] += 1
                    if e["kind"] != "grow":
                        brk = True
                    if e["kind"] == "dissolve":
                        early = True
                    if e["kind"] == "bridge" and not (collections.Counter(prev["wheel"]) - collections.Counter(e["wheel"])):
                        fake_bridge += 1
                else:
                    kinds[f"8 {e['kind']}"] += 1
                nwords[len(e["added"])] += 1
            prev = e
        brk_runs += brk
        early_runs += early
        if max(hs) > gen.BOX_H and max(ws_) > gen.BOX_H:   # cannot be shown transposed either
            both_runs.add(i)
    growth = sum(v for k, v in kinds.items() if not k.startswith("8 "))
    breaks = sum(v for k, v in kinds.items() if not k.startswith("8 ") and not k.endswith("grow"))
    print(f"== bloom {SPEC} box {gen.BOX_W}x{gen.BOX_H} GROW {bloom.GROW} runs {RUNS}x{STAGES} digest {dig}")
    print(f"  growth stages {growth}, rule breaks {breaks} ({100 * breaks / max(1, growth):.1f}%), runs with a break {brk_runs}, runs dissolving before 8 {early_runs}")
    print(f"  bridges that are really old+1: {fake_bridge}")
    print(f"  stages with rows > {gen.BOX_H}: {tall} (in {len(tall_runs)} runs); cols > {gen.BOX_W}: {wide}; disconnected: {disc}")
    print(f"  runs taller than {gen.BOX_H} rows at one stage and wider than {gen.BOX_H} cols at another: {len(both_runs)}")
    print(f"  check_stage errors (runs, hang, spellable; box counted above): {errs}; frozen-word violations: {frozen}")
    print(f"  new words per stage {sorted(nwords.items())}")
    print("  " + "  ".join(f"{k}:{v}" for k, v in sorted(kinds.items())))
