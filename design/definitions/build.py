#!/usr/bin/env python3
"""Project public dictionary dumps into the app's definition assets (see README.md)."""
import argparse
import functools
import gzip
import hashlib
import importlib.util
import io
import json
import re
import sys
import zipfile
from collections import Counter
from pathlib import Path

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
KEY = {"en": re.compile("[a-z]{3,8}"), "ru": re.compile("[а-я]{3,8}")}
WORDS = re.compile(r"[^\W_]+(?:['’][^\W_]+)*")

# Sense tags and Russian labels. BAD senses are used only when nothing else exists; NEVER senses only for crude words.
NEVER = {"vulgar", "offensive", "derogatory", "slur", "ethnic slur", "pejorative", "вульг.", "бран.", "груб.", "обсц.", "матерн."}
BAD = {"obsolete", "archaic", "dialectal", "dialect", "slang", "nautical", "heraldry", "dated", "rare", "historical",
       "computing", "abbreviation", "initialism", "acronym", "misspelling", "uncommon", "nonstandard", "poetic",
       "internet", "mathematics", "military", "law", "grammar",
       "устар.", "диал.", "сниж.", "рег.", "мол.", "мор.", "жарг.", "спец.", "истор.", "ист.", "церк.", "прост.", "обл.", "арх.", "поэт.", "редк.", "сленг."}
# A sense that only names a grammatical form; what follows its ";" may still explain the word.
FORM_ONLY = re.compile(r"(?:(?:действ|страд)\. ?)?(?:дееприч|прич\.|причастие|деепричастие)|форма [^;,]{0,60}?\b(?:падежа|числа|наклонения|глагола|причастия)\b|(?:сравн|превосх)\.|наречие (?:к|от)\b|"
                       r"нареч\. |(?:одно|много)кр(?:\.|атн)|кратк\. ф", re.I)
# Field and register labels at the start of a Russian sense: any abbreviation that does not name a reference.
ABBR = r"(?!(?:женск|жен|уменьш|умень|усилит|смягчит|ласк|увелич|унич|уничиж|см|сокр|т)\b)\(?[а-яё]+(?:\.?-[а-яё]+|\.[а-яё]+)*\.\)?"
LABEL = re.compile(rf"^(?:(?:союз|частица|предлог|предик)\.?,?\s+(?=[а-яё]+\.))?(?:{ABBR}(?:\s*\([^)]*\))?[\s,;:—–-]*(?:(?:и|или)\s+(?={ABBR}))?)+"
                   r"(?=[а-яё(«\w])", re.I)
# Labels and grammar notes inside a sense.
NOTE = (r"\b(?:одуш|неодуш|зоол|орнитол|ихтиол|энтомол|ботан|анат|геол|геометр|матем|филос|церк|субстантивир|разг|устар|собир|"
        r"перен|кулин|физиол|лингв)\.")
LEFTOVER = re.compile(rf"по знач(?:ению|\.)|\b(?:глаг|гл|прил|сущ)\.|{NOTE}", re.I)
# "Related to the noun X": say the noun's meaning instead.
RELATED = re.compile(r"^(?:связанный|относящийся)[^;]*?по знач(?:ению|\.)\s*с (?:существительн\w+|сущ\.)\s+(?P<noun>[а-яё-]+)(?P<tail>.*)$", re.I)


def unlabel(gloss):
    gloss = gloss.replace("·", "")
    gloss = re.sub(rf"\s*\([^()]*(?:{NOTE}|\bпо знач(?:ению|\.))[^()]*\)", "", gloss, flags=re.I)
    gloss = re.sub(r"(?<=\w)[;,]\s*(?:а также )?перен\..*", "", gloss)
    gloss = re.sub(r"\bпо значению(?!\s+(?:гл|глаг|глагол\w*|прил\w*|сущ\w*|с)\b)(?![\w.])", "по смыслу", gloss)
    return re.sub(rf"{NOTE}[,;]?\s*", "", gloss, flags=re.I).strip(" ,;:—–-")


EN_FORM = re.compile(r"^(?:\(?[^)]*\)\s*)?(?:the )?(?:(?:plural|singular|simple|past|present|third|comparative|superlative|inflection|"
                     r"gerund|alternative|alternate|obsolete|archaic|dated|rare|nonstandard|informal|another|abbreviation|"
                     r"initialism|short|synonym|misspelling|eye dialect|pronunciation|clipping|contraction|female|feminine|diminutive)"
                     r"\b[^:.;]{0,60}?\b(?:of|to spell|way of spelling|for)\b|see\b)", re.I)
IRREGULAR = re.compile(r"^(?:the )?(?:(?:simple )?past(?: tense)?(?: form)?(?: and (?:the )?past participle(?: form)?)?|past participle|"
                       r"plural(?: form)?|comparative(?: (?:form|degree))?|superlative(?: (?:form|degree))?)"
                       r"(?: and (?:the )?past participle)? of (?:the verb )?['\"“]?([a-z]+)\b", re.I)
RU_REF = re.compile(
    r"^(?P<kind>то же,? что(?: и)?|(?:(?:процесс|результат) )?(?:действи[ея]|процесс|состояние|свойство|качество)"
    r"(?:(?: или| и|,) (?:действие|состояние|свойство|качество|процесс|результат))*(?: по знач(?:\.|ению))?(?: по)?"
    r" (?:(?:несов|сов)\. )?(?:гл\.|глаг\.|глагол\w*|прил\.|прилагательн\w*):?|"
    r"женск\.(?: к| от)?|жен\. к|"
    r"(?:(?:уменьш|умень|ласк|увелич|усилит|смягчит|унич|уничиж)\.?[\s,-]*(?:(?:и|или)\s+)?)+(?:\bк\b|\bот\b)?(?: сущ\.)?|к сущ\.|см\.|синоним(?: слова)?:?)"
    r"\s+[«„\"]?(?P<target>[а-яё][а-яё-]*[а-яё])[»“\"]?(?P<tail>.*)$", re.I)


# Regional and foreign usage: such a sense loses against any ordinary one.
REGIONAL = {t + "." for t in ("рег обл диал укр белор бел каз казах узб тадж кирг арм груз эст латв азерб молд сиб урал дон кубан волог "
                              "новг пск арх смол ряз одесск южн юж сев вост зап амер брит австр нем польск прибалт кавк дальневост").split()}
BAD |= REGIONAL


def lines(path):
    with (gzip.open if str(path).endswith(".gz") else open)(path, "rt", encoding="utf-8") as stream:
        yield from stream


def listed(path):
    return [l.rstrip("\n").split("\t") for l in lines(path) if l.strip() and not l.startswith("#")]


def tokens(text):
    return tuple(WORDS.findall(text.casefold().replace("ё", "е").replace("’", "'")))


class Blocklist:
    """Obscene words and slurs that no definition text may contain."""

    def __init__(self, terms):
        self.terms = {tokens(t) for t in terms} - {()}
        self.longest = max(map(len, self.terms), default=0)

    def __call__(self, text):
        words = tokens(text)
        return any(words[i:i + n] in self.terms
                   for n in range(1, self.longest + 1) for i in range(len(words) - n + 1))


def balanced(text):
    for a, b in ("()", "[]", "«»", "“”"):
        depth = 0
        for ch in text:
            depth += (ch == a) - (ch == b)
            if depth < 0:
                return False
        if depth:
            return False
    return text.count('"') % 2 == 0 and not re.search(r"(?<!\w)'(?:(?!'(?!\w)).)*$", text)


# Places where a long sense can be cut and still be a whole thought.
CUTS = (r"(?<=[.!?])\s+(?=[A-ZА-ЯЁ])", r";\s", r"\s[—–]\s(?=(?:a|an|the|это|то есть)\b)", r":\s",
        r",?\s(?=\((?!.*\)))", r",\s(?=(?:which|who|whose|where|usually|especially|often|typically|such as|including|particularly|"
        r"sometimes|generally|used|having|characterized|especially|and is|as in|but|so that|for example|e\.g|but|"
        r"котор|обычно|особенно|как правило|а также|напр|например|чаще|преимущественно|имеющ|служащ|предназначенн|"
        r"используем|применяем|состоящ|отличающ)\w*)")
# Second choice, only when none of the above leaves a whole thought.
WEAK_CUTS = (r",\s(?=[а-яё]+(?:щ|вш|нн|ем|им)(?:ий|ый|ая|ое|ее|ые|ие|ую|ой|ым|ом|его|ему|ей|их)(?:ся)?\b)",
             r",\s(?=(?:не|способн\w+|часто|иногда)\b)", r"\s[—–]\s", r"\s(?=и \w+(?:щ|вш)\w+\s)", r",\s(?=(?:с|со|в|во|на|под|как|так)\s)",
             r",\s(?=(?:а|но|и(?! т\.)|или|что|где|когда|чтобы|при|для|and|or|with|as|from|that|when|where|made|called)\b)",
             r",?\s(?=(?:which|that|for the purpose|in order)\b)")
# A Russian clause that ends in a gerund or a preposition is half a thought.
HANGING = re.compile(r"\b(?:\w{3,}(?:ясь|аясь|уясь|вшись)|\w{4,}(?:ая|яя|уя)(?<!ная)(?<!кая)(?<!шая)(?<!щая)|в|во|на|с|со|по|для|к|от|из|за|о|об|у|не|как|но|а|что|при|без|до|над|под|между)$")
# Last choice for Russian: stop before the phrase that says what the thing is for or looks like.
LAST_CUTS = (r",?\s(?=(?:для|в виде|в форме|с целью|по|представляющ\w+|расположенн\w+|состоящ\w+|служащ\w+)\s)",)
DANGLING = re.compile(r"(?:\b(?:and|or|of|the|with|to|an|e\.g|i\.e|и|или|для|который|которого|из|над)|[,;:/–—(-])$", re.I)


PARTS = {"n": "noun", "v": "verb", "a": "adj", "s": "adj", "r": "adv"}


def tidy(text, limit=140, extra=()):
    """Return a clean text of 10..limit characters, or None when no safe cut exists."""
    text = re.sub("[́­​-‏⁠﻿]|◆.*|\\[[^\\]]*\\]", "", text)
    text = re.sub(r"^\s*(?:\d\.\s*)?(?:\([^()]*\)\s*)?", "", re.sub(r"\s+", " ", text).strip())
    text = re.sub(r"(?<=\w)' (?=is |are )", " ", text)  # a leftover of bold markup
    text = re.sub(r"\(\s*\)|\s*\((?:лат\.|from |see )[^()]*(?:\([^()]*\))?[^()]*\)", "", text)
    if re.search("[а-я]", text):
        text = re.sub(r"\s*\([^()]*(?:[A-Z][a-z]+|’)[^()]*\)", "", text)  # Latin names
    text = re.sub(r"\s*\([^()]*\.\)\.?$|\s*\(\s[^()]*\)|(?:\s\.)+$", "", text)  # a closing remark that ends in an abbreviation
    text = re.sub(r"\s+([,;:.!?])", r"\1", text).strip(" ;,:—–-")
    for end, full in ((r"и т\. ?п\.", "и тому подобное"), (r"и т\. ?д\.", "и так далее"), (r"и (?:др|пр)\.", "и другое"),
                      (r",? etc\.", " and so on")):
        longer = re.sub(end + r"(?=\)?\.?$)", full, text)
        text = longer if len(longer) <= limit else re.sub(r",?\s*" + end + r"(?=\)?\.?$)", "", text)
    if len(text) > limit:
        text = re.sub(r"\s*\([^()]*\)", "", text).strip()
    if len(text) > limit:
        for cut in CUTS + WEAK_CUTS + LAST_CUTS + extra:
            ends = [m.start() for m in re.finditer(cut, text) if 12 <= m.start() <= limit]
            heads = [text[:e].rstrip(" ;,:—–-") for e in reversed(ends)]
            head = next((h for h in heads if balanced(h) and not DANGLING.search(h.rstrip(".)»\"'"))
                         and not HANGING.search(h)), None)
            if head:
                text = head
                break
        else:
            return None
    if not re.search(r"[.!?]\s+[^.!?]*\w", text.rstrip(".")):
        text = re.sub(r",? etc$", "", text.rstrip("."))
        text = re.sub(r'\.(?=["”]$)', "", text)
    first = next((i for i, ch in enumerate(text) if ch.isalpha()), None)
    if first is None or not 10 <= len(text) <= limit or not balanced(text) or re.search(r"\(['’]", text):
        return None
    if re.search(r"[A-Z]'(?![a-z])|\w'$|\(\s|\s\)", text) or re.search(r"[<>{}`_*|\\=]|https?:|\[|\]|…|\.\.\.", text) or DANGLING.search(text.rstrip(".)»\"'’‘")):
        return None
    return text[:first] + text[first].upper() + text[first + 1:]


def english(args, blocked, crude, slurs, overrides):
    wanted = {w for w in (args.data / "enable1.txt").read_text().split() if re.fullmatch("[a-z]{2,12}", w)}  # long words serve as bases
    inflected = dict(listed(args.inflections))
    slurs = slurs | {form for form, base in inflected.items() if base in slurs}  # a form of a slur gets no line
    sources = {"S": {}, "O": {}, "E": {}}  # word -> [(tags, gloss)] in source order
    for code, path in (("S", args.en_simple), ("E", args.en_wikt)):
        for line in lines(path):
            entry = json.loads(line)
            word = entry.get("word")
            if word not in wanted or entry.get("lang_code", "en") != "en" or entry.get("pos") in ("name", "symbol", "character"):
                continue
            for sense in entry["senses"]:
                tags = {t.lower() for t in sense.get("tags", []) + sense.get("raw_tags", [])}
                if "sometimes" in tags:
                    tags -= NEVER
                if sense.get("form_of") or sense.get("alt_of"):
                    tags.add("form-of")
                gloss = (sense.get("glosses") or [""])[-1]
                sources[code].setdefault(word, []).append((tags, gloss, entry.get("pos")))
    with zipfile.ZipFile(args.oewn) as archive:
        names = sorted(archive.namelist())
        synsets = {k: v for n in names if re.match(r"(noun|verb|adj|adv)\.", n) for k, v in json.loads(archive.read(n)).items()}
        kinds = Counter(h for v in synsets.values() for h in v.get("hypernym", []))
        for name in names:
            if not name.startswith("entries-"):
                continue
            for word, parts in json.loads(archive.read(name)).items():
                if word not in wanted:
                    continue
                # The part of speech with the most senses is the everyday one.
                for pos, info in sorted(parts.items(), key=lambda p: -len(p[1].get("sense", []))):
                    for sense in info.get("sense", []):
                        synset = synsets[sense["synset"]]
                        gloss = synset["definition"][0]
                        domain = re.match(r"\(([^)]*)\)\s*", gloss)
                        tags = {t.split("%")[0] for t in sense.get("exemplifies", []) + synset.get("exemplifies", [])}
                        tags = {{"vulgarism": "vulgar", "obscenity": "vulgar", "disparagement": "derogatory",
                                 "ethnic_slur": "slur", "archaism": "archaic", "colloquialism": "colloquial"}.get(t, t) for t in tags}
                        if kinds[sense["synset"]] >= 3:  # a sense with many kinds of it is a common one
                            tags.add("common")
                        if domain:
                            tags |= set(re.findall("[a-z]+", domain[1].lower()))
                            gloss = gloss[domain.end():]
                        sources["O"].setdefault(word, []).append((tags, gloss, pos))

    def senses(word, part=None):
        """Usable (source, text) pairs, best first; optionally of one part of speech."""
        found = []
        for order, code in enumerate("SOE"):
            records = sources[code].get(word, [])
            kinds_of = Counter(r[2] for r in records)
            if code == "S" and records and records[0][2] == "adj" and kinds_of["noun"] >= kinds_of["adj"]:
                records = sorted(records, key=lambda r: r[2] != "noun")
            for index, (tags, gloss, pos) in enumerate(records):
                if part and PARTS.get(pos, pos) not in part or "form-of" in tags or EN_FORM.match(gloss) or (tags & NEVER and word not in crude):
                    continue
                # Too long or blocked as a whole: the first sentence, else all but the last clause.
                text = next((t for part in (re.split(r"(?<=[a-z)]\.) (?=[A-Z])", gloss)[0] if len(gloss) > 130 else gloss,
                                                gloss, re.split(r"(?<=[a-z)]\.) (?=[A-Z])", gloss)[0], re.sub(r",[^,]*$", "", gloss))
                             if (t := tidy(part)) and not blocked(t)), None)
                if not text or tokens(text) == (word,):
                    continue
                poor = bool(tags & BAD) or code == "S" and len(text.split()) < 3 or bool(re.match(r"(?:A|An) (?:surname|(?:male |female )?given name)|Terms |Senses ", text))
                other = code == "S" and records[0][2] == "noun" and pos != "noun"  # leave a noun to the next source
                found.append(((poor, other, order, code == "O" and "common" not in tags, index), code, text))
        return [(code, text) for _, code, text in sorted(found)]

    def irregular(word):
        """(label, base) when the first thing a dictionary says about the word is an irregular form."""
        for code in "SE":
            records = sources[code].get(word)
            if not records:
                continue
            if code == "E" and word in sources["O"]:
                continue
            heads = [records[0][:2]]  # what the page says first
            for tags, gloss in heads:
                match = IRREGULAR.match(gloss)
                if match and not tags & (BAD | NEVER):
                    base = match[1].lower()
                    if base != word and base in wanted and word not in regular(base):
                        label = gloss[:match.start(1)].lower()
                        label = ("Past tense" if "past tense" in label or "simple past" in label or "past of" in label else
                                 "Past participle" if "participle" in label else "Plural" if "plural" in label else
                                 "Comparative" if "comparative" in label else "Superlative")
                        return label, base
        return None

    def named(base, part, prefix):
        """prefix plus the base's meaning as that part of speech, or None."""
        for code, meaning in senses(base, part)[:1] or ():
            if base in overrides:
                code, meaning = "W", overrides[base]
            short = tidy(meaning, 140 - len(prefix), (r"\s(?=(?:because|and|or)\b)", r",\s"))
            if short:
                return code, prefix + short[0].lower() + short[1:]
        return (own[base][0], prefix + own[base][1][0].lower() + own[base][1][1:]) if base in overrides and len(prefix + own[base][1]) <= 140 else None

    own = {w: s[0] for w in sorted(wanted) if (s := senses(w))}
    own.update({w: ("W", t) for w, t in overrides.items() if w in wanted})
    rows, links = {}, {}
    for word in sorted(wanted):
        if not KEY["en"].fullmatch(word) or word in slurs:
            continue
        base = inflected.get(word)
        if base and base != word:
            if KEY["en"].fullmatch(base) and base in own and base not in slurs and word in regular(base):
                links[word] = base
            elif base in own and word not in overrides:
                if row := named(base, None, f"A form of {base}: "):
                    rows[word] = row
            elif word in own:
                rows[word] = own[word]
        elif word in own:
            rows[word] = own[word]
        else:  # only a cross-reference: follow it once
            for code in "SOE":
                for tags, gloss, pos in sources[code].get(word, ()):
                    match = re.match(r"(?:alternative (?:spelling|form) of|synonym of|another (?:way to spell|spelling of|word for))\s+"
                                     r"([a-z]+)(?=$|[.,;:(])", gloss, re.I)
                    if match and not tags & (NEVER | BAD) and match[1] in own and word not in rows:
                        if row := named(match[1], {PARTS.get(pos, pos)}, f"Same as {match[1]}: "):
                            rows[word] = row
    any_forms = {f for base in wanted for f in regular(base)}
    pending = {w: f for w in sorted(wanted) if KEY["en"].fullmatch(w) and w not in slurs and w not in overrides
               and (f := irregular(w)) and f[1] in own}
    for word, (label, target) in pending.items():
        if target in pending:
            continue
        part, other = {"Plural": ({"noun"}, "Plural form, from"), "Comparative": ({"adj", "adv"}, "Comparative, from"),
                       "Superlative": ({"adj", "adv"}, "Superlative, from"), "Past tense": ({"verb"}, "Past form, from the verb"),
                       "Past participle": ({"verb"}, "Participle, from the verb")}[label]
        shown = rows.get(links.get(target, target), own[target])[1]
        # "Plural of x: ..." quotes the text x itself shows. Another part of speech, or a word that also looks regular, is worded differently.
        row = named(target, part, f"{label} of {target}: ")
        if not row or word in any_forms or tokens(shown)[:len(tokens(row[1])) - 3 - (label == "Past participle" or label == "Past tense")] != tokens(row[1])[len(tokens(f"{label} of {target}")):]:
            row = named(target, part, f"{other} {target}: ")
        if row:
            rows[word] = row
            links.pop(word, None)
    for word, base in links.items():
        if base in rows and base not in links:
            rows[word] = "=", base
        elif word in own:
            rows[word] = own[word]
    # A form that no list names and no source gives a meaning of its own: has, bade, badder.
    scowl = {w for path in (args.data / "scowl").glob("*-words.*") for w in path.read_text(encoding="latin-1").split()}
    for word in sorted(wanted & scowl):
        if not KEY["en"].fullmatch(word) or word in slurs or word in rows or word in inflected:
            continue
        for tags, gloss, pos in (r for c in "SE" for r in sources[c].get(word, ())):
            match = re.search(r"\b(?:of|spelling|synonym of) (?:the verb )?['\"“]?([a-z]+)(?=$|['\"”.,;:(])", gloss)
            if match and not tags & NEVER and EN_FORM.match(gloss) and match[1] != word and match[1] in own:
                if row := named(match[1], {PARTS.get(pos, pos)}, f"A form of {match[1]}: "):
                    rows[word] = row
                    break
    for word, (code, text) in rows.items():  # a lemma named in a prefix may itself be unprintable
        if code != "=" and blocked(text) and ": " in text:
            text = text.split(": ", 1)[1]
            rows[word] = code, text[0].upper() + text[1:]
    # Grid words (SCOWL up to 50, rare, chaotic), crude words and links with their targets always stay.
    required = {w for path in (args.data / "scowl").glob("*-words.*") if int(path.suffix[1:]) <= 50
                for w in path.read_text(encoding="latin-1").split()} | args.rare | args.chaos | crude
    required |= {x for w, (code, base) in rows.items() if code == "=" for x in (w, base)}
    counts = {w: int(n) for w, n in listed(args.data / "gb_counts_vocab.tsv")}
    return rows, required, lambda w: (-counts.get(w, 0), w)


def regular(base):
    """Regular -s, -ed and -ing spellings of a base."""
    vowels = "aeiou"
    if base.endswith("y") and len(base) > 1 and base[-2] not in vowels:
        return {base[:-1] + "ies", base[:-1] + "ied", base + "ing"}
    s = base + ("es" if base.endswith(("s", "x", "z", "ch", "sh")) or base in ("do", "go", "echo", "hero", "potato", "tomato", "veto") else "s")
    if base.endswith("ie"):
        return {s, base + "d", base[:-2] + "ying"}
    if base.endswith("e"):
        stem = base if base.endswith(("ee", "oe", "ye", "inge")) else base[:-1]
        return {s, base + "d", stem + "ing"}
    stem = base + "k" if base.endswith("c") else base
    if (len(base) >= 3 and base[-1] not in vowels + "wxy" and base[-2] in vowels and base[-3] not in vowels
            and (sum(c in vowels for c in base) == 1 or base in
                 "admit begin commit equip occur omit permit prefer refer regret submit upset".split())):
        stem = base + base[-1]
    return {s, stem + "ed", stem + "ing"}


def fold(word):
    return word.replace("ё", "е")


def module(name, file):
    """A script of design/russian/."""
    spec = importlib.util.spec_from_file_location(name, REPO / "design/russian" / file)
    sys.path.insert(0, str(REPO / "design/russian"))
    loaded = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(loaded)
    return loaded


def russian(args, blocked, crude, slurs, overrides):
    with open(args.lexicon, encoding="utf-8") as stream:  # word, marker, surface count, rank, flags
        words = {f[0]: f[1:] for f in (l.rstrip("\n").split("\t") for l in stream)}
    flags = {w: f[-1] for w, f in words.items()}
    answers = {w.replace("ё", "е") for w, *_ in listed(args.answers)}
    keys = {w for w, f in flags.items() if f in ("AB", "B", "SB", "H")} | answers | crude | args.rare  # both alphabets; KEY filters
    entries = {}  # spelling -> [(part of speech, tags, gloss)]
    for line in lines(args.ru):
        entry = json.loads(line)
        spelling = entry["word"]
        if entry.get("lang_code", "ru") != "ru" or spelling != spelling.lower():
            continue
        for sense in entry["senses"]:
            if sense.get("form_of") or sense.get("alt_of") or "form-of" in sense.get("tags", []) or not sense.get("glosses"):
                continue
            gloss = re.sub("[\u0301]|^\\s*\\d\\.", "", re.sub(r"[^\S ]", " ", sense["glosses"][0])).strip()
            if not gloss or "  " in gloss:  # the dump dropped a template: words are missing
                continue
            tags = {t.lower() for t in sense.get("raw_tags", [])}
            gloss = re.sub(r"^(?:результат|итог) так\w+ действия[;,]\s*", "", gloss)
            if FORM_ONLY.match(gloss):
                gloss = gloss.partition(";")[2].strip()
                if len(gloss.split()) < 3 or FORM_ONLY.match(gloss):
                    continue
            label = LABEL.match(gloss)
            if label and not RU_REF.match(gloss):
                tags |= {t + "." for t in re.findall(r"[а-я-]+", label[0].lower())}
                gloss = gloss[label.end():].lstrip(" —–-,;:")
            gloss = unlabel(gloss)
            entries.setdefault(spelling, []).append((entry.get("pos"), tags, gloss))

    # A bare element or a genus says less than the senses after it.
    vague = re.compile(r"химический элемент с[^,;]*(?:,[^,;]*)?$|(?:род\b|растение семейства \w+$)")
    for found in entries.values():
        found[:] = [(p, t, re.sub(r"^химический элемент с атомным номером[^,]*,[^,;]*[,;]\s*(?=\w+ \w+)", "", g))
                    for p, t, g in found]
    special = {f + "." for f in "воен техн морск матем театр спорт юр экон комп информ геометр геом".split()}
    rank = {"noun": 0, "adj": 1, "verb": 2, "adv": 3}
    for found in entries.values():
        found.sort(key=lambda s: (bool(s[1] & (NEVER | BAD)), bool(vague.match(s[2])), bool(re.match(r"(?:действие|свойство) по знач[^;]*$", s[2])), rank.get(s[0], 4), bool(s[1] & special), "перен." in s[1]))
    by_key = {}
    for spelling in entries:
        by_key.setdefault(spelling.replace("ё", "е"), []).append(spelling)

    def meaning(spelling, part=None, limit=140):
        """The first sense that reads well. With a part of speech: the one step of a cross-reference, no further."""
        for pos, tags, gloss in entries.get(spelling, ()):
            if part and pos != part:
                continue
            gloss = re.split(r";?\s*(?:соответствует по значению|аналогичн\w* по значению)", gloss)[0]
            gloss = re.sub(r"^сокр\.(?: от)? ", "коротко вместо: ", gloss, flags=re.I)
            ref = RU_REF.match(gloss)
            if ref and ref["kind"].lower().startswith("то же"):
                rest = LABEL.sub("", ref["tail"].lstrip(" ;,—:"))
                if rest.startswith(("действие по", "свойство по", "качество по")):
                    gloss = rest
            related = RELATED.match(gloss)
            if related:
                if part:
                    continue
                lead = f"Относящийся к слову «{related['noun']}»: "
                inner = meaning(related["noun"], "noun", 400)
                short = inner and tidy(inner, limit - len(lead))
                text = (tidy(lead + short[0].lower() + short[1:], limit) if short else
                        tidy(related["tail"].partition(";")[2].strip(), limit))
                if text and not LEFTOVER.search(text) and not blocked(text):
                    return text
                continue
            match = RU_REF.match(gloss)
            tail = match["tail"].lstrip() if match else ""
            if match and not match["kind"].lower().startswith("то же"):
                tail = tail.partition(";")[2] and ";" + tail.partition(";")[2]  # past the list of verbs
            said = LABEL.sub("", re.sub(r"^(?:\([^)]*\))?[\s;,—:]*", "", tail))
            said = re.sub(r"^сокр\.(?: от)? ", "коротко вместо: ", said, flags=re.I)
            if (match and match["kind"].lower().startswith("то же") and tail[:1] in tuple(";,(—:") and len(said.split()) > 3
                    and not RU_REF.match(said)):
                # "Same as X; explanation": the explanation is better than whatever X means first.
                text = tidy(said, limit)
            elif (match and not match["kind"].lower().startswith(("то же", "жен", "уменьш", "ласк", "увелич", "унич", "см", "синоним")) and len(said.split()) > 1
                    and not re.match(r"(?:а |также|сам|тако|эт|результат|итог|то же|тж)", said)):
                text = tidy(said, limit)  # the entry's own explanation beats the bare cross-reference
            elif match and match["kind"].lower().startswith("то же") and re.fullmatch(r"(?: [а-яё-]+){1,4}", match["tail"]):
                text = tidy(match["target"] + match["tail"], limit)  # a phrase explains itself
            elif match:
                kind, target = match["kind"].lower(), match["target"]
                if part or target == spelling or tags & {"комп.", "игр."}:  # "game slang: same as X" says nothing outside the game
                    continue
                if "прил" in kind or kind.startswith(("свойство", "качество")) and "гл" not in kind:
                    prefix, wanted = f"Качество: {target}", "adj"
                elif kind.startswith(("действи", "процесс", "результат", "состояние", "свойство", "качество")):
                    prefix, wanted = f"Действие: {target}", "verb"
                else:
                    prefix = (f"О женщине: {target}" if kind.startswith("жен") else
                              f"Уменьшительное от слова «{target}»" if kind.startswith(("уменьш", "умень", "ласк", "смягчит")) else
                              f"Усилительная форма слова «{target}»" if kind.startswith(("увелич", "унич", "усилит")) else "")
                    wanted = pos
                inner = meaning(target, wanted, 400)
                bare = tidy(prefix, limit) if wanted != pos else None  # only an action or a quality can stand alone
                if not inner:
                    phrase = kind.startswith("то же") and match["tail"].startswith(" ")  # "то же, что зубной врач"
                    text = tidy(target + match["tail"], limit) if phrase else bare
                elif prefix:
                    lead = prefix + (", то есть " if prefix.startswith(("Действие", "Качество", "О ")) else ": ")
                    short = tidy(inner, limit - len(lead), (r",\s",))
                    text = tidy(lead + short[0].lower() + short[1:], limit) if short else bare
                else:
                    text = tidy(inner, limit, (r",\s",))
            elif not part and gloss != spelling and gloss in entries:  # one word: say what it means
                inner = meaning(gloss, pos, 400)
                text = tidy(f"{gloss}: {inner[0].lower()}{inner[1:]}" if inner else gloss, limit)
            else:
                text = tidy(gloss, limit)
            if text and LABEL.match(text):
                text = tidy(LABEL.sub("", text), limit)
            if text and tokens(text) != tokens(spelling) and not LEFTOVER.search(text) and not blocked(text) and not re.match(r"(?:Результат|Итог) так", text) and not re.match(r"То же,? что[^:]*$", text):
                return text
        return None

    rows, source = {}, {}  # source: the spelling each R text is about
    for key in sorted(keys):
        if not KEY["ru"].fullmatch(key) or key in slurs:
            continue
        if key in overrides:
            rows[key] = "W", overrides[key]
            continue
        # Folded homographs: a noun first, then the spelling with more senses.
        spellings = sorted(by_key.get(key, ()), key=lambda s: (entries[s][0][0] != "noun", -len(entries[s]), s))
        for spelling in spellings:
            text = meaning(spelling)
            if text:
                rows[key], source[key] = ("R", text), spelling
                break
    required = answers | args.rare | args.chaos | crude | {w for w, f in flags.items() if f == "H"}

    def order(word):  # by rank; unranked words by how often they are seen
        _, count, place, _ = words.get(word, (0, 0, 0, ""))
        return int(place) or float("inf"), -int(count), word

    def link(shipped):
        """A bonus word without a line points to its first lemma (alphabetical) that has one."""
        morphology = module("ru_morphology", "build.py")
        analysis = morphology.lexicon(morphology.DATA)[0]
        links = {}
        for word in keys:
            word = word.replace("ё", "е")
            if KEY["ru"].fullmatch(word) and word not in slurs and word not in shipped and word in analysis:
                found = analysis[word] if isinstance(analysis[word], list) else [analysis[word]]
                # Same crude status, and no blocked word or slur on either side.
                fit = lambda l: l in shipped and (l in crude) == (word in crude) and not (blocked(l) or blocked(word) or l in slurs)
                if target := next((l for l in sorted({l for l, _ in found}) if fit(l)), None):
                    links[word] = "=", target
        return links

    return rows, required, order, link, meaning, source


def lexicon(path):
    """The accepted keys of ru/lexicon.bin (the engine's Lexicon format) and those of its grid rows."""
    data, at = path.read_bytes(), 9

    def word(previous):
        nonlocal at
        same, more = data[at:at + 2]
        at += 2 + more
        return previous[:same] + "".join("абвгдежзийклмнопрстуфхцчшщъыьэюя"[c] for c in data[at - more:at])

    grid, forms, last = [], [], ""
    for _ in range(int.from_bytes(data[6:9], "big")):
        last = word(last)
        at += 5  # rank, SCOWL, flags
        if data[at - 1] & 5:  # ANSWER or CHAOS
            grid.append(last)
    size, last = int.from_bytes(data[at:at + 4], "big"), ""
    at += 4 + 4 * ((size + 31) // 32)
    for _ in range(size):
        last = word(last)
        forms.append(last)
    assert data[:4] == b"WWLR" and at == len(data), path
    return forms, grid


def yo_cards(args, blocked, crude, slurs, meaning, source):
    """ru/yo-definitions.bin: the lines that make the app show the true card of every ё-on word (README, «ё»)."""
    def packed(path):
        with gzip.open(path, "rt", encoding="utf-8") as stream:
            return {w: (s, t) for w, s, t in (l.rstrip("\n").split("\t", 2) for l in stream)}

    shipped = packed(args.out / "ru/definitions.bin")
    forms, grid = lexicon(REPO / "app/src/main/assets/ru/lexicon.bin")
    spell = {k: [k] for k in forms}  # key -> its ё-on words, the grid one first
    spell.update((k, v) for k, *v in listed(args.yo) if k in spell)
    words = sorted(w for v in spell.values() for w in v)
    marks = dict(listed(HERE / "yo.tsv"))
    assert marks.keys() <= set(words), f"yo.tsv: no ё-on word: {sorted(marks.keys() - set(words))}"
    lemmas = {}
    for word, lemma, _, noncommon, _ in module("ru_yo", "yo.py").readings():
        if not noncommon:
            lemmas.setdefault(word, set()).add(lemma.lower())

    def own(word, mark):
        """(source, text) of a text about exactly this spelling."""
        key = fold(word)
        kind, text = shipped.get(key, ("=", None))
        if kind == "=" or key in slurs:
            return None
        if mark not in (None, "=", "-"):
            return "W", mark
        only = spell.get(key, [key])
        about = source[key] if kind == "R" else only[0] if len(only) == 1 else None
        if word == about or mark == "=":
            return kind, text
        sense = None if mark == "-" else meaning(word)
        return ("R", sense) if sense else None

    mine = functools.cache(lambda word: own(word, marks.get(word)))

    def truth(word):
        """(link base or "", text), or None for no card."""
        key = fold(word)
        if row := mine(word):
            return "", row[1]
        if key in slurs:
            return None
        for base in sorted(lemmas.get(word, ()), key=lambda l: (fold(l), l)):
            if (base != word and KEY["ru"].fullmatch(fold(base)) and (fold(base) in crude) == (key in crude)
                    and not (blocked(key) or blocked(fold(base)) or fold(base) in slurs) and mine(base)):
                return base, mine(base)[1]
        return None

    for key, pair in spell.items():
        if len(pair) > 1 and shipped.get(key, ("",))[0] == "W":
            assert all(w in marks or meaning(w) for w in pair), f"yo.tsv: whose is the W text of {key}? {pair}"
    for word, mark in marks.items():
        assert mark != "=" or own(word, "=") != own(word, None), f"yo.tsv: '=' changes nothing for {word}"
    cards = {w: truth(w) for w in words}
    for key in grid:
        assert cards[spell[key][0]], f"grid word without a card: {spell[key][0]}"

    targets = {c[0] for c in cards.values() if c and c[0]}
    lines = {w: row for w in {*words, *targets} if (row := mine(w)) and row[1] != shipped[fold(w)][1]}
    for word, card in cards.items():
        if word in lines:
            continue
        kind, text = shipped.get(fold(word), (None, None))
        if kind == "=":  # the app respells a folded link's base as the grids do
            base = spell.get(text, [text])[0]
            got = base, lines.get(base, shipped[text])[1]
        else:
            got = ("", text) if kind else None
        if got != card:
            lines[word] = ("=", card[0]) if card else ("-", "")
    path = args.out / "ru/yo-definitions.bin"
    with open(path, "wb") as out, gzip.GzipFile(filename="", mode="wb", fileobj=out, compresslevel=9, mtime=0) as stream:
        stream.write("".join(f"{w}\t{s}\t{t}\n" for w, (s, t) in sorted(lines.items())).encode())

    # The app's rule (Definitions.kt) on the written lines, for every word.
    written = packed(path)
    for word, card in cards.items():
        row = written.get(word) or shipped.get(fold(word))
        if row and row[0] == "=":
            base = row[1] if word in written else spell.get(row[1], [row[1]])[0]
            got = base, (written.get(base) or shipped.get(fold(base), ("", None)))[1]
        else:
            got = ("", row[1]) if row and row[1] else None
        assert got == card, f"{word}: the app would show {got}, not {card}"
    print(f"{path}: {len(written):,} lines, {path.stat().st_size:,} bytes; {len(cards):,} cards checked")


def write(path, rows, required, order, limit, link=None, cap=None):
    """The required lines, then as many of the others as fit, in the given order, then the links within `cap`."""
    rest = sorted(rows.keys() - required, key=order)

    def pack(count, extra={}):
        shown = {**rows, **extra}
        words = sorted((rows.keys() & required) | set(rest[:count]) | extra.keys())
        out = io.BytesIO()
        with gzip.GzipFile(filename="", mode="wb", fileobj=out, compresslevel=9, mtime=0) as stream:
            stream.write("".join(f"{w}\t{shown[w][0]}\t{shown[w][1]}\n" for w in words).encode())
        return len(words), out.getvalue()

    low, high = 0, len(rest)
    while low < high:
        middle = (low + high + 1) // 2
        low, high = (middle, high) if len(pack(middle)[1]) <= limit else (low, middle - 1)
    count, data = pack(low)
    assert len(data) <= limit, f"{path.name}: the required lines alone take {len(data):,} bytes"
    if link:
        links = link((rows.keys() & required) | set(rest[:low]))
        count, data = pack(low, links)
        assert len(data) <= cap, f"{path.name}: {len(data):,} bytes with {len(links):,} links"
    path.write_bytes(data)
    print(f"{path}: {count:,} lines, {len(data):,} bytes; {low:,} of {len(rest):,} bonus words")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name, help_text in (("en-simple", "Simple English Wiktionary JSONL"), ("en-wikt", "English Wiktionary JSONL"),
                            ("oewn", "Open English WordNet JSON zip"), ("ru", "Russian Wiktionary JSONL"),
                            ("lexicon", "design/russian/data/lexicon-hybrid.tsv"), ("ldnoobw-ru", "Russian LDNOOBW list")):
        parser.add_argument("--" + name, required=True, type=Path, help=help_text)
    parser.add_argument("--yo", required=True, type=Path, help="design/russian/data/yo-spellings.tsv")
    parser.add_argument("--inflections", type=Path, default=REPO / "tools/data/inflections.tsv")
    parser.add_argument("--out", type=Path, default=REPO / "app/src/main/assets")
    args = parser.parse_args()
    assert hashlib.sha256(args.yo.read_bytes()).hexdigest() == "1db87f800043222f60ea971de26891ebe9dc3bd41016f57e24f1fd87219814b3", args.yo
    args.data, args.answers = REPO / "tools/data", REPO / "design/russian/answers.tsv"

    # tools/data/reviewed.tsv is word<TAB>class; the Russian one is class<TAB>word.
    en_review, ru_review = {}, {}
    for word, kind, *_ in listed(args.data / "reviewed.tsv"):
        en_review.setdefault(kind, set()).add(word)
    for kind, word, *_ in listed(REPO / "design/russian/reviewed.tsv"):
        ru_review.setdefault(kind, set()).add(word.replace("ё", "е"))
    # The grid lists decide which words get no line and which are crude.
    grid = {name: {w.replace("ё", "е") for lang in ("en", "ru") for w, *_ in listed(args.data / f"grid/{name}-{lang}.txt")}
            for name in ("never", "crude", "chaos", "rare")}
    slurs = grid["never"] | en_review.get("slur", set()) | ru_review.get("slur", set())
    crude = grid["crude"] | grid["chaos"] | en_review["block"]
    args.rare, args.chaos = grid["rare"], grid["chaos"]
    # No text may contain an obscene word or a slur.
    terms = {t[0] for t in listed(args.data / "ldnoobw-en")} | en_review["block"] | {f for w in en_review["block"] for f in regular(w)}
    for entry in json.loads((args.data / "dsojevic-en.json").read_text(encoding="utf-8")):
        terms |= {p.replace("*", "") for p in entry["match"].split("|")}
    ru_terms = {t[0] for t in listed(args.ldnoobw_ru)} | ru_review["hidden"]
    blocked = Blocklist((terms - en_review.get("allow", set())) | (ru_terms - ru_review.get("allow", set())) | slurs
                        | {f for w in slurs if w.isascii() for f in regular(w)})

    overrides = {"en": {}, "ru": {}}
    for word, text in listed(HERE / "overrides.tsv"):
        assert tidy(text) == text and not blocked(text), word
        overrides["en" if word.isascii() else "ru"][word] = text
    write(args.out / "definitions.bin", *english(args, blocked, crude, slurs, overrides["en"]), 900_000)
    rows, required, order, link, meaning, source = russian(args, blocked, crude, slurs, overrides["ru"])
    write(args.out / "ru/definitions.bin", rows, required, order, 890_010, link, 2_000_000)
    yo_cards(args, blocked, crude, slurs, meaning, source)


assert tidy("a small thing.") == "A small thing" and tidy("x " * 100) is None

if __name__ == "__main__":
    main()
