#!/usr/bin/env python3
"""S2 v4: Bloom state-space numbers for SWAP_MIN 1, 2, 3: keys per length,
grow edges, 8-key swap graph (degree, connected components), 8-keys
reachable from the start keys by grow steps. usage: graph_v4.py PROTO"""
import collections, sys
sys.path.insert(0, sys.argv[1])
import gen, bloom
lex = gen.Lexicon()
abc = "abcdefghijklmnopqrstuvwxyz"
for sw in (1, 2, 3):
    G = bloom.growable(lex, sw)
    g8 = G[8]
    nb = {k: {gen.key(k[:i] + k[i + 1:] + ch) for i in range(8) for ch in abc} & g8.keys() - {k} for k in g8}
    deg = sorted(len(v) for v in nb.values())
    par = {k: k for k in g8}
    def find(x):
        while par[x] != x:
            par[x] = par[par[x]]; x = par[x]
        return x
    for k, v in nb.items():
        for x in v:
            par[find(k)] = find(x)
    comp = collections.Counter(find(k) for k in g8)
    sizes = sorted(comp.values(), reverse=True)
    grow_e = sum(len({gen.key(k + ch) for ch in abc} & G[n + 1].keys()) for n in range(4, 8) for k in G[n])
    starts = [k for k in G[4] if any(lex.rank[w] <= 2000 for w in lex.by_key[k])]
    reach = set(starts)
    frontier = set(starts)
    for n in range(4, 8):
        frontier = {gen.key(k + ch) for k in frontier for ch in abc} & G[n + 1].keys()
        reach |= frontier
    r8 = sum(1 for k in reach if len(k) == 8)
    print(f"SWAP_MIN {sw}: keys {[len(G[n]) for n in range(4, 9)]}; grow edges {grow_e}; start keys {len(starts)}; "
          f"8-keys reachable by grow {r8}/{len(g8)}; swap degree p10/p50/p90 {deg[len(deg)//10]}/{deg[len(deg)//2]}/{deg[9*len(deg)//10]}, "
          f"min {deg[0]}; components {len(sizes)}, largest {sizes[0]}, sizes<10: {sum(1 for s in sizes if s < 10)} ({sum(s for s in sizes if s < 10)} keys)")
