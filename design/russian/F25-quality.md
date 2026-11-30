# Russian answer quality after F25

## Eligibility and ranking

The build keeps OpenCorpora nominative singular noun morphology and requires
a Russian Wiktionary noun sense with usable register. The Kaikki projection
checks structured tags, categories, usage abbreviations at the start of
glosses, and common labels embedded in definitions. Abbreviations, form-of
entries, obsolete forms, regionalisms, slurs and vulgar noun senses cannot
supply this evidence. The projection excludes capitalized headwords.
The first usable part of speech in export order is a dictionary cue.
Export order alone does not establish which reading people use most.

Folded subtitle counts provide a second cue. The build divides counts
among distinct OpenCorpora readings, discounts matches to proper names,
and tracks oblique forms with no competing analysis. A non-noun reading
listed first needs exclusive oblique evidence, with an exception for a
Wiktionary noun explicitly tagged as adjectival in declension. Short nouns
also need OpenRussian noun editorial coverage and stronger subtitle
evidence. Secondary-only neutral meanings need a higher exact-form count.
The short-noun thresholds protect the 3- and 4-letter slots that recur
across many wheels. Source provenance and hashes are in [README.md](README.md).

The Google Books ranking uses the resulting evidence to qualify when a
split headword count can support an indeclinable or substantivized noun.
Other homographs use oblique counts. Common-word readings shared with
proper names get a reduced count. The reviewed forest and ore senses of
«бор» and «руда» may use split oblique counts. The build restores «кафе»,
«ванная», «выходной», «руда», «флора» and «бор». The narrow root-filter
change preserves «ссунул» and «ссасывай». «Хер» is hidden, and «хачапури»
and «дауншифт» are reviewed listed bonuses. The published lexical
pipeline includes those two loanwords as individual spellings.

## Evaluation design

Base commit `49451a7` reproduced 819 placements and 73 F25-marked
placements, or 8.9%. Its unchanged F25 suite failed all six tests.

The judged list contains 52 negative and 40 everyday spellings. Within
each class, sort by SHA-256 of UTF-8 `f25-holdout-v1:<word>` and reserve
the second half. Exclude the explicitly requested regressions («кафе»,
«ванная», «выходной», «руда», «флора», «бор», «хер») from the holdout
denominator. This leaves 25 negative and 15 positive test spellings.
The development work used the training partition and preliminary
placement samples. The holdout precision is the fraction of accepted
test spellings that were judged everyday. This deliberately enriched
set estimates classifier discrimination on the marked cases.
It cannot estimate the naturalness rate of randomly drawn placements.

The confirmation sample takes 75 placements per tier from Endless
indices 20–499. Within each tier, order the placement rows by SHA-256
of `f25-confirmation-300<TAB><row>` and take the first 75. Row fields
are uppercase tier, zero-based index, shuffled wheel, zero-based
placement, and word, separated by tabs. It includes fully crossed
placements and repeated spellings on different boards. The sheet
records the model's unaided lexical judgment. A borderline grade
denotes a recognizable term that may be unfamiliar as a puzzle answer.
A native review is still needed.

## Results

The [holdout sheet](F25-holdout.tsv) records membership in the base and
revised answer tables. Precision rose from 15/40 (37.5%) to 15/19
(78.9%). All 15 everyday test words were retained and 21 of 25 marked
words were removed. Four remain answer-eligible. The F25 placement
oracle independently found zero marked hits in its generated grids.

The [confirmation sheet](F25-sample.tsv) contains all 300 placements.
I marked 11 as bad (3.7%) and seven as borderline. Medium had three bad
placements and Expert had eight. This misses the 2% target. The base
9% came from a different sample judged by a native reviewer.

| Tier | Wheel | Root / grid cap | Effective words | Base / revised certified pool | Delivered / distinct | Mean R1 | Noun-first E median/p90 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Easy | 5–6 | 17k / 17k | 4–7 | 500 / 640 | 500 / 500 | 95.8% | 5 / 8 |
| Medium | 6 | 40k / 40k | 6–9 | 420 / 580 | 500 / 500 | 94.8% | 7 / 11 |
| Hard | 7–8 | 32k / 40k | 8–11 | 640 / 520 | 500 / 500 | 87.7% | 11 / 15 |
| Expert | 8 | 85k / 85k | 10–14 | 555 / 255 | 500 / 255 | 91.2% | 14 / 19 |

All 2,000 Endless levels met both R1 coverage gates, including complete
coverage on the first ten levels of each tier. Production tools built
and verified all 3,650 Russian Dailies. The revised build produced
17,235 ranked answer words, of which 10,602 pack into the runtime length
range. The lexicon includes 926 hidden forms.

The [strict sample](F25-sample-strict.tsv) used the same sampling rule
with the salt `f25-translation-300`. That variation extended the
OpenRussian English-translation check to all lengths, except for
reviewed readings or longer words with at least 600 subtitle counts
attributed to their noun readings. The long-noun floors rose from 5/15
to 20/50 for neutral and specialist senses respectively. I marked
0/300 as clearly bad and seven as borderline. Holdout precision was
15/18 (83.3%). The pool and difficulty measurements below explain why
the current build uses the broader policy.

| Tier | Strict pool | Delivered / distinct | Mean R1 | Noun-first E median/p90 |
| --- | --- | --- | --- | --- |
| Easy | 620 | 500 / 500 | 95.9% | 5 / 8 |
| Medium | 495 | 500 / 495 | 95.0% | 7 / 11 |
| Hard | 450 | 500 / 450 | 87.7% | 11 / 15 |
| Expert | 140 | 500 / 140 | 91.0% | 14 / 20 |

The stricter filter also passed F25 and F24. Expert falls below the
existing 200-distinct-wheel test threshold with this policy. Both
variations expose a quality and density trade-off in Expert. The wider
caps deliver more wheels and leave some specialist entries in play.

## W2 integration

`tools/src/main/kotlin/com/miklushov/wordwisp/tools/RussianWords.kt`
needs zero code changes. The isolated build used its current
`buildRussianLexicon(data)` with the same sorted five-column TSV and
`AB`, `B` and `H` flags. The existing packer computes growable flags
from the new answer set.

To reproduce the main measured configuration, set the Russian-only
grid and root caps in `Generator.kt` to the table values. Then run
`python3 -B design/russian/fetch.py` and regenerate the Russian
certificates and authorized pre-release Daily archive with
`sh ./gradlew :tools:run --args=--regenerate-ru-dailies`. Refresh the
Russian answer snapshot and golden assets together with the dictionary
version used for Russian shares. Include the added source attributions in
the distribution notices. The 2% aggregate quality target and the 500-wheel target for
Expert remain open. This configuration is a candidate for integration testing.

The isolated run is under `/home/admin/toolchain/tmp/ru-f25.Y5D89agm`.
`python3 -B design/russian/build.py --data-dir <run>/confirmation`
exited 0. The output SHA-256 is
`652412a49be300b85227c70814ebbc1ba1fdf58e8f41aa60812c7a908fcb8d0a`
for `answers.tsv` and
`2431cba85b4f9f6cbc2f1d91130b52c7655651c0bb4269bc5b7cb612003cfe59`
for `lexicon.tsv`. The standalone Kotlin compiler, production asset
builder invoked from the probe, 500-level probe and JUnitCore
`F25Test F24Test` each exited 0 using `<run>/medium/assets`.
JUnit reported `OK (8 tests)` and the F25 source hash matched the base.
The Gradle build and Android playtests were not run.
