# S2 data sources (downloaded 2026-11-29)

| File | Source | SHA-256 | Licence |
| --- | --- | --- | --- |
| `raw/scowl.tar.gz` → `raw/scowl-2020.12.07/` | https://downloads.sourceforge.net/wordlist/scowl-2020.12.07.tar.gz (SCOWL v1, `VERSION` = 2020.12.07) | `5587667caa20c4891390c2d42dbb4d5c4c3f41bee77af1457ece3ba23fb859cc` | Kevin Atkinson's permissive licence, `raw/scowl-2020.12.07/Copyright`: "Permission to use, copy, modify, distribute and sell these word lists … for any purpose is hereby granted without fee, provided that the above copyright notice appears in all copies…". Sizes ≤ 70 only are used; the UKACD notice in the same file applies to the 80+ levels. |
| `raw/enable/enable1.txt` | https://raw.githubusercontent.com/dolph/dictionary/master/enable1.txt (172,823 lines) | `3f16130220645692ed49c7134e24a18504c2ca55b3c012f7290e3e77c63b1a89` | Public domain. `raw/enable/README-enable2k.txt` line 105: "into the Public Domain. Anyone is free to use it or distribute it…" |
| `raw/ldnoobw/en` | https://raw.githubusercontent.com/LDNOOBW/List-of-Dirty-Naughty-Obscene-and-Otherwise-Bad-Words/master/en (403 lines) | `af851ecef1d5f212caba17339b12ac39cc2fef7d78c74876f67237644fcee8bd` | CC BY 4.0, `raw/ldnoobw/README.md` line 58. Modified: single tokens only, expanded with `-s -es -ed -ing`, hand allowlist in `proto/build_data.py`. |

SCOWL per-size files used: `final/english-words.{10,20,35,40,50,55,60,70}` and
`final/american-words.{same}`. Each file is incremental (a word sits only in its
lowest size), so a cap N is the union of all files with size ≤ N.

Derived files (built by `proto/build_data.py` and `proto/viable.py`):
`answers.tsv` (word, lowest SCOWL size), `bonus.txt`, `blocked.txt`,
`stats.txt`, `viable/<tier>_<wheel>.txt`.
