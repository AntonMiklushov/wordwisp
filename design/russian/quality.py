"""Project Russian Wiktionary usage labels to answer-quality evidence."""
from collections import Counter
import csv
import gzip
import hashlib
import json
import re

from ngrams import RUSSIAN, normalize

WIKI_URL = "https://kaikki.org/ruwiktionary/raw-wiktextract-data.jsonl.gz"
WIKI_SHA = "98bebfb8013064d23bc6f0981b64cd097f64e098c9e434ebb97684c9606cc2da"
WIKI_PROJECTION_SHA = "27dddf3c07d8dd4100774b59142957540c54976a09978ad38d6ebde47d6c09ac"
SUBTITLES_URL = ("https://raw.githubusercontent.com/hermitdave/FrequencyWords/"
                 "525f9b560de45753a5ea01069454e72e9aa541c6/content/2018/ru/ru_full.txt")
SUBTITLES_SHA = "32dfd94138aea2667ec455dcc8512029e39bd4b8ea70b09410d569b69d511a30"
NOUNS_URL = ("https://raw.githubusercontent.com/Badestrand/russian-dictionary/"
             "50e210c4803237779cb562bc1abcea529066031c/nouns.csv")
NOUNS_SHA = "c388f9e6dde51932832be8d7e9afdbe9f0acee72fcf70677f0fe25ea61293c84"

BAD_TAGS = set("archaic obsolete dated dialectal slang jargon rare vulgar offensive historical "
               "poetic abbreviation form-of alt-of no-gloss plural-only".split())
BAD_LABEL = re.compile(
    r"устар|старин|архаи|диалект|регионал|жаргон|простореч|вульгар|бранн|"
    r"поэтич|возвышенн|исторические термины|редкие выражения|неологизмы|детские выражения|"
    r"\b(?:устар|диал|рег|жарг|прост|вульг|бран|поэт|высок|старин|истор|редк|эвф|сниж|сокр|детск)\."
)
DOMAIN = re.compile(r"термин[ыо]|^\s*(?:анат|биол|ботан|зоол|геол|лингв|мед|техн|физ|хим)\.")
PROPER_REFERENCE = re.compile(r"^(?:то же, что|см\.)\s+[А-ЯЁ][а-яё]+[.!]?$")
MARKED_DEFINITION = re.compile(
    r"^(?:устаревш|старинн|(?:древняя|старая) .{0,45}(?:мера|единица)|автомобиль .{0,40}\bмарки\b)"
)
SPECIAL_DEFINITION = re.compile(
    r"^(?:денежная единица|название буквы|(?:.{0,55} — )?вежливое обращение|"
    r".{0,40}\bмера площади|вес .{0,80} в монете)"
)


def lead_sense(entry):
    senses = entry.get("senses", ())
    return next((s for s in senses if s.get("glosses")), {})


def citation(entry, sense):
    tags = set(entry.get("tags", ())) | set(sense.get("tags", ()))
    return (sense and not tags & {"abbreviation", "form-of", "alt-of", "plural-only"}
            and not sense.get("form_of") and not sense.get("alt_of"))


def quality(entry, sense):
    if not citation(entry, sense):
        return ""
    tags = set(entry.get("tags", ())) | set(sense.get("tags", ()))
    # The Russian extractor often leaves usage abbreviations in the gloss.
    prefix = re.match(r"^[\s,;]*(?:(?:[а-яё-]{2,16}\.|или\b|и\b)[\s,;]*)*",
                      sense["glosses"][0].lower())[0]
    categories = [c if isinstance(c, str) else c["name"] for c in sense.get("categories", ())]
    labels = " ".join([*sense.get("raw_tags", ()), prefix, *categories]).lower()
    gloss = sense["glosses"][0]
    if (tags & BAD_TAGS or BAD_LABEL.search(labels) or PROPER_REFERENCE.fullmatch(gloss)
            or MARKED_DEFINITION.match(gloss.lower())):
        return ""
    if SPECIAL_DEFINITION.match(gloss.lower()) or sum(bool(DOMAIN.search(c.lower())) for c in categories) >= 2:
        return "T"
    return "D" if sense.get("topics") or DOMAIN.search(labels) else "N"


def extract(source, target):
    flags = {}
    first = {}
    inflected = set()
    seen_noun = set()
    with gzip.open(source, "rb") as rows:
        for row in rows:
            if b'"lang_code": "ru"' not in row:
                continue
            entry = json.loads(row)
            word = entry.get("word", "")
            if entry.get("lang_code") != "ru" or not word.islower() or not RUSSIAN.fullmatch(word):
                continue
            key = normalize(word)
            sense = lead_sense(entry)
            if sense.get("form_of") or "form-of" in sense.get("tags", ()):
                inflected.add(key)
            grade = quality(entry, sense)
            if grade:
                first.setdefault(key, entry["pos"])
            if entry["pos"] == "noun":
                if grade and key not in seen_noun:
                    flags.setdefault(key, set()).add("L")
                if citation(entry, sense):
                    seen_noun.add(key)
                for candidate in entry.get("senses", ()):
                    if not candidate.get("glosses"):
                        continue
                    grade = quality(entry, candidate)
                    if grade:
                        first.setdefault(key, entry["pos"])
                        flags.setdefault(key, set()).add(grade)
                        if candidate.get("examples"):
                            flags[key].add("E")
                        if "adjective" in entry.get("tags", ()):
                            flags[key].add("S")
    assert len(flags) > 50_000, len(flags)
    with target.open("w", encoding="utf-8") as output:
        for word, tags in sorted(flags.items()):
            if first[word] == "noun":
                tags.add("P")
            if word in inflected:
                tags.add("F")
            output.write(f"{word}\t{''.join(sorted(tags))}\n")


def subtitle_counts(path):
    counts = Counter()
    with path.open(encoding="utf-8") as source:
        for line in source:
            word, count = line.rsplit(None, 1)
            if RUSSIAN.fullmatch(word):
                counts[normalize(word)] += int(count)
    return counts


def translated_nouns(path):
    with path.open(encoding="utf-8", newline="") as source:
        return {normalize(row["bare"]) for row in csv.DictReader(source, delimiter="\t")
                if row["bare"].islower() and row["translations_en"] and row["pl_only"] != "1"}


def file_sha(path):
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for block in iter(lambda: source.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


if __name__ == "__main__":
    from pathlib import Path
    import sys

    source = Path(sys.argv[1])
    if file_sha(source) != WIKI_SHA:
        sys.exit(f"Expected the pinned Wiktionary dump from {WIKI_URL}")
    extract(source, Path(sys.argv[2]))
