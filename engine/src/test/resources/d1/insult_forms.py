#!/usr/bin/env python3
"""Writes insult-forms-{en,ru}.txt (form<TAB>lemma): every 3-8 letter form of every listed insult.

From the repository root: python3 -B engine/src/test/resources/d1/insult_forms.py <design/russian of a
checkout whose data/ was filled by fetch.py>. Russian paradigms are pymorphy2's. English has no full
paradigm source: inflections.tsv, plus regular endings kept only where 0.6.5 knew the word.
"""
import gzip
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
GRID = Path("tools/data/grid")
# Spelling variants named by engine-spec D1.10. English ones are exact words: "spik" + endings is "spike".
VARIANTS = {"ru": {"русопет"}, "en": {"sheeney", "sheeneys", "spik", "spiks", "gypster", "gypsters"}}


def entries(language):
    return set((GRID / f"insult-{language}.txt").read_text().split()) | VARIANTS[language]


def russian(source):
    sys.path.insert(0, str(source))
    import build
    data = source / "data"
    for name in ("opencorpora.whl", "dawg.whl"):
        assert build.file_sha(data / name) == build.INPUT_SHA[name], name
    lemmas, forms = {}, {}
    for word, lemma, *_ in build.morphology(data):
        lemmas.setdefault(word, set()).add(lemma)
        forms.setdefault(lemma, set()).add(word)
    listed = entries("ru")
    assert not listed - lemmas.keys(), listed - lemmas.keys()
    # An entry that is a form of another listed lemma (хохлят, a noun) brings no homograph paradigm of
    # another part of speech (the verb хохлить). Same part of speech stays: жидов is also a surname.
    out = set()
    for e in listed:
        pos = {p for base, p in lemmas[e] if base in listed - {e}}
        out |= {(w, l[0]) for l in lemmas[e] if not pos or l[1] in pos for w in forms[l]}
    return out

def regular(base):
    out = {base + s for s in ("s", "es", "ed", "ing", "er", "ers", "est", "y", "ier", "iest")}
    if base[-1] not in "aeiouwxy":
        out |= {base + base[-1] + s for s in ("ed", "ing", "er", "ers", "es", "y", "ier", "iest")}
    if base.endswith("e"):
        out |= {base + s for s in ("d", "r", "rs", "st")} | {base[:-1] + s for s in ("ing", "y", "ier", "iest")}
    if base.endswith("y"):
        out |= {base[:-1] + s for s in ("ies", "ied", "ier", "iest")}
    return out


def english():
    with gzip.open(HERE / "0.6.5-en-traces.tsv.gz", "rt") as source:
        known = {line.split("\t")[0].strip().lstrip("+-") for line in source}
    pairs = [line.split("\t") for line in Path("tools/data/inflections.tsv").read_text().split("\n") if line]
    listed = entries("en")
    # An entry that is itself a form (niggers) does not become a lemma of its own.
    derived = {form for form, base in pairs if base in listed}
    out = {(e, e) for e in listed}
    out |= {(form, base) for form, base in pairs if base in listed}
    for base in listed - derived - VARIANTS["en"]:
        out |= {(w, base) for w in regular(base) if w in known}
    return out


for language, pairs in (("ru", russian(Path(sys.argv[1]).resolve())), ("en", english())):
    lines = sorted({w: l for w, l in sorted(pairs, reverse=True) if 3 <= len(w) <= 8}.items())
    (HERE / f"insult-forms-{language}.txt").write_text("".join(f"{w}\t{l}\n" for w, l in lines))
    print(language, len(lines))
