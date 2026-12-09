#!/usr/bin/env python3
"""S2 v4: which lines of gen.py, bloom.py, custom.py do the golden cases
execute? Runs golden.py's own case functions serially (nothing written) under
sys.monitoring and lists executable lines never hit, outside __main__ blocks
and report-only functions. usage: python3 -I -B cov_v4.py PROTO_DIR"""
import ast, os, sys
P = sys.argv[1]
sys.path.insert(0, P)
mon = sys.monitoring
TOOL = 3
mon.use_tool_id(TOOL, "s2cov")
HIT = set()
FILES = {os.path.join(P, f) for f in ("gen.py", "bloom.py", "custom.py")}


def on_line(code, line):
    if code.co_filename in FILES:
        HIT.add((code.co_filename, line))
    return mon.DISABLE


mon.register_callback(TOOL, mon.events.LINE, on_line)
mon.set_events(TOOL, mon.events.LINE)
import gen, custom, bloom, golden
golden.LEX = gen.Lexicon()
golden.vectors()
golden.lexicon(golden.LEX)
cf = []
for t in gen.TIERS:
    for i in range(50):
        golden.level((t, i))
for a in golden.CUSTOM:
    cf.append(golden.fill(a))
for s in golden.BLOOM_SEEDS:
    golden.bloom_run(s)
for c in cf:                      # sharecode part of golden.py main
    cells = {tuple(x) for x in c["cells"]}
    custom.decode(custom.encode(cells, c["seed"]))
code = custom.encode({tuple(x) for x in cf[0]["cells"]}, cf[0]["seed"])
for bad in (code[:-1], code + "0", code[:3] + ("1" if code[3] != "1" else "2") + code[4:]):
    try:
        custom.decode(bad)
    except ValueError:
        pass
mon.set_events(TOOL, 0)
SKIP_FUNCS = {"main", "check_stage"}       # report/oracle helpers
for f in sorted(FILES):
    src = open(f).read()
    tree = ast.parse(src)
    skip = set()
    for node in ast.walk(tree):
        if isinstance(node, ast.If) and "__main__" in ast.unparse(node.test):
            skip |= set(range(node.lineno, node.end_lineno + 1))
        if isinstance(node, ast.FunctionDef) and node.name in SKIP_FUNCS:
            skip |= set(range(node.lineno, node.end_lineno + 1))
    lines = set()
    stack = [compile(src, f, "exec")]
    while stack:
        co = stack.pop()
        for _, _, ln in co.co_lines():
            if ln:
                lines.add(ln)
        stack += [c for c in co.co_consts if hasattr(c, "co_lines")]
    src_lines = src.split("\n")
    miss = sorted(l for l in lines - skip if (f, l) not in HIT and not src_lines[l - 1].strip().startswith(("def ", "class ", '"""', "@")))
    print(f"== {os.path.basename(f)}: {len(miss)} of {len(lines - skip)} executable lines never run by the golden cases")
    for l in miss:
        print(f"  {l}: {src_lines[l - 1].strip()[:110]}")
