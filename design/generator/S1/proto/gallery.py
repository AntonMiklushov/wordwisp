#!/usr/bin/env python3
"""usage: python3 -I gallery.py DATA_DIR OUT_HTML

Generates 12 levels (3 per tier) plus the rejected mockup as a reference,
validates each one, and writes one self-contained HTML page. Levels are the
first passing seeds counted up from seed 1 for each (tier, wheel size); the
page states how many seeds were skipped, so nothing is hand-picked.
"""
import html, os, sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gen
from validate import validate, metrics

PLAN = [("easy", 5), ("easy", 5), ("easy", 5),
        ("medium", 5), ("medium", 6), ("medium", 6),
        ("hard", 6), ("hard", 7), ("hard", 7),
        ("expert", 7), ("expert", 8), ("expert", 8)]
COLORS = {"easy": "#cdeccd", "medium": "#cfe3f7", "hard": "#f7dcc8", "expert": "#e3d3f3"}

MOCKUP = [("stone", 0, 0, "H"), ("notes", 0, 3, "V"), ("sent", 0, 0, "V"),
          ("tone", 3, 0, "H"), ("set", 4, 3, "H"), ("ton", 4, 5, "V")]


def mockup_level(lex):
    g = [["."] * 6 for _ in range(7)]
    for w, r, c, d in MOCKUP:
        for i, ch in enumerate(w):
            rr, cc = (r + i, c) if d == "V" else (r, c + i)
            g[rr][cc] = ch
    rows = ["".join(x) for x in g]
    m = metrics(rows)
    lx = gen.lexical([w for w, *_ in MOCKUP], lex)
    m["ndup"] = lx["ndup"]
    t = gen.TIERS["easy"]
    fails = gen.gate_fail(m, t) + (["box"] if max(m["w"], m["h"]) > gen.box_for(5) else [])
    bonus = [w for w in lex.spellable(lex.bonus_list, "stone") if w not in {x[0] for x in MOCKUP}]
    return {"tier": "reference", "seed": "-", "wheel": "stone", "grid": rows, "reveal": [],
            "words": [{"w": w} for w, *_ in MOCKUP], "bonus": bonus, "metrics": m, "lex": lx,
            "score": gen.level_score(m, t), "fails": fails, "difficulty": gen.difficulty(m, lx, 5, t),
            "wheel_classes": gen.richness(lex, "stone", t)[1], "ok": False, "skipped": 0, "errors": []}


def card(lv):
    m, lx = lv["metrics"], lv["lex"]
    rows = lv["grid"]
    rev = {tuple(x) for x in lv["reveal"]}
    cells = []
    for r, row in enumerate(rows):
        for c, ch in enumerate(row):
            if ch == ".":
                cells.append('<i class="e"></i>')
            else:
                cls = "c rv" if (r, c) in rev else "c"
                cells.append(f'<i class="{cls}">{ch.upper()}</i>')
    grid = (f'<div class="grid" style="grid-template-columns:repeat({len(rows[0])},1fr);'
            f'width:{len(rows[0])*30}px">' + "".join(cells) + "</div>")
    n = len(lv["wheel"])
    import math
    wl = []
    for i, ch in enumerate(lv["wheel"]):
        a = -math.pi / 2 + i * 2 * math.pi / n
        x, y = 50 + 34 * math.cos(a), 50 + 34 * math.sin(a)
        wl.append(f'<text x="{x:.1f}" y="{y:.1f}">{ch.upper()}</text>')
    wheel = f'<svg class="wheel" viewBox="0 0 100 100"><circle cx="50" cy="50" r="47"/>{"".join(wl)}</svg>'
    words = sorted((x["w"] for x in lv["words"]), key=lambda w: (-len(w), w))
    wtxt = " ".join(html.escape(w.upper()) for w in words)
    status = ("PASS" if lv["ok"] else "FAIL: " + ", ".join(lv["fails"]))
    if lv["errors"]:
        status += " | INVALID: " + "; ".join(lv["errors"])
    met = (f'n {m["n"]} · cells {m["cells"]} · box {m["w"]}×{m["h"]}<br>'
           f'X {m["X"]:.2f} · X2 {m["X2"]:.2f} · cyc {m["cyc"]} · F {m["F"]:.2f}<br>'
           f'leaves4 {m["leaves4"]} · hang {m["hang"]} · tail {m["tail"]} · s3 {m["s3"]:.2f} · L̄ {m["Lbar"]:.2f}<br>'
           f'ndup {lx["ndup"]} · plural {lx["plural"]} · anag_max {lx["anag_max"]} · rarity {lx["rarity"]:.2f}<br>'
           f'wheel classes {lv["wheel_classes"]} · score {lv["score"]:.2f} · difficulty {lv["difficulty"]:.2f}')
    skipped = "" if lv["tier"] == "reference" else f' · seeds skipped {lv["skipped"]}'
    head = (f'{lv["tier"].upper()} · wheel {n} · seed {lv["seed"]}{skipped}' if lv["tier"] != "reference"
            else "REFERENCE · rejected mockup (design/mockup.html)")
    bg = COLORS.get(lv["tier"], "#eee")
    return (f'<section class="card" style="--tint:{bg}"><h2>{head}</h2>'
            f'<div class="row">{grid}{wheel}</div>'
            f'<p class="words"><b>Grid words ({len(words)}):</b> {wtxt}</p>'
            f'<p><b>Bonus words available:</b> {len(lv["bonus"])}</p>'
            f'<p class="met">{met}</p><p class="st {"ok" if lv["ok"] else "bad"}">{html.escape(status)}</p></section>')


CSS = """
body{font:14px/1.4 system-ui,sans-serif;background:#faf8f5;color:#333;margin:24px}
h1{font-size:20px;margin:0 0 4px} .sub{color:#666;margin:0 0 18px;max-width:900px}
.cards{display:grid;grid-template-columns:repeat(auto-fill,minmax(340px,1fr));gap:16px}
.card{background:#fff;border-radius:14px;padding:14px;border-top:8px solid var(--tint);box-shadow:0 1px 3px #0001}
.card h2{font-size:13px;margin:0 0 10px;color:#555;letter-spacing:.03em}
.row{display:flex;gap:14px;align-items:center;justify-content:space-between}
.grid{display:grid;gap:2px}
.grid i{aspect-ratio:1;display:grid;place-items:center;font-style:normal;font-weight:600;font-size:14px;border-radius:5px}
.grid i.c{background:var(--tint);color:#333}
.grid i.rv{outline:2px dashed #888;outline-offset:-3px}
.wheel{width:104px;height:104px;flex:none}
.wheel circle{fill:#f1eee9}
.wheel text{font-weight:600;font-size:15px;text-anchor:middle;dominant-baseline:central;fill:#444}
.words{word-break:break-word} .met{font:12px/1.5 ui-monospace,monospace;color:#555}
.st{font-weight:600;font-size:12px} .ok{color:#2a7a3a} .bad{color:#b0412e}
"""


def main(data, out):
    lex, roots = gen.load(data)
    levels = [mockup_level(lex)]
    used = {}
    for tier, wl in PLAN:
        seed = used.get((tier, wl), 0)
        skipped = 0
        while True:
            seed += 1
            lv = gen.generate(lex, roots, tier, seed, wheel_len=wl)
            if lv.get("ok"):
                break
            skipped += 1
        used[(tier, wl)] = seed
        lv["skipped"] = skipped
        lv["errors"] = validate(lv, lex.size, lex.bonus, lv["box"], gen.TIERS[tier]["min_len"])
        levels.append(lv)
        print(tier, wl, seed, lv["wheel"], lv["errors"] or "valid", file=sys.stderr)
    body = "".join(card(lv) for lv in levels)
    page = (f'<!doctype html><html lang="en"><head><meta charset="utf-8">'
            f'<meta name="viewport" content="width=device-width,initial-scale=1">'
            f'<title>S1 generator gallery</title><style>{CSS}</style></head><body>'
            f'<h1>S1 level generator gallery ({gen.GEN_VERSION})</h1>'
            f'<p class="sub">Generated by proto/gallery.py, validated by proto/validate.py. '
            f'For each tier and wheel size the first passing seeds counting up from 1 are shown. '
            f'Dashed cells are letters revealed at start. Metrics: X crossings per word, X2 share of words '
            f'with ≥2 crossings, cyc independent loops (crossings − words + 1), F bounding-box fill, '
            f'leaves4 words ≥4 letters with one crossing, hang leaves crossed at an end letter, '
            f'tail uncrossed end letters beyond 2, s3 share of 3-letter words, ndup sameness pairs (shared prefix ≥ max(3, shorter−1) or same letters), infl share of stem+s/es/ed/ing words.</p>'
            f'<div class="cards">{body}</div></body></html>')
    open(out, "w").write(page)


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
