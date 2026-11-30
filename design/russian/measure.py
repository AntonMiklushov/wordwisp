"""Certify Russian roots and benchmark 500 Endless levels per tier."""
import argparse
from collections import Counter
from functools import partial
import gzip
import hashlib
from heapq import nsmallest
import json
from multiprocessing import get_context
from statistics import mean, median
import sys
from types import SimpleNamespace

from build import DATA, HERE, VOWELS, wheel_ok

sys.path.insert(0, str(HERE / "proto"))
import gen
import oracle

LEX = None
SURFACE = {}
TOP_SURFACE = set()
LEVELS = 500


def check_level(level, t):
    # The pinned oracle recognises ASCII runs. Substitute one symbol per
    # wheel letter, avoiding symbols that could match English suffix rules.
    words = {w for w, *_ in level["words"]}
    table = str.maketrans(dict(zip(sorted(set(level["wheel"])), "abcfhjkmopqtuvwxz")))
    enc = lambda w: w.translate(table)
    originals = {enc(w): w for w in words}
    assert len(originals) == len(words)
    encoded = dict(level, wheel=enc(level["wheel"]), root=enc(level["root"]),
                   grid=[enc(row) for row in level["grid"]],
                   words=[(enc(w), *coords) for w, *coords in level["words"]])
    lex = SimpleNamespace(
        rank={w: LEX.rank[orig] for w, orig in originals.items()},
        by_key={gen.key(w): [x for x in originals if gen.key(x) == gen.key(w)
                            and originals[x] in LEX.by_key.get(gen.key(originals[x]), ())]
                for w in originals},
        ok=lambda w, tier: LEX.ok(originals[w], tier),
    )
    errors = oracle.check(encoded, lex, t)
    assert t["wheel"][0] <= len(level["wheel"]) <= t["wheel"][1] and wheel_ok(level["root"])
    assert not errors, (level["root"], errors, level["grid"])


def metrics(level, t, full_scan=False):
    wheel = level["wheel"]
    words = {w for w, *_ in level["words"]}
    answers = set(LEX.spell(wheel, t["min_len"]))
    common = {w for w in answers if LEX.ok(w, t) and 0 < LEX.rank[w] <= (12000 if len(w) >= 5 else 5000)}
    assert 3 * len(common & words) >= 2 * len(common), (wheel, common - words)
    assert not any(len(w) >= 5 for w in common - words), (wheel, common - words)
    traceable = set(LEX.spell(wheel, 3, LEX.bonus_key))
    bonus = traceable - words
    if full_scan:
        assert oracle.bonus_ok(level, LEX, bonus), wheel

    grid = {w for w in words if len(w) >= t["min_len"]}
    listed = {w for w in traceable if len(w) >= t["min_len"]} | grid
    cells = Counter(p for row in level["words"] for p in gen.word_cells(*row))
    auto = {w for w, *coords in level["words"] if all(cells[p] == 2 for p in gen.word_cells(w, *coords))}
    order = sorted(listed, key=lambda w: (LEX.rank[w] or sys.maxsize, w))
    primary = player(order, grid, auto)
    surface = player(sorted(listed, key=surface_order), grid, auto)
    # The tutorial teaches the noun rule. Off-grid nouns still compete with answers.
    noun_order = sorted(order, key=lambda w: w not in answers)
    noun_first = next(w for w in noun_order if w not in auto)
    surface_first = min((traceable | words) - auto, key=surface_order)
    return dict(
        **primary, surface=surface, noun_first=player(noun_order, grid, auto),
        listed_bonus=len(bonus), top5k_bonus=bool(bonus & TOP_SURFACE),
        top5k_surface_first=surface_first in bonus and surface_first in TOP_SURFACE,
        top5k_noun_first=noun_first in bonus and noun_first in TOP_SURFACE,
        miss5k=sum(len(w) >= 4 and 0 < LEX.rank[w] <= 5000 for w in answers - words),
        obvious_coverage=len(common & words) / len(common) if common else 1.0,
        neff=len(words - auto),
    )


def surface_order(word):
    return -SURFACE.get(word, 0), word


def player(order, grid, auto):
    halfway = (len(grid) + 1) // 2
    hits = [i for i, w in enumerate(order) if w in grid]
    depths, rarest = Counter(), {}
    for w in order:
        if w not in auto:
            depths[len(w)] += 1
            if w in grid:
                rarest[len(w)] = depths[len(w)]
    return dict(E=sum(rarest.values()), b50=hits[halfway - 1] + 1 - halfway,
                p_at_n=sum(w in grid for w in order[:len(grid)]) / len(grid))


def probe(tier, root):
    level, ops, _ = gen.generate(LEX, tier, root, gen.PROBE_SEED)
    if level is None:
        return None
    t = gen.TIERS[tier]
    check_level(level, t)
    assert ops <= t["budget"] + 5000
    return root, metrics(level, t)


def deliver(tier, roots, i):
    t = gen.TIERS[tier]
    level = gen.endless(LEX, tier, i, roots)
    check_level(level, t)
    assert level["step"] <= gen.RETRY_SEEDS + 1
    assert level["ops"] <= 4 * (t["budget"] + 5000)
    return level, metrics(level, t, full_scan=i < 50)


def p90(values):
    return sorted(values)[len(values) * 9 // 10]


def summary(rows):
    if not rows:
        return {}
    return dict(**player_summary(rows), surface=player_summary([r["surface"] for r in rows]),
                noun_first=player_summary([r["noun_first"] for r in rows]),
                listed_bonus_median=median(r["listed_bonus"] for r in rows),
                top5k_bonus_count=sum(r["top5k_bonus"] for r in rows),
                top5k_surface_first_count=sum(r["top5k_surface_first"] for r in rows),
                top5k_noun_first_count=sum(r["top5k_noun_first"] for r in rows),
                miss5k_zero=mean(r["miss5k"] == 0 for r in rows),
                obvious_coverage=mean(r["obvious_coverage"] for r in rows),
                neff_median=median(r["neff"] for r in rows))


def player_summary(rows):
    efforts = [r["E"] for r in rows]
    bonuses = [r["b50"] for r in rows]
    return dict(E_median=median(efforts), E_p90=p90(efforts),
                b50_median=median(bonuses), b50_p90=p90(bonuses),
                P_at_n=mean(r["p_at_n"] for r in rows))


def load_surfaces(path):
    with path.open(encoding="utf-8") as source:
        return {word: int(count) for word, _, count, *_ in map(str.split, source) if count != "0"}


def top_surfaces(path):
    with gzip.open(path, "rt", encoding="utf-8") as source:
        top = nsmallest(5000, ((-int(count), word) for word, count in map(str.split, source)))
    assert len(top) == 5000
    return {word for _, word in top}


def replay(pool, tiers):
    prior = json.loads((HERE / "measurements.json").read_text())["tiers"]
    jobs = [(tier, gen.viable(tier), i) for tier in tiers for i in range(LEVELS)]
    results = pool.starmap(deliver, jobs, chunksize=2)
    report = {}
    for j, tier in enumerate(tiers):
        levels, rows = zip(*results[j * LEVELS:(j + 1) * LEVELS])
        baseline = prior[tier]
        assert hashlib.sha256(json.dumps(levels, sort_keys=True).encode()).hexdigest() == baseline["level_sha256"]
        measured = summary(rows)
        for field in ("E_median", "E_p90", "surface", "obvious_coverage"):
            assert measured[field] == baseline[field], (tier, field)
        for field in ("pool", "delivered", "distinct_roots", "missing_obvious_5plus", "wheel",
                      "word_range", "root_rank", "grid_rank", "level_sha256"):
            measured[field] = baseline[field]
        assert measured["top5k_surface_first_count"] <= measured["top5k_bonus_count"]
        assert measured["top5k_noun_first_count"] <= measured["top5k_bonus_count"]
        assert measured["noun_first"]["E_median"] <= measured["E_median"]
        report[tier] = measured
        print(tier, json.dumps(measured), flush=True)
    (HERE / "rule-aware.json").write_text(json.dumps(report, indent=2) + "\n")


def run(pool, tier, stride):
    t = gen.TIERS[tier]
    roots = [w for w in gen.roots(LEX, tier) if wheel_ok(w)]
    roots = sorted(roots, key=lambda w: (len(w), LEX.rank[w], w))[::stride]
    print(f"{tier} probing {len(roots)} roots {dict(Counter(map(len, roots)))}", flush=True)
    certified = []
    for i, result in enumerate(pool.imap_unordered(partial(probe, tier), roots, chunksize=4), 1):
        if result:
            certified.append(result)
        if i % 250 == 0:
            print(f"{tier} {i}/{len(roots)} checked, {len(certified)} passing", flush=True)
    certified.sort(key=lambda row: (-row[1]["obvious_coverage"], row[0]))
    chosen = certified[:len(certified) // 5 * 5]
    chosen.sort(key=lambda row: (row[1]["E"], row[0]))
    viable = [root for root, _ in chosen]
    letters = Counter("".join(viable))
    report = dict(tier=tier, wheel=t["wheel"], root_rank=t["root_rank"], grid_rank=t["rank"],
                  word_range=t["n"], candidates=len(roots), candidates_by_length=Counter(map(len, roots)),
                  passed=len(certified), pool=len(viable), pool_by_length=Counter(map(len, viable)),
                  probe=summary([m for _, m in certified]),
                  certified_letter_counts=letters,
                  certified_vowel_share=sum(letters[v] for v in VOWELS) / letters.total() if letters else None)
    print(json.dumps(report, ensure_ascii=False), flush=True)
    if stride == 1 and viable:
        (DATA / f"viable_{tier}.txt").write_text("\n".join(viable) + "\n", encoding="utf-8")
        levels, rows = zip(*pool.map(partial(deliver, tier, viable), range(LEVELS), chunksize=2))
        phase1 = [row["E"] for row in rows[1::5]]
        phase3 = [row["E"] for row in rows[3::5]]
        report.update(summary(rows), delivered=len(levels), oracle_errors=0, missing_obvious_5plus=0,
                      distinct_roots=len({level["root"] for level in levels}),
                      fallback_steps=Counter(level["step"] for level in levels),
                      phase3_above_phase1=mean(b > a for a in phase1 for b in phase3),
                      level_sha256=hashlib.sha256(json.dumps(levels, sort_keys=True).encode()).hexdigest())
        assert report["distinct_roots"] == min(LEVELS, len(viable))
        print(json.dumps(report, ensure_ascii=False), flush=True)
    elif stride == 1:
        report["delivered"] = 0
    prefix = "sample" if stride != 1 else "tier"
    (DATA / f"{prefix}-{tier}.json").write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n")
    return report


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("tiers", nargs="*", metavar="TIER")
    parser.add_argument("--replay", action="store_true", help="score the pinned 500 levels per tier")
    parser.add_argument("--stride", type=int, default=1)
    parser.add_argument("--workers", type=int, default=8)
    args = parser.parse_args()
    if set(args.tiers) - gen.TIERS.keys() or args.stride < 1 or args.workers < 1:
        parser.error("Use tiers easy, medium, hard, expert and positive stride and workers")
    LEX = gen.Lexicon()
    SURFACE = load_surfaces(DATA / "lexicon.tsv")
    TOP_SURFACE = top_surfaces(DATA / "surface-counts.tsv.gz")
    tiers = list(dict.fromkeys(args.tiers or gen.TIERS))
    result = []
    with get_context("fork").Pool(args.workers) as pool:
        if args.replay:
            replay(pool, tiers)
        else:
            for tier in tiers:
                result.append(run(pool, tier, args.stride))
    if not args.replay and args.stride == 1:
        print(f"delivery={all(r.get('delivered') == LEVELS for r in result)} "
              f"pool_target={all(r['pool'] >= 500 for r in result)}", flush=True)
