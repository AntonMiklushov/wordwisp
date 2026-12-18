"""Derive the ё spelling of every row of lexicon-hybrid.tsv from OpenCorpora.

Run: python3 -I design/russian/yo.py (after fetch.py). Reads data/ and yo-homographs.tsv; writes
data/yo-spellings.tsv, one line per folded word whose spelling changes: folded, grid spelling, other spellings.
The reading filters are those of build.morphology(), minus the fold.
"""
import collections
import hashlib
import json
import re
import struct
import sys
from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
DATA = HERE / "data"
RUSSIAN = re.compile(r"[а-яё]+", re.IGNORECASE)
NONCOMMON_TAGS = set("Name Surn Patr Geox Orgn Trad Abbr".split())
REJECT_TAGS = {"Erro", "Dist"}
BONUS_TAGS = set("Arch Litr Infr Slng Pltm".split())
ANSWER_TAGS = {"NOUN", "nomn", "sing"}


def fold(w):
    return w.lower().replace("ё", "е")


# Pinned inputs (opencorpora.whl and dawg.whl as design/russian/build.py INPUT_SHA; the TSV as the local build output).
INPUT_SHA = {
    "opencorpora.whl": "9a322a6ee78fd4a5dceead0545c24b9a91687ad5df95cbac1b36f6c36cbb498a",
    "dawg.whl": "4941d5df081b8d6fcb4597e073a9f60d5c1ccc9d17cd733e8744d7ecfec94ef3",
    "lexicon-hybrid.tsv": "dd12ed8f9e709b1b62ffbae51c0426cfbc88a9cf64d0cde26a3227bec10280c2",
    "yo-homographs.tsv": "2af5125b2a31bbd95f954ca8cc1fb12e111d0497d3679867d94cc8035a7104b1",
}


def readings():
    """(word, lemma, noun, noncommon, form tags) of every kept OpenCorpora reading, ё unfolded."""
    sys.path.insert(0, str(DATA / "dawg.whl"))
    from dawg_python import RecordDAWG
    base = "pymorphy2_dicts_ru/data/"
    with ZipFile(DATA / "opencorpora.whl") as source, TemporaryDirectory(dir=DATA) as tmp:
        rj = lambda n: json.loads(source.read(base + n + ".json"))
        meta = dict(rj("meta"))
        prefixes = meta["compile_options"]["paradigm_prefixes"]
        suffixes = rj("suffixes")
        raw = source.read(base + "paradigms.array")
        tags = [(s.split()[0].split(",")[0], frozenset(s.replace(",", " ").split())) for s in rj("gramtab-opencorpora-int")]
        paradigms, offset = [], 2
        for _ in range(struct.unpack_from("<H", raw)[0]):
            size = struct.unpack_from("<H", raw, offset)[0]
            n = size // 3
            cells = struct.unpack_from(f"<{size}H", raw, offset + 2)
            paradigms.append([(prefixes[cells[2*n+i]], suffixes[cells[i]], *tags[cells[n+i]]) for i in range(n)])
            offset += 2 + 2 * size
        words = RecordDAWG(">HH").load(source.extract(base + "words.dawg", tmp))
        for word, (paradigm, index) in words.iteritems():
            forms = paradigms[paradigm]
            np_, ns, pos, ntags = forms[0]
            p, s, _, ftags = forms[index]
            allowed = ftags | ntags
            if REJECT_TAGS & allowed or not RUSSIAN.fullmatch(word):
                continue
            stem = word[len(p):len(word) - len(s)]
            lemma = np_ + stem + ns
            if RUSSIAN.fullmatch(fold(lemma)):
                word = word.lower()
                noncommon = bool(NONCOMMON_TAGS & allowed)
                noun = word == lemma and ANSWER_TAGS <= ntags and ANSWER_TAGS <= ftags and not BONUS_TAGS & allowed
                yield word, lemma, noun, noncommon, frozenset(ftags)


def main():
    for name, sha in INPUT_SHA.items():
        path = HERE / name if name == "yo-homographs.tsv" else DATA / name
        assert hashlib.sha256(path.read_bytes()).hexdigest() == sha, name
    spell = collections.defaultdict(set)   # folded -> true spellings with a common reading
    nouns = collections.defaultdict(set)   # folded -> true spellings that are a nominative singular noun lemma
    forms = collections.defaultdict(set)   # spelling -> its (lemma, form tags) readings
    for word, lemma, noun, noncommon, ftags in readings():
        f = fold(word)
        if not 3 <= len(f) <= 8:
            continue
        if noncommon:
            continue
        spell[f].add(word)
        forms[word].add((lemma, ftags))
        if noun:
            nouns[f].add(word)

    # The reviewed table names the grid spelling of every fold with two noun lemmas; it is required.
    PICK = {}
    for line in (HERE / "yo-homographs.tsv").read_text(encoding="utf-8").splitlines():
        if line and not line.startswith("#"):
            folded, grid = line.split("\t")
            assert fold(grid) == folded and folded not in PICK, line
            PICK[folded] = grid

    # An е spelling whose every reading is also a reading of a ё spelling is OpenCorpora's ё-less variant:
    # no word with ё on («елка» does not count for «ёлка»).
    for f, sp in spell.items():
        yo = [s for s in sp if "ё" in s]
        if not yo:
            continue
        yo_forms = set().union(*(forms[s] for s in yo))
        for s in [s for s in sp if "ё" not in s and forms[s] <= yo_forms]:
            sp.discard(s)

    def grid_spelling(w, true):
        """One spelling per fold: a reviewed pick, else the noun lemma, else the е spelling, else the first."""
        lemma = sorted(nouns.get(w, set()) & set(true))
        if len(lemma) > 1:
            assert w in PICK and PICK[w] in lemma, ("unreviewed noun homograph", w, lemma)
            return PICK[w]
        assert w not in PICK or PICK[w] in true, ("stale homograph pick", w)
        return PICK.get(w) or (lemma[0] if lemma else w if w in true else true[0])

    spellings, flags, ranks, used = {}, {}, {}, set()
    for line in (DATA / "lexicon-hybrid.tsv").read_text(encoding="utf-8").splitlines():
        w, _, _, rank, flag = line.split("\t")
        true = sorted(spell.get(w, ())) or [w]  # no common reading (reviewed extra bonus forms): kept as is
        grid = grid_spelling(w, true)
        if w in PICK:
            used.add(w)
        spellings[w] = [grid] + [t for t in true if t != grid]
        # The grid spelling keeps the row's flag; the other spellings are bonus words.
        for t in spellings[w]:
            flags[t] = flag if t == grid or flag != "AB" else "B"
            ranks[t] = rank
    assert used == PICK.keys(), PICK.keys() - used
    # Oracles of the spelling policy.
    assert flags["все"] == flags["всё"] == "B" and ranks["все"] == ranks["всё"] == "23"
    assert "елка" not in flags and flags["ёлка"] == "AB"
    assert flags["лён"] == "AB" and flags["лен"] == "B" and flags["небо"] == "AB" and flags["нёбо"] == "B"
    assert "орет" not in flags and spellings["черт"][0] == "чёрт" and "черт" in flags
    assert all(flags.get(w) == "AB" for w in ("мёд", "лёд", "счёт", "ребёнок", "самолёт", "приём"))
    assert not {"мед", "лед", "счет", "ребенок", "самолет", "прием"} & flags.keys()
    text = "".join("\t".join([w, *s]) + "\n" for w, s in sorted(spellings.items()) if s != [w])
    (DATA / "yo-spellings.tsv").write_bytes(text.encode())
    print(f"yo-spellings.tsv: {text.count(chr(10))} lines, SHA-256 {hashlib.sha256(text.encode()).hexdigest()}")


if __name__ == "__main__":
    main()
