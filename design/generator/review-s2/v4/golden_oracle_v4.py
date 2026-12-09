#!/usr/bin/env python3
"""S2 v4: independent oracle for final-proto/golden/*.json (writes nothing).
usage: python3 -I -B golden_oracle_v4.py [GOLDEN_DIR] [PROTO_DIR]

Own code, from FINAL's text: SplitMix64, mix, below, unit, Feistel
perm_index, LOG_TH by exact integer test, log_rank, sub-multisets, CRC-8
(poly 0x07, MSB first, big-endian bytes), root selection and fallback seeds
of Endless, grid rendering and runs, every metric of §3.1, score, D (§5),
reveal count, autoFound, tier caps and gates.
Uses S1's code only for: loading lexicon.tsv (gen.Lexicon), near_dup, the
Bloom replay from each golden stage (bloom.next_stage, to test that the saved
record is sufficient), share-code encode/decode (round trip only).
"""
import collections, hashlib, json, math, os, sys
from fractions import Fraction
HERE = os.path.dirname(os.path.abspath(__file__))
GD = sys.argv[1] if len(sys.argv) > 1 else os.path.join(HERE, "..", "..", "final-proto", "golden")
FP = sys.argv[2] if len(sys.argv) > 2 else os.path.join(HERE, "..", "..", "final-proto")
sys.path.insert(0, FP)
import gen, bloom, custom

M = (1 << 64) - 1
fail = collections.Counter()
info = collections.Counter()


def bad(tag, cond=True):
    if cond:
        fail[tag] += 1


# ---------------------------------------------------------------- PRNG etc.
class R:
    def __init__(s, x): s.x = x & M
    def next(s):
        s.x = (s.x + 0x9E3779B97F4A7C15) & M
        z = s.x
        z = ((z ^ (z >> 30)) * 0xBF58476D1CE4E5B9) & M
        z = ((z ^ (z >> 27)) * 0x94D049BB133111EB) & M
        return z ^ (z >> 31)
    def below(s, n): return s.next() % n
    def unit(s): return (s.next() >> 11) / 2.0 ** 53


def mix(*ps):
    h = 0x243F6A8885A308D3
    for p in ps:
        h = R(h ^ (p & M)).next()
    return h


def perm(n, i, salt):
    bits = (n - 1).bit_length()
    bits = max(2, bits + (bits & 1))
    hb = bits // 2
    mk = (1 << hb) - 1
    x = i
    while True:
        a, b = x >> hb, x & mk
        for rd in range(4):
            a, b = b, a ^ (mix(salt, rd, b) & mk)
        x = (a << hb) | b
        if x < n:
            return x


TH = []
for k in range(1, 100):
    r = TH[-1] if TH else 1
    while r ** 20 < 10 ** k:
        r += 1
    TH.append(r)


def lr(r):
    return sum(1 for t in TH if t <= r)


def crc(v, nbits):
    c = 0
    for byte in v.to_bytes((nbits + 7) // 8, "big"):
        c ^= byte
        for _ in range(8):
            c = ((c << 1) ^ 7) & 255 if c & 128 else (c << 1) & 255
    return c


def subs(w, m):
    cnt = collections.Counter(w)
    ks = sorted(cnt)
    out = [""]
    for ch in ks:
        out = [s + ch * j for s in out for j in range(cnt[ch] + 1)]
    return sorted(s for s in out if len(s) >= m)


# ---------------------------------------------------------------- grids
def cells_of(words):
    c = {}
    for w, r, cc, d in words:
        for j in range(len(w)):
            p = (r + j * d, cc + j * (1 - d))
            bad("letter clash", c.get(p, w[j]) != w[j])
            c[p] = w[j]
    return c


def runs_of(c):
    out = []
    for d in (0, 1):
        for p in c:
            if (p[0] - d, p[1] - (1 - d)) in c:
                continue
            s, x = "", p
            while x in c:
                s += c[x]
                x = (x[0] + d, x[1] + (1 - d))
            if len(s) >= 2:
                out.append((s, p[0], p[1], d))
    return sorted(out)


def my_metrics(words, lex):
    cov = collections.Counter()
    dirs = collections.defaultdict(set)
    for w, r, c, d in words:
        for j in range(len(w)):
            p = (r + j * d, c + j * (1 - d))
            cov[p] += 1
            dirs[p].add(d)
    cells = set(cov)
    n = len(words)
    X = sum(1 for p in cells if len(dirs[p]) == 2)
    rs, cs = [p[0] for p in cells], [p[1] for p in cells]
    h, wd = max(rs) - min(rs) + 1, max(cs) - min(cs) + 1
    blocks = sum(1 for (r, c) in cells if {(r + 1, c), (r, c + 1), (r + 1, c + 1)} <= cells)
    ends = collections.Counter()
    hang = leaves4 = fullx = s3 = 0
    for w, r, c, d in words:
        wc = [(r + j * d, c + j * (1 - d)) for j in range(len(w))]
        idx = [j for j, p in enumerate(wc) if len(dirs[p]) == 2]
        ends[wc[0]] += 1
        ends[wc[-1]] += 1
        hang += len(idx) == 1 and idx[0] in (0, len(w) - 1)
        leaves4 += len(idx) == 1 and len(w) >= 4
        fullx += len(idx) == len(w)
        s3 += len(w) == 3 and len(idx) < 3
    elb = sum(1 for p in cells if len(dirs[p]) == 2 and ends[p] == 2)
    ws = [x[0] for x in words]
    fam = collections.Counter("".join(sorted(w)) for w in ws)
    F = lambda a, b: float(Fraction(a, b))         # correctly rounded quotient of exact ints
    return dict(n=n, neff=n - fullx, cells=len(cells), W=max(h, wd), H=min(h, wd), X=X, blocks=blocks,
                loops=X - n + 1 - blocks, hang=hang, leaves4=leaves4, fullx=fullx,
                elbow=F(elb, X) if X else 1.0, fill=F(len(cells), h * wd), cpw=F(2 * X, n), s3=s3,
                mean_len=F(sum(map(len, ws)), n), family=max(fam.values()),
                ndup=sum(gen.near_dup(ws[i], ws[j]) for i in range(n) for j in range(i + 1, n)),
                lrank=F(sum(lr(lex.rank[w]) for w in ws), 20 * n))


def my_score(m):
    return (3 * min(m["cpw"], 3) + 2 * min(m["loops"], 4) / 4 + 3 * m["fill"]
            + (m["mean_len"] - 3) - 3 * m["elbow"] - 1.5 * m["leaves4"] / m["n"])


def my_D(t, root, m):
    return ((len(root) - 4) + 0.3 * m["neff"] + 0.8 * (m["mean_len"] - 3) + (m["lrank"] - 3)
            + (1 if t["dense"] else 0) + (1 if t["min_len"] >= 4 else 0) - 0.4 * m["cpw"] - 0.03 * t["reveal"])


def fits(sub, big):
    return not collections.Counter(sub) - collections.Counter(big)


def main():
    J = lambda f: json.load(open(os.path.join(GD, f)))
    # ---- vectors
    v = J("vectors.json")
    for e in v["rng"]:
        r = R(e["seed"]); bad("rng next", [r.next() for _ in range(5)] != e["next"])
        r = R(e["seed"]); bad("rng below", [r.below(n) for n in (1, 2, 7, 1000, 1 << 40)] != e["below_1_2_7_1000_2pow40"])
        r = R(e["seed"]); bad("rng unit", [r.unit() for _ in range(3)] != e["unit"])
    for e in v["mix"]:
        bad("mix", mix(*e["parts"]) != e["mix"])
    for e in v["perm_index"]:
        bad("perm_index", [perm(e["n"], i, e["salt"]) for i in range(min(e["n"], 12))] != e["first"])
        if e["n"] <= 2000:
            bad("perm not a bijection", sorted(perm(e["n"], i, e["salt"]) for i in range(e["n"])) != list(range(e["n"])))
    bad("log_th", v["log_th"] != TH)
    for k, x in v["log_rank"].items():
        bad("log_rank sample", lr(int(k)) != x)
    for w, ks in v["sub_keys"].items():
        bad("sub_keys set", sorted(ks) != subs(w, 3))
        info["sub_keys listed in generation order, not sorted" ] += ks != sorted(ks)
    for e in v["crc8"]:
        bad("crc8", crc(e["value"], e["nbits"]) != e["crc"])
    # logRank vs exact floor(20 log10 r) and vs the float formula, r = 1..199,999
    for r in range(1, 200000):
        k0 = k = math.floor(20 * math.log10(r))        # float guess, then exact integer correction
        while k > 0 and r ** 20 < 10 ** k:
            k -= 1
        while r ** 20 >= 10 ** (k + 1):
            k += 1
        if r <= 99999:
            bad("logRank != exact floor(20 log10 r)", lr(r) != k)
            info["float floor(20*log10 r) differs from exact (r<=99999)"] += k0 != k
        else:
            info["r>=100000: logRank saturates below exact"] += lr(r) != k
        if gen.log_rank(r) != lr(r):
            bad("gen.log_rank != oracle")
    # ---- lexicon
    lex = gen.Lexicon()
    L = J("lexicon.json")
    rows = [ln.rstrip("\n").split("\t") for ln in open(gen.LEX_PATH)]
    bad("lexicon word count", L["words"] != len(rows))
    bad("lexicon tsv sha", L["lexicon_tsv_sha256"] != hashlib.sha256(open(gen.LEX_PATH, "rb").read()).hexdigest())
    bad("flag combos", L["flag_combinations"] != dict(collections.Counter(r[4] for r in rows)))
    ans = sorted(f"{r[0]}\t{r[3]}\t{r[1]}\t{r[4]}" for r in rows if "A" in r[4])
    bad("answers sha", L["answers_sha256"] != hashlib.sha256("\n".join(ans).encode()).hexdigest())
    bad("answers count", L["answers"] != len(ans))
    gk = collections.Counter(len("".join(sorted(r[0]))) for r in rows if "G" in r[4])   # words, not keys
    keys = {}
    for r in rows:
        if "G" in r[4]:
            keys["".join(sorted(r[0]))] = 1
    bad("growable keys by length", L["growable_keys_by_length"] != {str(k): sum(1 for x in keys if len(x) == k) for k in range(4, 9)})
    maxrank = max(int(r[3]) for r in rows)
    info[f"max rank in lexicon.tsv = {maxrank} (logRank saturates from {TH[-1]})"] += 1
    bad("a rank saturates logRank", maxrank >= TH[-1])
    # ---- certified
    C = J("certified.json")
    for t in gen.TIERS:
        bad("certified != viable file", C[t] != gen.viable(t))
    # ---- endless
    E = J("endless.json")
    steps = collections.Counter()
    for lv in E:
        t, tier, i = gen.TIERS[lv["tier"]], lv["tier"], lv["index"]
        rl = C[tier]
        n = len(rl)
        root = rl[perm(n, i % n, mix(t["id"], i // n))]
        bad("endless root", root != lv["root"])
        seeds = [i + 1, mix(i, 1) & 0x7FFFFFFF, mix(i, 2) & 0x7FFFFFFF, 0]
        bad("endless seed for step", seeds[lv["step"]] != lv["seed"])
        info["endless seed != FINAL §2.5 text mix(i,k) (unmasked)"] += lv["step"] in (1, 2) and lv["seed"] != mix(i, lv["step"])
        steps[(tier, lv["step"])] += 1
        ws = [tuple(x) for x in lv["words"]]
        c = cells_of(ws)
        H = max(p[0] for p in c) + 1
        W = max(p[1] for p in c) + 1
        bad("not normalised", min(p[0] for p in c) != 0 or min(p[1] for p in c) != 0 or H > W)
        g = ["".join(c.get((r, cc), ".") for cc in range(W)) for r in range(H)]
        bad("grid != words", g != lv["grid"])
        bad("grid runs != word list", runs_of(c) != sorted(ws))
        bw, bh = t["box"]
        bad("over tier box", W > bw or H > bh)
        bad("wheel not a permutation of root", sorted(lv["wheel"]) != sorted(lv["root"]))
        bad("root not placed", root not in [x[0] for x in ws])
        bad("root length outside tier wheel", not t["wheel"][0] <= len(root) <= t["wheel"][1])
        for w, *_ in ws:
            bad("word not spellable from root", not fits(w, root))
            bad("word not an answer", w not in lex.by_key.get("".join(sorted(w)), ()))
            bad("word over tier caps", lex.rank[w] > t["rank"] or lex.scowl[w] > (t["scowl3"] if len(w) == 3 else t["scowl"]))
            info["word shorter than min_len (incidental run in dense tier)"] += len(w) < t["min_len"]
        bad("duplicate word", len({x[0] for x in ws}) != len(ws))
        m = my_metrics(ws, lex)
        for k in m:
            if m[k] != lv["metrics"].get(k):
                bad(f"metric {k}")
        bad("metric keys", set(m) != set(lv["metrics"]))
        bad("score field != score(m) + neff (the pick key)", my_score(lv["metrics"]) + lv["metrics"]["neff"] != lv["score"])
        info["golden score field is score(m) + neff, not score(m)"] += my_score(lv["metrics"]) != lv["score"]
        bad("difficulty (FINAL §5 text: -0.4*cpw)", my_D(t, root, lv["metrics"]) != lv["difficulty"])
        cov = collections.Counter(p for w in ws for p in [(w[1] + j * w[3], w[2] + j * (1 - w[3])) for j in range(len(w[0]))])
        cross = {p for p, k in cov.items() if k == 2}
        rev = [tuple(p) for p in lv["reveal"]]
        bad("reveal not crossing/distinct", not set(rev) <= cross or len(set(rev)) != len(rev))
        bad("reveal count", len(rev) != min(len(cross), (t["reveal"] * m["cells"] + 50) // 100))
        auto = [k for k, w in enumerate(ws) if all(cov[(w[1] + j * w[3], w[2] + j * (1 - w[3]))] == 2 for j in range(len(w[0])))]
        bad("autoFound", auto != lv["autoFound"])
        gt = t["gate"]
        bad("gate loops", m["loops"] < gt.get("loops", -99))
        bad("gate blocks (open must be 0)", (m["blocks"] < gt.get("blocks", 0)) if t["dense"] else m["blocks"] != 0)
        bad("gate fullx", m["fullx"] > gt.get("fullx", 99))
        bad("gate elbow", "elbow" in gt and m["elbow"] > gt["elbow"])
        bad("gate neff range", not t["n"][0] <= m["neff"] <= t["n"][1])
        bad("cap family", m["family"] > t["family"])
        bad("cap ndup", m["ndup"] > t["ndup"])
        bad("cap s3", m["s3"] > t["s3"])
        bad("hang", m["hang"] != 0)
    info[f"endless indices covered: max {max(x['index'] for x in E)}; smallest certified list {min(len(x) for x in C.values())}"] += 1
    info["endless (tier, step) coverage: " + json.dumps(sorted(f"{a}:{b}={c}" for (a, b), c in steps.items()))] += 1
    # ---- custom
    for f in J("custom.json"):
        res = f["result"]
        cells = {tuple(p) for p in f["cells"]}
        r0, c0 = min(p[0] for p in cells), min(p[1] for p in cells)
        norm = {(r - r0, c - c0) for r, c in cells}
        d = custom.decode(res["code"])
        bad("custom code decode", d["cells"] != norm or d["seed"] != f["seed"] & 0xFFFFFF)
        bad("custom code encode", custom.encode(cells, f["seed"]) != res["code"])
        if not res["ok"]:
            info["custom no-fill cases"] += 1
            continue
        slots = [(dd, [tuple(p) for p in cs]) for dd, cs in res["slots"]]
        bad("slots do not cover the shape", {p for _, cs in slots for p in cs} != norm)
        bad("slot/word count", len(slots) != len(res["words"]))
        letters = {}
        for (dd, cs), w in zip(slots, res["words"]):
            bad("word length != slot", len(w) != len(cs))
            for p, ch in zip(cs, w):
                bad("custom letter clash", letters.get(p, ch) != ch)
                letters[p] = ch
            bad("custom word not spellable from root", not fits(w, res["root"]))
            bad("custom word not an answer", w not in lex.by_key.get("".join(sorted(w)), ()))
        bad("custom wheel_len", len(res["root"]) != res["wheel_len"])
        placed = [(w, cs[0][0], cs[0][1], dd) for (dd, cs), w in zip(slots, res["words"])]
        bad("custom runs != words", sorted(x[0] for x in runs_of(cells_of(placed))) != sorted(res["words"]))
        bad("custom duplicate word", len(set(res["words"])) != len(res["words"]))
    # ---- sharecode
    S = J("sharecode.json")
    for p in S["pairs"]:
        cells = {tuple(x) for x in p["cells"]}
        bad("sharecode encode", custom.encode(cells, p["seed"]) != p["code"])
        d = custom.decode(p["code"])
        bad("sharecode decode", sorted(list(x) for x in d["cells"]) != p["decoded"]["cells"] or d["seed"] != p["decoded"]["seed"])
    for rj in S["rejected"]:
        try:
            custom.decode(rj["code"]); got = None
        except ValueError as e:
            got = str(e)
        bad("sharecode rejection", got != rj["error"] or got is None)
    # ---- bloom: chain sufficiency and own invariants
    B = J("bloom.json")
    G = bloom.grow_keys(lex)
    kinds = collections.Counter()
    for run in B:
        st = run["stages"]
        bad("bloom stage 1", json.dumps(bloom.first_stage(lex, G, run["seed"]), sort_keys=True) != json.dumps(st[0], sort_keys=True))
        seen, prevset = set(), set()
        for k, e in enumerate(st):
            kinds[e["kind"]] += 1
            if k:
                rec = {x: st[k - 1][x] for x in ("stage", "wheel", "words", "tabu", "used")}
                nx = bloom.next_stage(lex, G, run["seed"], rec)
                bad("bloom stage != next_stage(minimal previous record)", json.dumps(nx, sort_keys=True) != json.dumps(e, sort_keys=True))
                p = st[k - 1]
                bad("used not prev.used + added", e["used"] != p["used"] + e["added"])
                bad("tabu", e["tabu"] != (p["tabu"] + [e["wheel"]])[-6:])
            ws = [tuple(x) for x in e["words"]]
            c = cells_of(ws)
            bad("bloom runs != words", runs_of(c) != sorted(ws))
            rs, cs = [q[0] for q in c], [q[1] for q in c]
            bad("bloom box", max(rs) - min(rs) + 1 > 8 or max(cs) - min(cs) + 1 > 10)
            for x in ws:
                if x not in prevset:
                    bad("bloom repeat in golden", x[0] in seen)
                    seen.add(x[0])
            prevset = set(ws)
            for w in e["added"]:
                bad("bloom added not spellable", not fits(w, e["wheel"]))
    info["bloom kinds covered: " + json.dumps(dict(sorted(kinds.items())))] += 1
    print("S2 golden oracle v4:", os.path.abspath(GD))
    print("FAILURES:", dict(sorted(fail.items())) or "none")
    for k, x in sorted(info.items()):
        print("info:", k, x)


if __name__ == "__main__":
    main()
