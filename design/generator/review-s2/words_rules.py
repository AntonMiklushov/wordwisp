#!/usr/bin/env python3
"""M2: rerun S1's build.py into review-s2/out/build_{s1,narrow}/ (S1's data
dir untouched) with S1's forms() and with narrowed inflection rules, then
diff the blocked sets and the answer sets."""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import patched
HERE = os.path.dirname(os.path.abspath(__file__))
OLD_FORMS = '''    out = {b, b + "s", b + "es", b + "ed", b + "ing", b + "er", b + "ers", b + "y"}
    if b.endswith("e"):
        out |= {b + "d", b + "r", b + "rs", b[:-1] + "ing", b[:-1] + "y"}
    if b.endswith("y"):
        out |= {b[:-1] + "ies", b[:-1] + "ied"}
    if len(b) >= 3 and b[-1] not in "aeiouwxy" and b[-2] in "aeiou" and b[-3] not in "aeiou":
        out |= {b + b[-1] + "ed", b + b[-1] + "ing", b + b[-1] + "er", b + b[-1] + "y"}'''
NEW_FORMS = '''    # narrowed (S2 review M2): +es only after s x z ch sh o; one-syllable
    # CVC bases take only doubled forms
    sib = b.endswith(("s", "x", "z", "ch", "sh", "o"))
    vgroups = len(re.findall(r"[aeiouy]+", b[:-1])) + (b[-1] in "aeiou")
    cvc1 = (len(b) >= 3 and b[-1] not in "aeiouwxy" and b[-2] in "aeiou" and b[-3] not in "aeiou"
            and vgroups == 1)
    out = {b, b + "s"} | ({b + "es"} if sib else set())
    out |= {b + b[-1] + x for x in ("ed", "ing", "er", "ers", "y")} if cvc1 else {b + x for x in ("ed", "ing", "er", "ers", "y")}
    if b.endswith("e"):
        out |= {b + "d", b + "r", b + "rs", b[:-1] + "ing", b[:-1] + "y"}
    if b.endswith("y"):
        out |= {b[:-1] + "ies", b[:-1] + "ied"}'''

def run(tag, patches):
    out = os.path.join(HERE, "out", "build_" + tag)
    os.makedirs(out, exist_ok=True)
    b = patched.load([('OUT = os.path.join(D, "built")', f'OUT = {out!r}')] + patches, name="build")
    import contextlib, io
    with contextlib.redirect_stdout(io.StringIO()):
        b.main()
    bl = {l.split("\t")[0]: l.split("\t")[1] for l in open(os.path.join(out, "blocked.tsv"))}
    ans = {l.split("\t")[0] for l in open(os.path.join(out, "lexicon.tsv")) if "A" in l.split("\t")[4]}
    bon = {l.split("\t")[0] for l in open(os.path.join(out, "lexicon.tsv")) if "B" in l.split("\t")[4]}
    return bl, ans, bon, out

s1, a1, b1, o1 = run("s1", [])
same = open(os.path.join(o1, "lexicon.tsv")).read() == open(os.path.join(patched.FP, "data", "built", "lexicon.tsv")).read()
print("S1 build rerun reproduces S1's lexicon.tsv:", same)
nw, a2, b2, _ = run("narrow", [(OLD_FORMS, NEW_FORMS)])
print(f"blocked: S1 {len(s1)}, narrowed {len(nw)}")
print("unblocked by narrowed rules:", " ".join(sorted(set(s1) - set(nw))))
print("newly blocked:", " ".join(sorted(set(nw) - set(s1))))
print("answers regained:", " ".join(sorted(a2 - a1)))
print("bonus-valid regained (were slur):", " ".join(sorted(b2 - b1)))
