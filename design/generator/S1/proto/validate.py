"""Independent level validator and metric scanner.

It reads only the final letter grid, the wheel and the dictionary. It does not
reuse any placer state, so a placer bug cannot hide from it.
"""
from collections import Counter


def scan(grid_rows):
    """grid_rows: list of equal-length strings, '.' = empty.
    Returns runs: list of (word, r, c, 'H'|'V') for maximal runs of len >= 2."""
    h = len(grid_rows)
    w = len(grid_rows[0]) if h else 0
    runs = []
    for r in range(h):
        c = 0
        while c < w:
            if grid_rows[r][c] != ".":
                c2 = c
                while c2 < w and grid_rows[r][c2] != ".":
                    c2 += 1
                if c2 - c >= 2:
                    runs.append((grid_rows[r][c:c2], r, c, "H"))
                c = c2
            else:
                c += 1
    for c in range(w):
        r = 0
        while r < h:
            if grid_rows[r][c] != ".":
                r2 = r
                while r2 < h and grid_rows[r2][c] != ".":
                    r2 += 1
                if r2 - r >= 2:
                    runs.append(("".join(grid_rows[k][c] for k in range(r, r2)), r, c, "V"))
                r = r2
            else:
                r += 1
    return runs


def validate(level, answers, bonus, max_box, min_len):
    """Return list of error strings (empty = valid)."""
    errs = []
    g = level["grid"]
    h, w = len(g), len(g[0])
    if max(h, w) > max_box:
        errs.append(f"box {w}x{h} > {max_box}")
    runs = scan(g)
    words = [x[0] for x in runs]
    declared = sorted(x["w"] for x in level["words"])
    if sorted(words) != declared:
        errs.append(f"runs {sorted(words)} != declared {declared}")
    if sorted(runs) != sorted((x["w"], x["r"], x["c"], x["d"]) for x in level["words"]):
        errs.append("declared word positions do not match the grid")
    for rc in level.get("reveal", []):
        if g[rc[0]][rc[1]] == ".":
            errs.append(f"reveal {rc} is an empty cell")
    if len(set(words)) != len(words):
        errs.append("duplicate word in grid")
    wheel = Counter(level["wheel"])
    for x in words:
        if x not in answers:
            errs.append(f"{x} not in answer list")
        if x not in bonus:
            errs.append(f"{x} not in bonus dictionary")
        if len(x) < min_len:
            errs.append(f"{x} shorter than {min_len}")
        if Counter(x) - wheel:
            errs.append(f"wheel cannot spell {x}")
    for b in level["bonus"]:
        if b not in bonus or Counter(b) - wheel or b in words:
            errs.append(f"bad bonus {b}")
    cells = [(r, c) for r in range(h) for c in range(w) if g[r][c] != "."]
    covered = set()
    for x, r, c, d in runs:
        for i in range(len(x)):
            covered.add((r + i, c) if d == "V" else (r, c + i))
    if set(cells) != covered:
        errs.append("isolated letter not in any word")
    if cells:
        seen = {cells[0]}
        stack = [cells[0]]
        cs = set(cells)
        while stack:
            r, c = stack.pop()
            for q in ((r + 1, c), (r - 1, c), (r, c + 1), (r, c - 1)):
                if q in cs and q not in seen:
                    seen.add(q)
                    stack.append(q)
        if len(seen) != len(cells):
            errs.append("grid not connected")
    # Bounding box must be tight (no empty border rows/cols).
    if h and (all(ch == "." for ch in g[0]) or all(ch == "." for ch in g[-1])
              or all(row[0] == "." for row in g) or all(row[-1] == "." for row in g)):
        errs.append("grid has empty border")
    return errs


def metrics(grid_rows):
    """Structure metrics from the letter grid alone."""
    runs = scan(grid_rows)
    h, w = len(grid_rows), len(grid_rows[0])
    cellwords = {}
    for i, (x, r, c, d) in enumerate(runs):
        for j in range(len(x)):
            p = (r + j, c) if d == "V" else (r, c + j)
            cellwords.setdefault(p, []).append(i)
    n = len(runs)
    L = len(cellwords)
    crossings = [p for p, v in cellwords.items() if len(v) == 2]
    C = len(crossings)
    xing = [0] * n
    tail = 0
    hang = 0
    for i, (x, r, c, d) in enumerate(runs):
        flags = []
        for j in range(len(x)):
            p = (r + j, c) if d == "V" else (r, c + j)
            flags.append(len(cellwords[p]) == 2)
        xing[i] = sum(flags)
        if xing[i] == 1 and (flags[0] or flags[-1]):
            hang += 1  # leaf hung by its end letter: the classic dangling tail
        # uncrossed letters from each end up to the first crossing
        if any(flags):
            a = flags.index(True)
            b = len(flags) - 1 - max(k for k, f in enumerate(flags) if f)
            tail += max(0, a - 2) + max(0, b - 2)
    lens = [len(x) for x, *_ in runs]
    return {
        "n": n,
        "cells": L,
        "w": w,
        "h": h,
        "C": C,
        "X": 2 * C / n,                                  # mean crossings per word
        "X2": sum(1 for k in xing if k >= 2) / n,        # share with >= 2 crossings
        "cyc": C - n + 1,                                # independent loops
        "F": L / (w * h),                                # bbox fill
        "leaves": sum(1 for k in xing if k == 1),        # words touching grid once
        "leaves4": sum(1 for k, ln in zip(xing, lens) if k == 1 and ln >= 4),
        "tail": tail,
        "hang": hang,                                    # leaves crossed at an end letter                                    # dangling letters beyond 2
        "s3": sum(1 for ln in lens if ln == 3) / n,
        "Lbar": sum(lens) / n,
    }
