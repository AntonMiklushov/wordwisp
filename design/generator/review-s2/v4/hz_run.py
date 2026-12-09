#!/usr/bin/env python3
"""S2 v4: serial driver for the hazard probe. usage: hz_run.py PROTO_DIR PART
PART: endless (4 tiers x 60 indices, incl. 3 past the Easy list end) | bloom
(40 runs x 20 + 4 x 120) | custom (golden shapes). Prints a digest of all
outputs and, if hz is active, the per-site hazard counters."""
import hashlib, json, os, sys
sys.path.insert(0, sys.argv[1])
import gen, bloom, custom
part = sys.argv[2]
lex = gen.Lexicon()
out = []
if part == "endless":
    for t in gen.TIERS:
        rl = gen.viable(t)
        for i in list(range(57)) + [len(rl), len(rl) + 1, 2 * len(rl) + 5]:
            out.append(gen.endless(lex, t, i, rl))
elif part == "bloom":
    G = bloom.grow_keys(lex)
    out = [bloom.run(lex, G, s, 20) for s in range(40)] + [bloom.run(lex, G, s, 120) for s in (1000, 1001, 1002, 1003)]
else:
    for name in custom.SHAPES:
        for s in (1, 2):
            r = custom.fill(lex, custom.parse(custom.SHAPES[name]), s)
            r.pop("ms", None)
            out.append(r)
print("digest", part, hashlib.sha256(json.dumps(out, sort_keys=True, default=sorted).encode()).hexdigest()[:16])
hz = sys.modules.get("hz")
if hz:
    for site, c in sorted(hz.ST.items()):
        flag = {k: v for k, v in c.items() if k != "calls"}
        if flag:
            print(site, dict(c))
