# S1 data

Downloaded 2026-11-29. Each source sits in its own `dl_*` directory with its
licence text. `built/` is produced by `proto/build_data.py`.

| Source | File | sha256 | Licence |
|---|---|---|---|
| SCOWL 2020.12.07 | `dl_scowl/scowl-2020.12.07.tar.gz`, from sourceforge.net/projects/wordlist/files/SCOWL/2020.12.07/ | `5587667caa20c4891390c2d42dbb4d5c4c3f41bee77af1457ece3ba23fb859cc` | Kevin Atkinson's permissive licence (`scowl-2020.12.07/Copyright`). It requires the copyright and permission notice in copies and in supporting documentation. |
| ENABLE | `dl_enable/enable1.txt`, from the dolph/dictionary mirror on GitHub | `3f16130220645692ed49c7134e24a18504c2ca55b3c012f7290e3e77c63b1a89` | Public domain (`README-enable2k.txt`). Credit is requested. |
| LDNOOBW English | `dl_ldnoobw/en`, from the LDNOOBW repo, master branch | `af851ecef1d5f212caba17339b12ac39cc2fef7d78c74876f67237644fcee8bd` | CC BY 4.0 (`README.md`). Credit and a note of the changes are required. |

## SCOWL notes

- The per-size files `final/english-words.NN` and `american-words.NN` exist for
  NN = 10, 20, 35, 40, 50, 55, 60, 70, 80 and 95.
- The files are incremental. Each one holds only the words new at that size.
- The current en-wl GitHub release (`rel-2026.02.25`) ships only aspell and
  hunspell builds.
- Three symlinks under `speller/` failed to extract. They are not used.

## Changes made (as CC BY 4.0 asks)

- Each LDNOOBW entry is applied together with its plural: `+es` after s, x, z,
  ch or sh, else `+s`.
- An earlier attempt with the suffixes er, ed, ing and y removed innocent words
  (BUTTER, COCKED, SPICES), so it was dropped.
- 167 SCOWL answer words are removed. Some are innocent (escort, eunuch,
  snatch). Coverage of other inflections is unverified.

## Built asset (`built/`)

| File | Content | Size |
|---|---|---|
| `answers.tsv` | word and first SCOWL size, 3–8 letters, in ENABLE, not filtered | 51,847 words, 552,161 bytes |
| `bonus.txt` | ENABLE 3–8 letters minus the filter | 80,100 words, 621,311 bytes |
| `roots_easy_4.txt` | build-time root table for Easy with 4-letter wheels | 8 roots |
| `build_stats.txt` | counts by size and filter details | — |

The asset sizes are as built. A compact Kotlin asset, for example a trie or
packed sorted words with the size in a few bits, would be smaller. That size is
not measured.
