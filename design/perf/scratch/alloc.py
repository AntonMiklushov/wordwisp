import json, sys, collections
data = json.load(sys.stdin)
by_app = collections.Counter(); by_top = collections.Counter(); total = 0; tot_all = 0
for ev in data["recording"]["events"]:
    v = ev["values"]; w = v.get("weight", 0); tot_all += w
    st = v.get("stackTrace")
    if not st: continue
    fr = st["frames"]
    names = [f["method"]["type"]["name"].replace("/", ".") + "." + f["method"]["name"] for f in fr]
    if not any("Wheel" in n or "S5FramesTest.drag" in n for n in names): continue
    total += w
    app = next((n for n in names if "wordwisp" in n), "?")
    by_app[app] += w
    by_top[(v["objectClass"]["name"], names[0])] += w
print("total sampled weight MB (all)", tot_all/1e6, "within Wheel/drag stacks MB", total/1e6)
for k, c in by_app.most_common(15): print(f"{c*100/total:5.1f}% {k}")
print("--- top alloc sites")
for k, c in by_top.most_common(12): print(f"{c*100/total:5.1f}% {k}")
