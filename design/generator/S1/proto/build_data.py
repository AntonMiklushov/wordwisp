#!/usr/bin/env python3
"""Build the prototype word asset from downloaded sources.

usage: python3 -I build_data.py SCOWL_FINAL_DIR ENABLE_TXT LDNOOBW_EN OUT_DIR

Writes:
  OUT_DIR/answers.tsv  word<TAB>scowl_size   answer-eligible words, 3-8 letters
  OUT_DIR/bonus.txt    ENABLE words, 3-8 letters, minus the filter
  OUT_DIR/filter.txt   the normalized exclusion list actually applied
  OUT_DIR/build_stats.txt
"""
import os, re, sys

SIZES = [10, 20, 35, 40, 50, 55, 60, 70]
WORD = re.compile(r"[a-z]{3,8}")


def main(scowl, enable_path, bad_path, out):
    enable = sorted({w for w in open(enable_path, encoding="ascii").read().split() if WORD.fullmatch(w)})
    enable_set = set(enable)
    raw_bad = [l.strip().lower() for l in open(bad_path, encoding="utf-8") if l.strip()]
    bad = set()
    for b in raw_bad:
        if WORD.fullmatch(b):
            # Exact entry plus plural forms; LDNOOBW lists mostly base forms. Wider
            # suffixes (er, ed, y) were tried and hit BUTTER, COCKED, BUSTY.
            bad.add(b)
            # "es" only after sibilants, else SPIC -> SPICES, BUTT -> BUTTES.
            bad.add(b + ("es" if b.endswith(("s", "x", "z", "ch", "sh")) else "s"))
    first_size = {}
    stats = []
    for s in SIZES:
        n_file = 0
        for kind in ("english-words", "american-words"):
            p = os.path.join(scowl, f"{kind}.{s}")
            for w in open(p, encoding="latin-1").read().split("\n"):
                if WORD.fullmatch(w):
                    n_file += 1
                    first_size.setdefault(w, s)
        stats.append((s, n_file))
    answers = sorted((w, s) for w, s in first_size.items() if w in enable_set and w not in bad)
    dropped_bad = sorted(w for w in first_size if w in bad)
    dropped_noenable = sorted(w for w in first_size if w not in enable_set)
    os.makedirs(out, exist_ok=True)
    with open(os.path.join(out, "answers.tsv"), "w") as f:
        for w, s in answers:
            f.write(f"{w}\t{s}\n")
    with open(os.path.join(out, "bonus.txt"), "w") as f:
        for w in enable:
            if w not in bad:
                f.write(w + "\n")
    with open(os.path.join(out, "filter.txt"), "w") as f:
        f.write("\n".join(sorted(bad)) + "\n")
    with open(os.path.join(out, "build_stats.txt"), "w") as f:
        f.write("size\tnew_3to8_in_file\tcumulative_answers\n")
        for s, n in stats:
            f.write(f"{s}\t{n}\t{sum(1 for _, t in answers if t <= s)}\n")
        f.write(f"enable_3to8\t{len(enable)}\n")
        f.write(f"bonus_after_filter\t{sum(1 for w in enable if w not in bad)}\n")
        f.write(f"filter_entries\t{len(bad)} (from {len(raw_bad)} raw lines)\n")
        f.write(f"scowl_dropped_by_filter\t{len(dropped_bad)}\t{' '.join(dropped_bad)}\n")
        f.write(f"scowl_dropped_not_in_enable\t{len(dropped_noenable)}\t{' '.join(dropped_noenable[:60])}\n")
    print(open(os.path.join(out, "build_stats.txt")).read())


if __name__ == "__main__":
    main(*sys.argv[1:5])
