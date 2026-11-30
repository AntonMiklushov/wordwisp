"""Build Russian lemmas, surface forms, and the prototype lexicon."""
from collections import Counter, defaultdict
import gzip
import hashlib
import json
from pathlib import Path
import struct
import sys
from tempfile import TemporaryDirectory
from zipfile import ZipFile

from ngrams import DATA, RUSSIAN, normalize

HERE = DATA.parent
REJECT_TAGS = set("Name Surn Patr Geox Orgn Trad Abbr Erro Dist".split())
BONUS_TAGS = set("Arch Litr Infr Slng Pltm".split())
ANSWER_TAGS = {"NOUN", "nomn", "sing"}
BANDS = (1000, 5000, 12000, 20000, 40000)
MAX_WHEEL = 8
VOWELS = "аеиоуыэюя"
INPUT_SHA = {
    "opencorpora.whl": "9a322a6ee78fd4a5dceead0545c24b9a91687ad5df95cbac1b36f6c36cbb498a",
    "dawg.whl": "4941d5df081b8d6fcb4597e073a9f60d5c1ccc9d17cd733e8744d7ecfec94ef3",
    "ldnoobw-ru": "2598adabd2b761733d72a68d8ee4fcc1d2c38f2f85b6ff489985c6ce1d93bf75",
}


def blocklist():
    policy = {normalize(w): "hidden" for w in (DATA / "ldnoobw-ru").read_text().splitlines()
              if RUSSIAN.fullmatch(w)}
    for line in (HERE / "reviewed.tsv").read_text().splitlines():
        if line and not line.startswith("#"):
            kind, form, _ = line.split("\t")
            assert kind in {"allow", "hidden", "slur"} and RUSSIAN.fullmatch(form), line
            policy[normalize(form)] = kind
    return policy


def morphology():
    """Read only dictionary analyses from the pymorphy2 compiled format 2.4."""
    sys.path.insert(0, str(DATA / "dawg.whl"))
    from dawg_python import RecordDAWG

    base = "pymorphy2_dicts_ru/data/"
    with ZipFile(DATA / "opencorpora.whl") as source, TemporaryDirectory(dir=DATA) as tmp:
        def read_json(name):
            return json.loads(source.read(base + name + ".json"))
        meta = dict(read_json("meta"))
        assert meta["format_version"] == "2.4" and meta["language_code"] == "ru"
        prefixes = meta["compile_options"]["paradigm_prefixes"]
        suffixes = read_json("suffixes")
        raw = source.read(base + "paradigms.array")
        tags = [(s.split()[0].split(",")[0], frozenset(s.replace(",", " ").split()))
                for s in read_json("gramtab-opencorpora-int")]
        paradigms = []
        offset = 2
        for _ in range(struct.unpack_from("<H", raw)[0]):
            size = struct.unpack_from("<H", raw, offset)[0]
            assert size % 3 == 0
            n = size // 3
            cells = struct.unpack_from(f"<{size}H", raw, offset + 2)
            paradigms.append([(prefixes[cells[2*n+i]], suffixes[cells[i]], *tags[cells[n+i]])
                              for i in range(n)])
            offset += 2 + 2 * size
        assert offset == len(raw)
        words = RecordDAWG(">HH").load(source.extract(base + "words.dawg", tmp))
        for word, (paradigm, index) in words.iteritems():
            forms = paradigms[paradigm]
            normal_prefix, normal_suffix, pos, normal_tags = forms[0]
            prefix, suffix, _, form_tags = forms[index]
            allowed_tags = form_tags | normal_tags
            if REJECT_TAGS & allowed_tags or not RUSSIAN.fullmatch(word):
                continue
            stem = word[len(prefix):len(word) - len(suffix)]
            lemma = normalize(normal_prefix + stem + normal_suffix)
            if RUSSIAN.fullmatch(lemma):
                word = normalize(word)
                noun = word == lemma and ANSWER_TAGS <= normal_tags and not BONUS_TAGS & allowed_tags
                yield word, (lemma, pos), noun


def lexicon():
    policy = blocklist()
    analysis, candidates, blocked = {}, set(), {}
    for word, lemma, noun in morphology():
        # A blocked spelling also covers its clean-looking homographs.
        kind = max(policy.get(word, "allow"), policy.get(lemma[0], "allow"))
        if kind in {"hidden", "slur"}:
            blocked[word] = max(kind, blocked.get(word, "allow"))
        if kind != "slur":
            # A single tuple is the usual case, with a list only for ambiguity.
            old = analysis.get(word)
            if old is None:
                analysis[word] = lemma
            elif isinstance(old, list):
                if lemma not in old:
                    old.append(lemma)
            elif old != lemma:
                analysis[word] = [old, lemma]
        if noun:
            candidates.add(word)

    for word, kind in blocked.items():
        if kind == "slur":
            analysis.pop(word, None)
    candidates.difference_update(blocked)
    return analysis, candidates, blocked


def surface_counts(paths, analysis):
    counts = Counter()
    for path in paths:
        with gzip.open(path, "rt", encoding="utf-8") as src:
            for line in src:
                word, count = line.split()
                if word in analysis:
                    counts[word] += int(count)
    return counts


def build(paths):
    for name, sha in INPUT_SHA.items():
        assert hashlib.sha256((DATA / name).read_bytes()).hexdigest() == sha, name
    analysis, candidates, blocked = lexicon()
    print(f"dictionary forms {len(analysis)}; eligible noun spellings {len(candidates)}", flush=True)
    surfaces = surface_counts(paths, analysis)
    assert len(surfaces) > 100_000, "Incomplete frequency data"
    cache = DATA / "surface-counts.tsv.gz"
    if paths != [cache]:
        with cache.open("wb") as raw:
            with gzip.GzipFile(filename="", fileobj=raw, mode="wb", mtime=0, compresslevel=4) as out:
                for word, count in sorted(surfaces.items()):
                    out.write(f"{word}\t{count}\n".encode())
    counts = Counter()
    for word, count in surfaces.items():
        lemmas = analysis[word]
        if isinstance(lemmas, list):
            for lemma in lemmas:
                counts[lemma] += count * 1_000_000 // len(lemmas)
        else:
            counts[lemmas] += count * 1_000_000
    ranked = sorted(counts, key=lambda lemma: (-counts[lemma], *lemma))
    ranks = {lemma: i for i, lemma in enumerate(ranked, 1)}
    answers = {word: ranks[(word, "NOUN")] for word in candidates if (word, "NOUN") in ranks}
    histogram = defaultdict(Counter)
    keys_by_length = defaultdict(set)
    letters = Counter()
    all_letters = Counter()
    for word, rank in sorted(answers.items()):
        histogram[len(word)][str(next((cap for cap in BANDS if rank <= cap), "later"))] += 1
        if len(word) >= 3 and wheel_ok(word):
            keys_by_length[len(word)].add("".join(sorted(word)))
        all_letters.update(word)
        if rank <= 20_000:
            letters.update(word)
    with (DATA / "answers.tsv").open("w", encoding="utf-8") as out:
        for word, rank in sorted(answers.items(), key=lambda row: row[1]):
            out.write(f"{word}\t{rank}\n")
    with ((DATA / "bonus.tsv").open("w", encoding="utf-8") as bonus,
          (DATA / "lexicon.tsv").open("w", encoding="utf-8") as proto):
        for word, lemmas in sorted(analysis.items()):
            if not isinstance(lemmas, list):
                lemmas = [lemmas]
            rank = answers.get(word) or min((ranks[x] for x in lemmas if x in ranks), default=0)
            flag = "H" if blocked.get(word) == "hidden" else "AB" if word in answers else "B"
            bonus.write(f"{word}\t{rank}\t{flag[-1]}\n")
            if 3 <= len(word) <= MAX_WHEEL:
                proto.write(f"{word}\t0\t{surfaces.get(word, 0)}\t{rank}\t{flag}\n")

    assert {"кот", "стол", "еж"} <= answers.keys()
    assert not {"коты", "ножницы", "москва", "елки", "пидор", "пизда"} & answers.keys()
    assert "ножницы" in analysis and "пидор" not in analysis and blocked["пизда"] == "hidden"
    assert "москвой" not in analysis and "столами" in analysis
    assert not any("ё" in word for word in analysis)
    stats = dict(
        answers=len(answers), eligible_unranked=len(candidates) - len(answers),
        forms=len(analysis), hidden=sum(blocked.get(w) == "hidden" for w in analysis),
        rejected_slur_forms=sum(v == "slur" for v in blocked.values()),
        matched_surfaces=len(surfaces), ranked_lemmas=len(ranks),
        answer_lengths={n: histogram[n] for n in sorted(histogram)}, bands=BANDS,
        candidate_root_keys={n: len(keys_by_length[n]) for n in sorted(keys_by_length)},
        letters_all=all_letters, letters_top20k=letters,
        vowel_share=sum(letters[v] for v in VOWELS) / letters.total(),
    )
    (HERE / "stats.json").write_text(json.dumps(stats, ensure_ascii=False, sort_keys=True, indent=2) + "\n")
    print(json.dumps({k: stats[k] for k in ("answers", "forms", "hidden", "matched_surfaces")}), flush=True)


def wheel_ok(word):
    return "ъ" not in word and all(word.count(letter) <= 1 for letter in "ьый")


if __name__ == "__main__":
    shards = [DATA / f"counts-{part}.tsv.gz" for part in range(2)]
    cache = DATA / "surface-counts.tsv.gz"
    if all(p.is_file() for p in shards):
        build(shards)
    elif cache.is_file():
        build([cache])
    else:
        sys.exit("Both unigram shard aggregates are required. Run ngrams.py for parts 0 and 1.")
