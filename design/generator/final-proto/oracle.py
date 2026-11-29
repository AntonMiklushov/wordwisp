#!/usr/bin/env python3
"""Independent level oracle: works from the rendered grid and the level
record only, not from the generator's state or metrics code. Each check is
one executable invariant listed in FINAL.md section 10."""
import re

BLOCKED = None


def runs(grid):
    H, W = len(grid), len(grid[0])
    out = []
    for r in range(H):
        for m in re.finditer(r"[a-z]{2,}", grid[r]):
            out.append((m.group(), r, m.start(), 0))
    for c in range(W):
        col = "".join(grid[r][c] for r in range(H))
        for m in re.finditer(r"[a-z]{2,}", col):
            out.append((m.group(), m.start(), c, 1))
    return out


def check(lv, lex, t):
    errs = []
    g = lv["grid"]
    H, W = len(g), len(g[0])
    words = sorted(tuple(w) for w in lv["words"])
    if sorted(runs(g)) != words:
        errs.append("runs != words at positions")
    ws = [w[0] for w in words]
    if len(set(ws)) != len(ws):
        errs.append("duplicate word")
    cells = {(r, c) for r in range(H) for c in range(W) if g[r][c] != "."}
    start = min(cells)
    seen, st = {start}, [start]
    while st:
        r, c = st.pop()
        for q in ((r + 1, c), (r - 1, c), (r, c + 1), (r, c - 1)):
            if q in cells and q not in seen:
                seen.add(q)
                st.append(q)
    if seen != cells:
        errs.append("disconnected")
    if W > t["box"][0] or H > t["box"][1]:      # levels are rendered with W >= H
        errs.append(f"box {W}x{H}")
    wheel = lv["wheel"]
    if sorted(wheel) != sorted(lv["root"]) or lv["root"] not in ws:
        errs.append("wheel/root")
    for w in ws:
        if any(w.count(ch) > wheel.count(ch) for ch in w):
            errs.append("unspellable " + w)
        if not lex.ok(w, t) or w not in lex.by_key.get("".join(sorted(w)), ()):
            errs.append("not an answer within caps " + w)
        if len(w) < 3:
            errs.append("short " + w)
    if lex.rank[lv["root"]] > t["root_rank"]:
        errs.append("root over cap")
    # structure recomputed here, independently of gen.metrics
    cnt = {}
    for w, r, c, d in words:
        for j in range(len(w)):
            p = (r + j * d, c + j * (1 - d))
            cnt[p] = cnt.get(p, 0) + 1
    hang = fullx = 0
    for w, r, c, d in words:
        idx = [j for j in range(len(w)) if cnt[(r + j * d, c + j * (1 - d))] == 2]
        if len(idx) == 1 and idx[0] in (0, len(w) - 1):
            hang += 1
        fullx += len(idx) == len(w)
        if t["dense"] and t["min_len"] > 3 and len(w) == 3 and len(idx) < 3:
            errs.append("chosen 3-letter word in a min-length-4 tier " + w)
    X = sum(1 for v in cnt.values() if v == 2)
    blocks = sum(1 for (r, c) in cells if {(r + 1, c), (r, c + 1), (r + 1, c + 1)} <= cells)
    loops = X - len(words) + 1 - blocks
    gt = t["gate"]
    if hang:
        errs.append("hanging word")
    if fullx > gt["fullx"]:
        errs.append("fullx")
    if not t["n"][0] <= len(words) - fullx <= t["n"][1]:
        errs.append("word count")
    if loops < gt["loops"]:
        errs.append("loops")
    if t["dense"] and blocks < gt["blocks"]:
        errs.append("blocks")
    if not t["dense"] and blocks:
        errs.append("block in open tier")
    if not t["dense"]:
        for w, r, c, d in words:   # open: no side contact outside crossings
            for j in range(len(w)):
                p = (r + j * d, c + j * (1 - d))
                if cnt[p] == 1:
                    for q in ((p[0] + (1 - d), p[1] + d), (p[0] - (1 - d), p[1] - d)):
                        if q in cells:
                            errs.append("side contact")
    import gen   # near_dup predicate shared with the generator (not independent); counts are recomputed here
    fam = {}
    for w in ws:
        fam["".join(sorted(w))] = fam.get("".join(sorted(w)), 0) + 1
    pairs = [(a, b) for i, a in enumerate(ws) for b in ws[i + 1:]]
    if max(fam.values()) > t["family"]:
        errs.append("family")
    if sum(gen.near_dup(a, b) for a, b in pairs) > t["ndup"]:
        errs.append("near-duplicates")
    for p in lv["reveal"]:
        if cnt.get(tuple(p)) != 2:
            errs.append("reveal not on a crossing")
    if len(lv["reveal"]) != (t["reveal"] * len(cells) + 50) // 100:
        errs.append("reveal count")
    if "elbow" in gt:
        ends = {}
        for w, r, c, d in words:
            for p in ((r, c), (r + (len(w) - 1) * d, c + (len(w) - 1) * (1 - d))):
                ends[p] = ends.get(p, 0) + 1
        if X and sum(1 for p, v in cnt.items() if v == 2 and ends.get(p) == 2) / X > gt["elbow"] + 1e-9:
            errs.append("elbow")
    s3 = 0
    for w, r, c, d in words:
        if len(w) == 3 and any(cnt[(r + j * d, c + j * (1 - d))] == 1 for j in range(3)):
            s3 += 1
    if s3 > t["s3"]:
        errs.append("s3")
    return errs


def bonus_ok(lv, lex, bonus):
    """Bonus set = every bonus-valid word spellable from the wheel minus grid
    words, recomputed by a full scan (independent of the sub-multiset index)."""
    grid = {w[0] for w in lv["words"]}
    wheel = lv["wheel"]
    want = sorted(w for k, ws in lex.bonus_key.items() for w in ws
                  if w not in grid and all(w.count(ch) <= wheel.count(ch) for ch in w))
    # hidden words (flag H): accepted as bonus, never listed
    hidden = [w for w in lex.hidden if all(w.count(ch) <= wheel.count(ch) for ch in w)]
    return (sorted(bonus) == want and not set(hidden) & set(bonus)
            and all(lex.classify(w, grid, wheel) == "HIDDEN" for w in hidden if w not in grid))
