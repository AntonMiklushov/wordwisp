# Russian word data and tier prototype

## Sources and licence

| Input | Version and SHA-256 | Licence |
| --- | --- | --- |
| [OpenCorpora dictionary, compiled mirror](https://files.pythonhosted.org/packages/3a/79/bea0021eeb7eeefde22ef9e96badf174068a2dd20264b9a378f2be1cdd9e/pymorphy2_dicts_ru-2.4.417127.4579844-py2.py3-none-any.whl) | OpenCorpora 0.92 revision 417127, compiled 2020-10-11 as pymorphy2-dicts-ru 2.4.417127.4579844. `9a322a6ee78fd4a5dceead0545c24b9a91687ad5df95cbac1b36f6c36cbb498a` | OpenCorpora contributors, [CC BY-SA 3.0](https://creativecommons.org/licenses/by-sa/3.0/). Package code MIT. |
| [Google Books Russian 1-grams, shard 0](https://storage.googleapis.com/books/ngrams/books/20200217/rus/1-00000-of-00002.gz) | 20200217, 840,316,801 bytes. `2cf713c61444ec1a26b7aa6998bcb03832dd41e32014ce8f23ab9fe1144b8349`. | Google Inc., [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/). |
| [Google Books Russian 1-grams, shard 1](https://storage.googleapis.com/books/ngrams/books/20200217/rus/1-00001-of-00002.gz) | 20200217, 1,441,632,930 bytes. `966d2f3379d1c72ba5355046b1462cba0a697d5de79721e7e83ce872a6591573`. | Google Inc., [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/). |
| [LDNOOBW Russian](https://raw.githubusercontent.com/LDNOOBW/List-of-Dirty-Naughty-Obscene-and-Otherwise-Bad-Words/9a0c3d25120275e97e6974a8abb86caf3fb5fbd1/ru) | 2020-01-01, commit `9a0c3d25120275e97e6974a8abb86caf3fb5fbd1`. `2598adabd2b761733d72a68d8ee4fcc1d2c38f2f85b6ff489985c6ce1d93bf75` | LDNOOBW list contributors, [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). |
| [Wordwisp review](reviewed.tsv) | 0.7.3. `c64ef8b2b79929dc2b5c1123133add34cf65f724b07973b778b299c48ec7a9a2` | Wordwisp contributors, CC BY-SA 4.0. |
| [Wordwisp answer review](answer-review.tsv) | F43, 2026-12-01. `e313549f4d4ad736899c5f0c9cadab6facd6a42c1752873be9a2be2d4cd97495` | Wordwisp contributors, CC BY-SA 4.0. |
| [DAWG-Python reader](https://files.pythonhosted.org/packages/6a/84/ff1ce2071d4c650ec85745766c0047ccc3b5036f1d03559fd46bb38b5eeb/DAWG_Python-0.7.2-py2.py3-none-any.whl) | 0.7.2. `4941d5df081b8d6fcb4597e073a9f60d5c1ccc9d17cd733e8744d7ecfec94ef3` | Mikhail Korobov and contributors, MIT. |
| [Russian Wiktionary via Kaikki](https://kaikki.org/ruwiktionary/rawdata.html) | 2026-11-01 dump, extraction 2026-11-02, Wiktextract `19f9a30` and wikitextprocessor `6f96ddf`. [Raw gzip](https://kaikki.org/ruwiktionary/raw-wiktextract-data.jsonl.gz), 285,783,049 bytes, SHA-256 `98bebfb8013064d23bc6f0981b64cd097f64e098c9e434ebb97684c9606cc2da`. | Russian Wiktionary contributors, [CC BY-SA 4.0](https://foundation.wikimedia.org/wiki/Policy:Terms_of_Use#7._Licensing_of_Content). Entry histories are under [Russian Wiktionary](https://ru.wiktionary.org/wiki/). |
| [FrequencyWords Russian surface counts](https://raw.githubusercontent.com/hermitdave/FrequencyWords/525f9b560de45753a5ea01069454e72e9aa541c6/content/2018/ru/ru_full.txt) | OpenSubtitles 2018, pinned 2022-02-07 at revision `525f9b560de45753a5ea01069454e72e9aa541c6`, 28,999,417 bytes, SHA-256 `32dfd94138aea2667ec455dcc8512029e39bd4b8ea70b09410d569b69d511a30`. | Hermit Dave, [CC BY-SA 4.0 for the count data](https://github.com/hermitdave/FrequencyWords#license). Uses derived counts only. |
| [OpenRussian noun export](https://raw.githubusercontent.com/Badestrand/russian-dictionary/50e210c4803237779cb562bc1abcea529066031c/nouns.csv) | 2021-08-09, revision `50e210c4803237779cb562bc1abcea529066031c`, 8,378,501 bytes, SHA-256 `c388f9e6dde51932832be8d7e9afdbe9f0acee72fcf70677f0fe25ea61293c84`. | OpenRussian contributors, [CC BY-SA 4.0](https://github.com/Badestrand/russian-dictionary/blob/50e210c4803237779cb562bc1abcea529066031c/LICENSE). Uses parts of speech and translation presence. |

The direct [OpenCorpora XML export](https://opencorpora.org/files/export/dict/dict.opcorpora.xml.bz2) returned HTTP 404 on 2026-11-30. The mirror's embedded metadata identifies its source revision and its notice identifies the licence. Google lists both shards in the [official 1-gram index](https://storage.googleapis.com/books/ngrams/books/20200217/rus/rus-1-ngrams_exports.html), which also gives the CC BY 3.0 notice. Combined transfer is 2,281,949,731 bytes (2.13 GiB). The script validates the published shard size and MD5 as well as the pinned SHA-256 of each compressed stream.

The adapted answer list, bonus lexicon and combined derived data are [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/). This uses the later same-elements licence allowed for adaptations by [CC BY-SA 3.0 §4(b)](https://creativecommons.org/licenses/by-sa/3.0/legalcode.en), with the attribution and source links above for the CC BY inputs. The Python code is GPL-3.0 alongside the data. The DAWG reader is a build-time MIT dependency.

The F25 build reads [wiktionary.tsv.gz](wiktionary.tsv.gz), the pinned
CC BY-SA 4.0 projection made by `quality.py`. It contains folded headwords
and evidence flags for usage, noun status and inflection collisions.
The 2026-11-02 projection has compressed SHA-256
`0e8344571ddd41b0fca9df47b36dc630086c947594b7b115b1dc8aa1c9b7d32e` and uncompressed SHA-256
`27dddf3c07d8dd4100774b59142957540c54976a09978ad38d6ebde47d6c09ac`.
The subtitle and OpenRussian inputs are fetched with their pinned hashes.
Google Books frequencies still determine grid ranks.

The [hybrid tier report](hybrid.md) records the director's tier selection,
measured results and Kotlin handoff.

The [F25 quality report](F25-quality.md) describes the revised policy,
placement audit and integration steps. The earlier vocabulary and pool
measurements below use their original inputs and tier tables.

## Build and policy

Run these commands from the repository root with Python 3.10 or newer.

```sh
python3 -B design/russian/fetch.py
sh ./gradlew :tools:run
```

The fetch validates the small source files and, if the validated cache is
missing, streams the two pinned Google Books shards. The build writes `data/surface-counts.tsv.gz` as a smaller cache of dictionary-matched counts. With that cache present, remove the two shard aggregates to reclaim disk space. To rebuild with an expanded dictionary or changed rejection policy, stream both shards again. Data files and benchmark caches are ignored by Git.

Run the fetch again after editing `reviewed.tsv`. An extra `bonus` spelling
such as `огр` goes into the bonus index without changing noun ranks or
certified roots. The device generates Dailies from those roots.

- Normalize case and fold Ё to Е before lookup and deduplication. Proper
  names and abbreviations do not supply accepted forms, but matching
  spellings count as competing readings for frequency attribution. Typos
  and distortions do not supply evidence.
- Grid answers require a nominative singular noun analysis. The
  [answer review](answer-review.tsv) keeps marked slang, criminal argot,
  regional or archaic readings, rare units and name-like readings as
  bonus words. Sensitive entries with the `SB` flag are also indexed
  in the asset with the bonus flag only. The review follows the [English audit](../gameplay/F20-word-review.md).
  The sources include [Gramota on archaic readings](https://gramota.ru/biblioteka/spravochniki/russkij-yazyk-kratkij-teoreticheskij-kurs-dlya-shkolnikov/staroslavyanizmy)
  and the [BIPM table of CGS units](https://www.bipm.org/documents/20126/41483022/si_brochure_8.pdf/632d85cd-cd9f-cfae-21d2-9ffcfc2bb198).
- Sum untagged Google Books match counts for 1950–2019. Attribute
  ambiguous spellings to their noun readings using oblique forms,
  subtitle frequency and dictionary evidence. Strongly supported
  indeclinable and substantivized readings can use split headword counts.
  Short nouns need stronger corpus evidence and OpenRussian coverage.
  The [F25 report](F25-quality.md#eligibility-and-ranking) details both filters.
- Combine single-word LDNOOBW entries, [exact reviews](reviewed.tsv) and
  the [surface and lemma root filter](build.py#L24). Profane forms are
  tagged `H` in the TSV; since 0.7.0 the game lists them as bonus words
  like any other and keeps them out of grids. The explicit
  overlap allow list protects innocent words such as ебонит, ссуда,
  опоссум, педикюр and страховать forms. Exact slur spellings and their
  inflections are accepted as hidden forms, with unranked counts where
  the pinned cache lacked them.
- The build writes `data/lexicon-hybrid.tsv` for both ports.
  `data/lexicon.tsv` remains the primary-only projection for analysis.
  `data/answers.tsv` lists the packed rank, using the strict rank for
  shared nouns and the primary rank for primary-only nouns. Its committed
  copy is `answers.tsv`. `data/bonus.tsv` lists forms and their hidden/listed status.

## Game assets

Easy, Medium, Hard, Custom and Bloom use strict noun ranks. Expert
uses primary ranks. The hybrid TSV encodes the primary rank as a delta
from the strict rank, or uses marker 127 with a primary-only rank.
The [hybrid tier table](hybrid.md) gives the caps and measured pools.
The hybrid TSV has SHA-256
`dd12ed8f9e709b1b62ffbae51c0426cfbc88a9cf64d0cde26a3227bec10280c2`.
The answer snapshot has SHA-256
`c4bfe239637153541a58f3f045709329fbf3db5cf771485ba09055927b1dac15`.

## Ё spellings

The optional ё dictionary keeps the words, ranks and flags above and changes
only spellings. [yo.py](yo.py), run by `fetch.py`, reads the OpenCorpora
dictionary again without folding and writes `data/yo-spellings.tsv`, one line
per folded word whose spelling changes: the folded word, its grid spelling,
then the other spellings, which are bonus words. Where two noun lemmas share a
folded word, [yo-homographs.tsv](yo-homographs.tsv) names the grid spelling.
It uses no new input, only the pinned files and the CC BY-SA data above. The
input `data/lexicon-hybrid.tsv` must have the SHA-256 above; the output has
`1db87f800043222f60ea971de26891ebe9dc3bd41016f57e24f1fd87219814b3`.

```sh
python3 -I design/russian/yo.py
```

`app/src/main/assets/ru/yo.bin` marks which forms of `ru/lexicon.bin` are
spelled with ё, and `ru/yo-certified.bin` holds the certificates for that
dictionary.

The Python and Kotlin ports use v5 effort ordering, full obvious-word
coverage for onboarding, and Daily wheels spaced by at least 60 days
across tiers. From 0.7.0 no second implementation reproduces levels,
certification, Custom fills or Bloom stages: those golden files are Kotlin
regression pins ([command](../generator/FINAL.md#from-070-engine-regression-pins)).

The three files under `app/src/main/assets/ru/` carry the noun table,
certificates, and definitions. The lexicon also carries
the sorted 3–8-letter bonus forms, front-coded in blocks of 32 with a
restart offset per block. Russian
Custom share codes keep the same dictionary version when only bonus forms change.

`:tools` applies the owner's lists in `tools/data/grid/` on top of
`lexicon-hybrid.tsv`, and keeps the words in `sensitive-ru.txt` (the
`sensitive` class of the answer review) bonus-only even if the local TSV predates it,
and takes the answers in `obscure-ru.txt` (later review rows) off the grids.

## Historical measurement

The copy of `design/generator/final-proto/` is pinned to `f04634d72754457282d69e8ef89bb9a33912bccf`. The Russian copy changes the lexicon path, wheel table and R1 coverage, and applies the owner's optional-loop decision from FINAL §19. No change to the placement rules, other layout gates or operation budgets. The benchmark certifies one full-word root per letter multiset. Ъ is excluded from wheels, with at most one each of Ь, Ы and Й, as in R9. The benchmark feeds an injective ASCII encoding of each board to the original layout oracle. It checks R1 coverage on all levels and performs the pinned bonus full scan on the first 50 delivered levels per tier.

R1 uses the English cutoffs in the Russian cross-POS rank universe, ≤5k for lengths 3–4 and ≤12k for 5+. All eligible obvious 5+ answers and at least two thirds of all eligible obvious answers must be placed. P@n, b50 and miss5k use the PROPOSAL model with all listed forms. E skips auto-found words and scores the rank depth of the rarest required word at each chosen length. The diagnostic surface-frequency order uses the same grids, word sets and formulas with directly observed form counts. The benchmark orders certified roots by lemma-order probe E and uses the copied generator's Endless fallback. These measurements predate the v5 port and its Russian golden fixtures.

## Historical dictionary results after F24

54,402 ranked answer nouns and 2,608,577 spellings,
including 1,055 hidden forms (638 at lengths 3–8).
The automated evidence check withdrew 2,126 of
2,835 ambiguous noun readings. The manual review
records 120 exclusions and
64 everyday readings eligible for split oblique counts.
The [root overlap allow list](build.py#L25) records the innocent stems
checked against the corpus. Ranks up to 20,000 have
40.97% vowels.

| Length | 3 | 4 | 5 | 6 | 7 | 8 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Ranked nouns | 444 | 1,613 | 3,542 | 5,241 | 6,714 | 7,255 |
| Wheel-eligible multisets before tier caps | 386 | 1,403 | 3,120 | 4,909 | 6,397 | 7,050 |

| Generated file | SHA-256 |
| --- | --- |
| `data/answers.tsv` | `fe0f882d9cd56be41571424013423102a9fcd919b76ce4a9a6eafd32fad9f26c` |
| `data/bonus.tsv` | `4cca740a1b60fba88b0d40fb83981b9579dc4891c176a4dc4526aaf7d033a706` |
| `data/lexicon.tsv` | `976125c1aab32ef7568ab423181aef44288ed8b67b42fc26ae71986a9f695da8` |
| `data/surface-counts.tsv.gz` | `8b8dca740edab62e537e8b727ded9547d5f3ed868cc0e7ea3ae75f4c9097458e` |

## Historical tier results before F24

The initial screen used every 16th rank-sorted candidate from the first
shard to compare the unmodified English caps with Russian wheel lengths.
It motivated mixed-length Easy and Medium wheels and wider root caps for
the three higher tiers. The measured table below uses both shards and
tests every candidate. Each tier keeps the English effective word-count
range, box, variety gates and placement budget. Candidate roots use the
committed prototype's richness test of at least the minimum effective
word count in spellable distinct answer multisets.

| Tier | Wheel | Root / grid cap | Effective words | Candidates / pool | Delivered | R1 mean | E med / p90 | P@n | b50 med / p90 | miss5k = 0 | P(phase 3 > phase 1) |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Easy | 5–6 | 12k / 12k | 4–7 | 854 / 665 | 500/500 | 93.9% | 12 / 23 | 0.270 | 6 / 14 | 91.4% | 0.941 |
| Medium | 6 | 18k / 20k | 6–9 | 704 / 525 | 500/500 | 94.3% | 20 / 36 | 0.247 | 9 / 20 | 91.0% | 0.934 |
| Hard | 7–8 | 18k / 25k | 8–11 | 1,748 / 740 | 500/500 | 87.3% | 38.5 / 69 | 0.191 | 20 / 42 | 73.4% | 0.958 |
| Expert | 8 | 40k / 40k | 10–14 | 1,610 / 650 | 500/500 | 92.0% | 60 / 105 | 0.182 | 27 / 58 | 60.8% | 0.961 |

All four tiers delivered 500 distinct wheels with zero layout or bonus
oracle errors and zero missing obvious 5+ nouns. Every level met the
two-thirds R1 floor. All four hit the pool, miss5k and ramp targets.
All four missed the English E, P@n and b50 targets. Expert still clears
Hard by more than two E points.

With observed surface frequencies the same boards give E median / p90
of 10 / 18, 17 / 27, 30 / 53 and 43 / 76. P@n rises to .370, .344, .284
and .278 and b50 falls to 4 / 9, 6 / 13, 13 / 25 and 15 / 32. All
four tiers still miss the English targets. A player who understands
the noun rule may trace in a different order from either model.

- Easy has 213 five-letter and 452 six-letter certified wheels. Hard
  has 444 seven-letter and 296 eight-letter wheels.
- Medium with six and seven letters had 1,200 certified wheels and
  E 23.5 / 43. Six letters alone lower effort to 20 / 36 and keep 525
  wheels, leaving a 25-wheel margin over target.
- Expert at a 30k root cap had 475 wheels and E 59 / 98. Raising the
  root cap to 40k while keeping the grid cap at 40k gave 650 wheels
  and E 60 / 105. The R1 caps and the dense layout gates are identical.

Full tier and alternative results, including candidates and certified
letter counts, are in [measurements.json](measurements.json). To
reproduce the alternatives, change just Medium's wheel range to 6–7 or
Expert's root cap to 30,000 in the copied table and rerun that tier.

The retained-count rebuild reproduced the answer list, bonus set,
prototype lexicon and stats byte for byte. Independent 2,000-level
replays matched every saved tier digest under `PYTHONHASHSEED=7`
with reversed job order and `PYTHONHASHSEED=99` with forward order.

Open questions for the port are native-reader effort calibration,
further register and offensive-vocabulary review, and bonus dictionary
packing. The 3–8-letter projection has 446,219 entries, requiring
19 bits for a dense word ID. Russian Daily, Bloom, Custom Grid, and
device playtesting were outside these runs.

## Follow-up recommendation

Keep the measured tier parameters above for the Russian port. The noun-first
player puts dictionary-approved nominative singular nouns first in lemma-rank
order, including eligible off-grid nouns. Then it tries other forms. Effort
still counts per slot length and skips auto-found words. This replay uses the
same 500 distinct certified boards per tier. Every digest matched the
previous run. Layout and R1 checks passed on all levels, and bonus
oracles passed on the first 50 per tier.

| Tier | All-form lemma E med / p90 | Surface E med / p90 | Noun-first E med / p90 | Listed bonus median | Top-5k bonus exists | Top-5k bonus is first by surface | Top-5k bonus is first by noun rule |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Easy | 12 / 23 | 10 / 18 | 5 / 8 | 28.5 | 86.2% | 70.0% | 7.2% |
| Medium | 20 / 36 | 17 / 27 | 8 / 12 | 40 | 90.0% | 72.8% | 6.8% |
| Hard | 38.5 / 69 | 30 / 53 | 12 / 18 | 90 | 98.2% | 87.6% | 14.2% |
| Expert | 60 / 105 | 43 / 76 | 17 / 26 | 139.5 | 99.4% | 96.6% | 9.4% |

The top 5,000 are ranked by corpus surface count across all attested
dictionary spellings, with alphabetical ties. Only listed bonuses outside
the grid qualify. The surface-first proxy picks the most frequent listed
traceable form of length 3 or more, excluding auto-found grid words. The noun-first
proxy also uses the visible slot-length floor and orders nouns by lemma
rank. These are model predictions for the first trace, pending observation
with Russian players. Expert's listed bonus count and surface-first proxy
include 3-letter bonuses.

Noun-first P@n is .848 / .773 / .692 / .674 and b50 median / p90 is
0 / 1, 0 / 2, 1 / 4 and 2 / 5. Both meet the English targets in every
tier. Noun-first E separates all four tiers and has lower medians than the
English bands. Use the measured Russian values as the initial calibration
baseline. The frequent surface-first misses give a reason to teach the
noun rule before the first trace. The measurement keeps existing root
order and generation gates.

### Historical bonus asset sizing

Sizes in bytes use raw DEFLATE at level 9 with zlib 1.3.1. The text
baseline stores spelling and a listed/hidden flag in UTF-8. The front-coded
binary stores the same information with one byte per folded letter and a
restart every 32 records. The inflated binary sizes include the header and
restart offset table. Both formats omit the separate noun rank table and
any APK entry overhead.

| Scope | Forms | Deflated UTF-8 | Deflated front-coded | Inflated front-coded | Restart comparisons max | Decoded records p95 hit / miss |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| All forms | 2,608,451 | 7,808,506 | 2,072,569 | 10,379,286 | 17 | 31 / 32 |
| Lengths 3–8 | 446,219 | 1,258,398 | 362,056 | 1,625,639 | 14 | 31 / 32 |
| Spellable from the 2,121 distinct certified wheels | 38,157 | 106,167 | 56,114 | 139,372 | 11 | 31 / 32 |

Use the front-coded 3–8 asset. Inflate it once and read the restart keys
at load. A lookup binary-searches those keys and decodes at most 32 records
from one block. The 3–8 sample used 4,094 known hits and 4,094 verified
near misses. Median scan lengths were 16.5 and 18 records. A sorted text
asset would require an index or a full parse to support repeated lookups.
Certified-wheel pruning would remove 408,062 length-eligible forms and
would tie acceptance to the current pool. Length-only filtering preserves
acceptance for other wheels, including Bloom and Custom Grid. Android load
and lookup latency and bonus enumeration time remain unmeasured.

Run the follow-up from the repository root with the built inputs and
certificates in place.

```sh
python3 -B design/russian/measure.py --replay --workers 12
python3 -B design/russian/bonus_asset.py
```

The structured outputs are [rule-aware.json](rule-aware.json) and
[bonus-assets.json](bonus-assets.json). The asset study round-trips every
spelling and flag, checks the length-limited projection against the
prototype lexicon, and checks sampled lookup hits and misses.
