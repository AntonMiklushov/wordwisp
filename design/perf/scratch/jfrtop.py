import json, sys, collections
data = json.load(sys.stdin)
self_c = collections.Counter(); incl = collections.Counter(); n = 0
for ev in data["recording"]["events"]:
    fr = ev["values"]["stackTrace"]["frames"] if ev["values"].get("stackTrace") else []
    names = [f["method"]["type"]["name"].split(".")[-1] + "." + f["method"]["name"] for f in fr]
    if not any("wordwisp" in f["method"]["type"]["name"] for f in fr): continue
    n += 1
    if names: self_c[names[0]] += 1
    for x in set(names):
        if "S5Bench" in x or "junit" in x.lower() or "reflect" in x.lower(): continue
        incl[x] += 1
print("samples", n)
print("SELF"); [print(f"{c*100/n:5.1f}% {k}") for k, c in self_c.most_common(22)]
print("INCL"); [print(f"{c*100/n:5.1f}% {k}") for k, c in incl.most_common(28)]
