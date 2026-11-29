#!/usr/bin/env python3
"""Audit input, not shipped: fetch Wiktionary's English register categories
(archaic, obsolete, literary, poetic; whole terms and single senses) via the MediaWiki API and write
data/dl_wiktionary/labels.tsv (word, labels) for a-z words of 3-8 letters.
Wiktionary content is CC BY-SA; it is used only to shortlist words for the
human-reviewed `archaic` class in data/reviewed.tsv."""
import json, os, re, subprocess, time, urllib.parse
HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "data", "dl_wiktionary")
CATS = {"archaic": "English archaic terms", "obsolete": "English obsolete terms",
        "literary": "English literary terms", "poetic": "English poetic terms",
        "archaic-sense": "English terms with archaic senses", "obsolete-sense": "English terms with obsolete senses"}
API = "https://en.wiktionary.org/w/api.php"


def get(params):
    url = API + "?" + urllib.parse.urlencode(params)
    for _ in range(8):
        r = subprocess.run(["curl", "-sS", "--retry", "4", "--retry-all-errors", "-A", "wordlist-research/0.1", url],
                           capture_output=True, text=True)
        try:
            return json.loads(r.stdout)
        except ValueError:      # reset connections give empty or partial bodies
            time.sleep(2)
    raise RuntimeError(r.stderr)


labels = {}
for lab, cat in CATS.items():
    cont, n = {}, 0
    while True:
        d = get(dict(action="query", list="categorymembers", cmtitle="Category:" + cat, cmlimit=500,
                     cmnamespace=0, format="json", **cont))
        for m in d["query"]["categorymembers"]:
            n += 1
            if re.fullmatch(r"[a-z]{3,8}", m["title"]):
                labels.setdefault(m["title"], []).append(lab)
        if "continue" not in d:
            break
        cont = {"cmcontinue": d["continue"]["cmcontinue"]}
        time.sleep(0.5)
    print(cat, n, "members")
os.makedirs(OUT, exist_ok=True)
with open(os.path.join(OUT, "labels.tsv"), "w") as f:
    for w in sorted(labels):
        f.write(f"{w}\t{','.join(labels[w])}\n")
print(len(labels), "a-z words of 3-8 letters")
