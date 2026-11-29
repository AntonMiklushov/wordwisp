#!/usr/bin/env python3
"""usage: python3 -B -s timing.py s1|s2 N > out/timing_<x>.txt
Single-process, sequential, same machine: S2 `generate` vs S1 `generate_with_fallback`
(the device entry points), seeds 1..N per tier. Dictionary load excluded."""
import os, sys, time, importlib.util
HERE = os.path.dirname(os.path.abspath(__file__))
which, N = sys.argv[1], int(sys.argv[2])


def load(path, name):
    sys.path.insert(0, os.path.dirname(path))
    spec = importlib.util.spec_from_file_location(name, path)
    m = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(m)
    return m


def q(xs, p):
    return sorted(xs)[min(len(xs) - 1, int(p * len(xs)))]


if which == "s2":
    g = load(os.path.join(HERE, "..", "..", "S2", "proto", "gen.py"), "s2gen")
    lex = g.Lexicon()
    run = lambda t, s: g.generate(lex, t, s)
else:
    g = load(os.path.join(HERE, "..", "proto", "gen.py"), "s1gen")
    lex, roots = g.load(os.path.join(HERE, "..", "data", "built"))
    run = lambda t, s: g.generate_with_fallback(lex, roots, t, s)
print(f"{which}: single process, seeds 1..{N}")
for t in ("easy", "medium", "hard", "expert"):
    ms, ch = [], []
    for s in range(1, N + 1):
        t0 = time.perf_counter()
        lv = run(t, s)
        ms.append((time.perf_counter() - t0) * 1000)
        ch.append(lv["checks"])
    print(f"  {t:7s} ms p50 {q(ms, .5):6.0f} p95 {q(ms, .95):6.0f} max {max(ms):6.0f} | checks p50 {q(ch, .5)} "
          f"p95 {q(ch, .95)} max {max(ch)} | us/check {1000 * sum(ms) / sum(ch):.2f}")
