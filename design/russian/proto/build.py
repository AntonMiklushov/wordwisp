#!/usr/bin/env python3
"""Build-time pipeline (stand-in for the Kotlin `:tools` CLI). Stdlib only.

usage: python3 -I build.py [OUTDIR]   (default data/built; paths are relative to this file)

Inputs (data/ and ../S1/data/, each source with its licence text):
  SCOWL 2020.12.07 final/{english,american}-words.{10..70}   validity/commonness gate
  ENABLE enable1.txt                                          bonus validity
  LDNOOBW en, dsojevic/profanity-list en.json, data/reviewed.tsv   filter
  data/dl_gbooks/gb_counts_vocab.tsv (Google Books V3 20200217 unigram
  counts via hackerb9/gwordlist, CC BY 3.0; see its README)    frequency rank
Outputs (data/built/):
  lexicon.tsv    word, scowl size (99 = not in SCOWL<=70), Google Books count,
                 frequency rank (1-based over the vocabulary by count; 0 = no count),
                 flags: A answer; B bonus, listed; H hidden (accepted and scored
                 as a bonus word, never listed); G growable key (Bloom).
                 Slurs and reviewed clippings are omitted: a word that is not in the file is rejected.
  blocked.tsv    every filtered word with class and origin (audit trail)
  build_report.txt  counts, reviewed expansion-only hits, sizes
The build FAILS when an expansion-only hit in ENABLE has no data/reviewed.tsv
entry and either lies inside the answer caps (SCOWL <= 50, rank <= 40k) or is
slur class (a slur is removed from the asset, so rank does not matter).
Certified roots: certify.py; growable keys: bloom.growable().
"""
import json, os, re, sys
from collections import Counter

HERE = os.path.dirname(os.path.abspath(__file__))
S1D = os.path.join(HERE, "..", "S1", "data")
D = os.path.join(HERE, "data")
OUT = sys.argv[1] if len(sys.argv) > 1 else os.path.join(D, "built")
ANSWER_RANK_MAX = 40000
WORD = re.compile(r"^[a-z]{3,8}$")
ANSWER_SCOWL_MAX = 50


def forms(b, voc):
    """Inflection expansion of a blocked base (only forms that are real words).
    +es only after s x z ch sh o; a one-syllable CVC base takes only the
    doubled forms (jap -> japped, not japed)."""
    sib = b.endswith(("s", "x", "z", "ch", "sh", "o"))
    cvc1 = (len(b) >= 3 and b[-1] not in "aeiouwxy" and b[-2] in "aeiou" and b[-3] not in "aeiou"
            and len(re.findall(r"[aeiouy]+", b[:-1])) + (b[-1] in "aeiou") == 1)
    out = {b, b + "s"} | ({b + "es"} if sib else set())
    out |= {(b + b[-1] if cvc1 else b) + x for x in ("ed", "ing", "er", "ers", "y")}
    if b.endswith("e"):
        out |= {b + "d", b + "r", b + "rs", b[:-1] + "ing", b[:-1] + "y"}
    if b.endswith("y"):
        out |= {b[:-1] + "ies", b[:-1] + "ied"}
    return {f for f in out if f in voc}


def main():
    os.makedirs(OUT, exist_ok=True)
    enable = {w for w in open(os.path.join(S1D, "dl_enable", "enable1.txt")).read().split() if WORD.match(w)}
    scowl = {}
    for lv in (10, 20, 35, 40, 50, 55, 60, 70):
        for cat in ("english", "american"):
            p = os.path.join(S1D, "dl_scowl", "scowl-2020.12.07", "final", f"{cat}-words.{lv}")
            for w in open(p, encoding="latin-1").read().split():
                if WORD.match(w) and w not in scowl:
                    scowl[w] = lv
    voc = enable | set(scowl)
    # frequency counts (case-insensitive list; keep lowercase a-z words)
    count = {}
    for ln in open(os.path.join(D, "dl_gbooks", "gb_counts_vocab.tsv")):
        w, c = ln.split()
        count.setdefault(w, int(c))
    ranked = sorted((w for w in voc if w in count), key=lambda w: (-count[w], w))
    frank = {w: i + 1 for i, w in enumerate(ranked)}
    # --- filter
    auto = {}   # word -> (class, origin)
    for w in open(os.path.join(S1D, "dl_ldnoobw", "en")):
        w = w.strip().lower()
        if re.match(r"^[a-z]+$", w):
            auto.setdefault(w, ("block", "ldnoobw"))
    for e in json.load(open(os.path.join(D, "dl_dsojevic", "en.json"))):
        cls = "slur" if set(e.get("tags", [])) & {"racial", "lgbtq"} else "block"
        for alt in e["match"].split("|"):
            if " " in alt or not re.match(r"^[a-z*]+$", alt):
                continue
            rx = re.compile("^" + re.sub(r"(.)\*", r"\1+", alt) + "$")
            for w in voc:
                if rx.match(w):
                    if w not in auto or cls == "slur":
                        auto[w] = (cls, "dsojevic:" + e["id"])
    reviewed = {}
    for ln in open(os.path.join(D, "reviewed.tsv")):
        if ln.strip() and not ln.startswith("#"):
            w, c = ln.split()
            reviewed[w] = c
    archaic = {w for w, c in reviewed.items() if c == "archaic"}   # listed bonus, never an answer
    bases = dict(auto)
    for w, c in reviewed.items():
        if c in ("slur", "block"):
            bases[w] = (c, "reviewed")
    blocked = {}
    expansion_only = []
    for b, (cls, origin) in sorted(bases.items()):
        for f in sorted(forms(b, voc)):
            if f in reviewed:
                continue   # exact reviewed entries are applied below
            if f not in blocked or (cls == "slur" and blocked[f][0] != "slur"):
                blocked[f] = (cls, origin if f == b else origin + "+infl")
                if f != b and f not in bases:
                    expansion_only.append((f, b))
    for w, c in reviewed.items():
        if c == "allow":
            blocked.pop(w, None)
        elif c != "archaic" and w in voc:
            blocked[w] = (c, "reviewed")
    # --- lexicon
    answers = sorted((w for w in voc if w in enable and scowl.get(w, 99) <= ANSWER_SCOWL_MAX
                      and w not in blocked and w not in archaic and w in frank), key=lambda w: frank[w])
    arank = set(answers)
    # an expansion-only hit needs review when it would cost an answer (inside the
    # answer caps) or remove a word from the asset entirely (slur class, any rank)
    unreviewed = sorted(f"{f}<{b}" for f, b in expansion_only if f in enable and (
        blocked[f][0] == "slur" or scowl.get(f, 99) <= ANSWER_SCOWL_MAX and frank.get(f, 0) and frank[f] <= ANSWER_RANK_MAX))
    if unreviewed:
        sys.exit("build failed: expansion-only hits need a reviewed.tsv line: " + " ".join(unreviewed))
    rows = {}
    for w in sorted(voc):
        cls = blocked.get(w, ("", ""))[0]
        if cls in ("slur", "reject") or w not in arank and w not in enable:
            continue
        flags = ("A" if w in arank else "") + ("" if w not in enable else "H" if cls else "B")
        rows[w] = [w, str(scowl.get(w, 99)), str(count.get(w, 0)), str(frank.get(w, 0)), flags]
    write = lambda: open(os.path.join(OUT, "lexicon.tsv"), "w").writelines("\t".join(r) + "\n" for r in rows.values())
    write()
    # growable keys (Bloom) need the answer set, so they are a second pass over the written file
    sys.path.insert(0, HERE)
    import gen, bloom
    lex = gen.Lexicon(os.path.join(OUT, "lexicon.tsv"))
    G = bloom.growable(lex)
    for k, ws in lex.by_key.items():
        if k in G.get(len(k), {}):
            for w in ws:
                rows[w][4] += "G"
    write()
    with open(os.path.join(OUT, "blocked.tsv"), "w") as f:
        for w in sorted(blocked):
            f.write(f"{w}\t{blocked[w][0]}\t{blocked[w][1]}\n")
    nb = sum(1 for r in rows.values() if "B" in r[4])
    nh = sum(1 for r in rows.values() if "H" in r[4])
    rep = []
    rep.append(f"vocabulary (ENABLE | SCOWL<=70, 3-8 letters): {len(voc)}")
    rep.append(f"words with a Google Books count: {sum(1 for w in voc if w in count)}")
    rep.append(f"answers (in ENABLE, SCOWL<={ANSWER_SCOWL_MAX}, not blocked, with a count): {len(answers)}; "
               f"dropped for no count: {sum(1 for w in voc if w in enable and scowl.get(w, 99) <= ANSWER_SCOWL_MAX and w not in blocked and w not in count)}")
    rep.append(f"accepted bonus words (ENABLE minus slurs): {nb + nh}; listed (B) {nb}, hidden (H) {nh}; "
               f"growable keys by length 4..8: {[len(G[k]) for k in range(4, 9)]}")
    c = Counter(v[0] for v in blocked.values())
    rep.append(f"filtered words: {len(blocked)} ({dict(c)}); in SCOWL<=50 and ENABLE (lost answers): "
               f"{sum(1 for w in blocked if w in enable and scowl.get(w, 99) <= 50)}")
    for k in (1000, 3000, 5000, 8000, 12000, 20000, 30000, 40000):
        rep.append(f"answers with frequency rank <= {k}: {sum(1 for w in answers if frank[w] <= k)}; "
                   f"word at rank {k}: {ranked[k - 1]}")
    rep.append("expansion-only hits outside the answer caps (no review needed): "
               + " ".join(f"{f}<{b}" for f, b in sorted(expansion_only)))
    for fn in ("lexicon.tsv", "blocked.tsv"):
        rep.append(f"size {fn}: {os.path.getsize(os.path.join(OUT, fn))} bytes")
    open(os.path.join(OUT, "build_report.txt"), "w").write("\n".join(rep) + "\n")
    print("\n".join(rep))


if __name__ == "__main__":
    main()
