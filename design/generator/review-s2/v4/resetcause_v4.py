#!/usr/bin/env python3
"""S2 v4: cause of the long-run resets. For each (seed, reset stage): swap
degree of the wheel before the reset, candidate count after tabu, and the
reset stage recomputed from the saved previous record with `used` intact vs
emptied (is the no-repeat ban what blocks every candidate?).
usage: resetcause_v4.py [PROTO]"""
import sys, os
sys.path.insert(0, sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "final-proto"))
import gen, bloom
lex = gen.Lexicon(); G = bloom.grow_keys(lex)
for seed, stage in ((4, 268), (56, 462)):
    log = bloom.run(lex, G, seed, stage - 1)
    prev = log[-1]
    w = prev["wheel"]
    allc = bloom.next_wheels(G, w, [], "swap")
    notabu = [x for x, _ in allc if x not in prev["tabu"]]
    a = bloom.next_stage(lex, G, seed, prev)
    b = bloom.next_stage(lex, G, seed, dict(prev, used=[]))
    print(f"seed {seed} stage {stage}: wheel {w}, swap degree {len(allc)}, after tabu {len(notabu)}, used {len(prev['used'])}; "
          f"with used -> {a['kind']}; used emptied -> {b['kind']} (tried {b['tried']})")
