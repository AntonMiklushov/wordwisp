#!/usr/bin/env python3
"""Golden reference outputs for the Kotlin port (FINAL §18). Writes golden/*.json.
Floats are written with Python repr (shortest round-trip), so a Kotlin
Double parsed from them is bit-identical. usage: python3 -I -B golden.py"""
import hashlib, json, os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gen, custom, bloom
from multiprocessing import Pool

OUT = os.path.join(gen.HERE, "golden")
LEX = None


def dump(name, obj):
    with open(os.path.join(OUT, name), "w") as f:
        json.dump(obj, f, sort_keys=True, separators=(",", ":"))


def vectors():
    seeds = [0, 1, 42, 0x9E3779B97F4A7C15, (1 << 64) - 1]
    rng = []
    for s in seeds:
        r = gen.Rng(s)
        nx = [r.next() for _ in range(5)]
        r = gen.Rng(s)
        below = [r.below(n) for n in (1, 2, 7, 1000, 1 << 40)]
        r = gen.Rng(s)
        unit = [r.unit() for _ in range(3)]
        rng.append(dict(seed=s, next=nx, below_1_2_7_1000_2pow40=below, unit=unit))
    mixes = [dict(parts=p, mix=gen.mix(*p)) for p in ([], [0], [1, 2, 3], [gen.GEN_VERSION, 4, 17, 12345], [-1], [(1 << 64) - 1, 5])]
    perms = [dict(n=n, salt=salt, first=[gen.perm_index(n, i, salt) for i in range(min(n, 12))])
             for n, salt in ((1, 0), (7, 3), (241, 12345), (1844, gen.mix(4, 0)))]
    return dict(rng=rng, mix=mixes, perm_index=perms, log_th=gen.LOG_TH,
                log_rank={str(r): gen.log_rank(r) for r in (0, 1, 2, 9, 10, 11, 99, 100, 101, 999, 1000, 12000, 40000, 80775)},
                sub_keys={w: gen.sub_keys(w, 3) for w in ("tea", "letter", "abcdefgh")},
                crc8=[dict(value=v, nbits=n, crc=custom.crc8(v, n)) for v, n in ((0, 8), (1, 8), (0xABCDEF, 24), ((1 << 70) - 3, 71))])


def lexicon(lex):
    rows = [ln.rstrip("\n").split("\t") for ln in open(gen.LEX_PATH)]
    flags = {}
    for r in rows:
        flags[r[4]] = flags.get(r[4], 0) + 1
    ans = sorted(f"{r[0]}\t{r[3]}\t{r[1]}\t{r[4]}" for r in rows if "A" in r[4])
    return dict(words=len(rows), flag_combinations=flags,
                answers=len(ans), answers_sha256=hashlib.sha256("\n".join(ans).encode()).hexdigest(),
                answers_sha256_input="sorted lines word TAB rank TAB scowl TAB flags, joined by LF, no final LF",
                lexicon_tsv_sha256=hashlib.sha256(open(gen.LEX_PATH, "rb").read()).hexdigest(),
                growable_keys_by_length={str(k): sum(1 for x in lex.grow if len(x) == k) for k in range(4, 9)},
                log_th=gen.LOG_TH)


def init():
    global LEX
    LEX = gen.Lexicon()


def level(a):
    tier, i = a
    lv = gen.endless(LEX, tier, i, gen.viable(tier))
    words = [list(w) for w in lv["words"]]
    cnt = {}
    for w in lv["words"]:
        for p in gen.word_cells(*w):
            cnt[p] = cnt.get(p, 0) + 1
    auto = [k for k, w in enumerate(lv["words"]) if all(cnt[p] == 2 for p in gen.word_cells(*w))]
    return dict(tier=tier, index=i, seed=lv["seed"], wheel=lv["wheel"], root=lv["root"], words=words,
                reveal=[list(p) for p in lv["reveal"]], autoFound=auto, difficulty=lv["difficulty"],
                step=lv["step"], ops=lv["ops"], grid=lv["grid"], metrics=lv["metrics"], score=lv["score"])


CUSTOM = [(name, s) for name in custom.SHAPES for s in (1,)] + [("ring 6x5", 2), ("block 3x3", 2), ("dense Hard-like", 7), ("mockup shape", 3)]


def fill(a):
    name, seed = a
    cells = custom.parse(custom.SHAPES[name])
    r = custom.fill(LEX, cells, seed)
    r.pop("ms", None)
    r = json.loads(json.dumps(r, default=list))
    return dict(shape=name, cells=sorted(list(p) for p in cells), seed=seed, result=r)


BLOOM_SEEDS = [0, 3, 8]   # 3 and 8 include bridge and early-dissolve stages (out/v4/dissolve_kinds_200x12.txt)


def bloom_run(seed):
    return bloom.run(LEX, bloom.grow_keys(LEX), seed, 20)


if __name__ == "__main__":
    os.makedirs(OUT, exist_ok=True)
    lex = gen.Lexicon()
    dump("vectors.json", vectors())
    dump("lexicon.json", lexicon(lex))
    dump("certified.json", {t: gen.viable(t) for t in gen.TIERS})
    with Pool(16, init) as p:
        lv = p.map(level, [(t, i) for t in gen.TIERS for i in range(50)], chunksize=1)
        cf = p.map(fill, CUSTOM, chunksize=1)
        bl = p.map(bloom_run, BLOOM_SEEDS, chunksize=1)
    dump("endless.json", lv)
    dump("custom.json", cf)
    dump("bloom.json", [dict(seed=s, stages=r) for s, r in zip(BLOOM_SEEDS, bl)])
    pairs = []
    for c in cf:
        cells = {tuple(x) for x in c["cells"]}
        code = custom.encode(cells, c["seed"])
        d = custom.decode(code)
        pairs.append(dict(cells=c["cells"], seed=c["seed"], code=code,
                          decoded=dict(gen_version=d["gen_version"], dict_version=d["dict_version"],
                                       cells=sorted(list(p) for p in d["cells"]), seed=d["seed"])))
    bad = []
    for code in (pairs[0]["code"][:-1], pairs[0]["code"] + "0", pairs[0]["code"][:3] + ("1" if pairs[0]["code"][3] != "1" else "2") + pairs[0]["code"][4:]):
        try:
            custom.decode(code)
            bad.append(dict(code=code, error=None))
        except ValueError as e:
            bad.append(dict(code=code, error=str(e)))
    dump("sharecode.json", dict(pairs=pairs, rejected=bad))
    tot = 0
    for f in sorted(os.listdir(OUT)):
        n = os.path.getsize(os.path.join(OUT, f))
        tot += n
        print(f"{f} {n} bytes")
    print("total", tot, "bytes")
