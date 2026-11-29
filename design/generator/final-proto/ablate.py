#!/usr/bin/env python3
"""Gate ablation: rerun N endless levels per tier with one gate (or in-search
constraint) switched off; report how many delivered levels change and how
many violate the switched-off gate. A gate with 0 changes is dropped."""
import json, os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gen
from multiprocessing import Pool
LEX = None
RL = {}


def init():
    global LEX
    LEX = gen.Lexicon()
    for t in gen.TIERS:
        RL[t] = gen.viable(t)


def one(a):
    tier, i, off = a
    try:
        lv = gen.endless(LEX, tier, i, RL[tier], off)
    except RuntimeError:
        lv = None
    if lv is None:   # an in-search constraint switched off changes the search, so certification no longer holds
        return tier, i, "EMPTY", False, -1
    m = gen.metrics(lv["words"], LEX)
    viol = bool(gen.gate_fails(m, gen.TIERS[tier]))
    if off == ("strip",):
        viol = False
    return tier, i, json.dumps([lv["grid"], lv["words"]]), viol, lv["step"]


if __name__ == "__main__":
    n = int(sys.argv[1])
    gates = sys.argv[2].split(",")
    jobs = [(t, i, ()) for t in gen.TIERS for i in range(n)]
    for g in gates:
        jobs += [(t, i, (g,)) for t in gen.TIERS for i in range(n)]
    with Pool(16, init) as p:
        res = p.map(one, jobs, chunksize=2)
    base = {(r[0], r[1]): r for r in res[: 4 * n]}
    print(f"gate ablation, {n} endless levels per tier; cell = changed levels / levels violating the gate when it is off / probe-seed fallbacks [E = empty chains]")
    print("gate      " + "".join(f"{t:>18}" for t in gen.TIERS))
    print("(all on)  " + "".join(f"{'0/0/' + str(sum(base[(t, i)][4] == 3 for i in range(n))):>18}" for t in gen.TIERS))
    for k, g in enumerate(gates):
        rr = res[4 * n * (k + 1): 4 * n * (k + 2)]
        cells = []
        for t in gen.TIERS:
            x = [r for r in rr if r[0] == t]
            ch = sum(r[2] != base[(t, r[1])][2] for r in x)
            vi = sum(r[3] for r in x)
            e = sum(r[2] == "EMPTY" for r in x)
            cells.append(f"{ch}/{vi}/{sum(r[4] == 3 for r in x)}" + (f" E{e}" if e else ""))
        print(f"{g:10s}" + "".join(f"{c:>18}" for c in cells), flush=True)
