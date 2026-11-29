#!/usr/bin/env python3
"""Bench of a patched generator. usage:
  python3 -I bench2.py N TIERS PATCHSPEC [--viable DIR] [--tier-json JSON] [--box WxH] [--out FILE]
PATCHSPEC: 'none' | 'pick:LAMBDA'. TIERS: comma list. --tier-json updates gen.TIERS
(e.g. '{"easy":{"wheel":[4,5]}}'); --viable DIR reads certified lists from DIR.
Prints delivery, oracle errors, digest, word-count and shape spread; writes JSON."""
import collections, hashlib, json, os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import patched
from multiprocessing import Pool

A = sys.argv[1:]
def opt(k, d=None):
    if k in A:
        i = A.index(k); v = A[i + 1]; del A[i:i + 2]; return v
    return d
VIA, TJ, BOX, OUT = opt("--viable"), opt("--tier-json"), opt("--box"), opt("--out")
N, TIERS, SPEC = int(A[0]), A[1].split(","), A[2]
gen = patched.load(patched.spec(SPEC))
import oracle
if TJ:
    for t, ov in json.loads(TJ).items():
        gen.TIERS[t].update({k: tuple(v) if isinstance(v, list) else v for k, v in ov.items()})
if BOX:
    gen.BOX_W, gen.BOX_H = map(int, BOX.split("x"))
LEX, RL = None, {}

def init():
    global LEX
    LEX = gen.Lexicon()
    for t in TIERS:
        RL[t] = [l.strip() for l in open(os.path.join(VIA, f"viable_{t}.txt"))] if VIA else gen.viable(t)

def one(a):
    t, i = a
    lv = gen.endless(LEX, t, i, RL[t])
    if lv is None:
        return t, i, None, ["EMPTY"]
    errs = oracle.check(lv, LEX, gen.TIERS[t], (gen.BOX_W, gen.BOX_H))
    return t, i, dict(root=lv["root"], wheel=lv["wheel"], grid=lv["grid"], words=lv["words"], reveal=lv["reveal"],
                      step=lv["step"], ops=lv["ops"], m=lv["metrics"], D=lv["difficulty"]), errs

def shape(g):
    m = tuple("".join("#" if ch != "." else "." for ch in row) for row in g)
    fl = lambda h, v: tuple(r[::-1] if h else r for r in (m[::-1] if v else m))
    return min(fl(h, v) for h in (0, 1) for v in (0, 1))

if __name__ == "__main__":
    with Pool(16, init) as p:
        res = p.map(one, [(t, i) for t in TIERS for i in range(N)], chunksize=1)
    out = {}
    for t in TIERS:
        rr = [r for r in res if r[0] == t]
        recs = [r[2] for r in rr if r[2]]
        out[t] = recs
        dig = hashlib.sha256(json.dumps([[r[2]["wheel"], r[2]["grid"], r[2]["words"], r[2]["reveal"]] if r[2] else None
                                         for r in rr]).encode()).hexdigest()[:12]
        c = lambda k: sorted(collections.Counter(x["m"][k] for x in recs).items())
        avg = lambda k: sum(x["m"][k] for x in recs) / len(recs)
        print(f"== {t} {SPEC} N={len(rr)} delivered={len(recs)} oracle-errors={sum(1 for r in rr if r[3])} digest={dig}")
        print(f"  steps {sorted(collections.Counter(x['step'] for x in recs).items())}  roots {len({x['root'] for x in recs})}"
              f"  grids {len({json.dumps(x['grid']) for x in recs})}  shapes {len({shape(x['grid']) for x in recs})}")
        print(f"  neff {c('neff')}\n  loops {c('loops')}")
        print(f"  mean: n {avg('n'):.2f} neff {avg('neff'):.2f} cells {avg('cells'):.1f} cpw {avg('cpw'):.2f} loops {avg('loops'):.2f}"
              f" fill {avg('fill'):.2f} meanLen {avg('mean_len'):.2f} leaves4 {avg('leaves4'):.2f}")
        bad = [(r[1], r[3]) for r in rr if r[3]][:3]
        if bad:
            print("  errors:", bad)
    if OUT:
        json.dump(out, open(OUT, "w"))
