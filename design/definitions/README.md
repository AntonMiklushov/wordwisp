# Word definitions

`app/src/main/assets/definitions.bin` (English) and `app/src/main/assets/ru/definitions.bin` (Russian) hold the
short definitions of solved words: gzip text, not named `.gz` because the Android packer treats that name specially.
Lines are `word<TAB>source<TAB>text`, sorted by
word: `S` Simple English Wiktionary, `O` Open English WordNet, `E` English Wiktionary, `R` Russian Wiktionary. A line
`form<TAB>=<TAB>base` is a link: show the base with its text. `W` marks a text written
for Wordwisp: it comes from `overrides.tsv` (also when a form line quotes it) and not from any source. `W` texts are
licensed GPL-3.0 like the app.

## Rebuild

    python3 -B design/definitions/build.py \
      --en-simple simple.jsonl[.gz] --en-wikt english.jsonl[.gz] --oewn english-wordnet-2025-json.zip \
      --ru russian.jsonl[.gz] --lexicon design/russian/data/lexicon-hybrid.tsv --ldnoobw-ru design/russian/data/ldnoobw-ru \
      --yo design/russian/data/yo-spellings.tsv

It also reads `tools/data/` (ENABLE, SCOWL, reviewed words, the `grid/` lists that decide which words get no line and
which are crude, text filters, `inflections.tsv`) and
`design/russian/{answers,reviewed}.tsv`. The same inputs give the same bytes. The two Russian files under
`design/russian/data/` are made by `design/russian/` (see its README). The dumps may be the public ones or the slim
extracts below (entries of words of letters a-z, or of Russian-language entries, with only the sense fields).

## «ё»

With ё on, `ru/definitions.bin` alone would show the card of a word's folded key (нёбо would read as небо).
`app/src/main/assets/ru/yo-definitions.bin` holds only the lines where that card is wrong, in the same format (`-` is
no card). The build also reads the engine's `ru/lexicon.bin` (the accepted and the grid words). The true card of a word:

1. A slur has none.
2. Its own text, only if the folded file has a text (not a link) for its key. The first of: the text `yo.tsv` gives;
   the folded text, if it was written about this spelling (`R`: the headword it came from; `W`: the only ё-on word of
   the key); the folded text, if `yo.tsv` says `=`; unless `yo.tsv` says `-`, its own first usable Wiktionary sense.
3. A link to a lemma of exactly this spelling (OpenCorpora, names left out), 3–8 letters, with the same crude status,
   neither blocked nor a slur, that has an own text. Of several, the first by folded spelling, then spelling.
4. Else none.

The build fails if the app's rule on the written lines does not give every word its true card; a `W` key with two
ё-on words has one with no row and no usable sense; an `=` row changes nothing; a `yo.tsv` row is no ё-on word; or a grid word has
no card.

## Size

The English file is at most 900,000 bytes, the Russian text rows at most 890,000 (the Russian assets share an APK budget).
Always kept: the words any grid can hold (English: SCOWL up to size 50 and the rare
and chaotic lists; Russian: `answers.tsv` and the rare and chaotic lists), crude words (Russian: also flag H) and, in
English, the link lines with their targets. The other (bonus) words follow from the most frequent until the file is full:
English by `tools/data/gb_counts_vocab.tsv`; Russian by the rank column of `lexicon-hybrid.tsv`, and unranked words after
them by its surface count. Then every other accepted Russian bonus word gets a link to its first lemma in alphabetical order (OpenCorpora, the
morphology of `design/russian/`) that has a text row and the same crude-list status (`tools/data/grid/crude-ru.txt`
and the chaotic list), where neither word is blocked or a slur; a word with no such lemma gets no line; the whole Russian file is at most 2,000,000 bytes. A bonus word
without a line is still tappable: its card says there is no definition. A Russian sense that only names a grammatical
form (participle, gerund, case form) is never used.

## Pinned inputs

| Input | Public source | Used here: bytes, SHA-256 |
| --- | --- | --- |
| Simple English Wiktionary, dump 2026-10-02, extracted 2026-11-02 | https://kaikki.org/simplewiktionary/raw-wiktextract-data.jsonl.gz (4,726,754 B, `ddcd73f43d23daff9c38510e8f7a63c5a7262dc962f7cce85f105da4c418e79f`) | slim: 7,549,554, `ce77d86f297b8233792e306ae1d3b6c9801b110eb786f4a2c5f39c1a8873b52c` |
| English Wiktionary, dump 2026-10-01, extracted 2026-10-30 | https://kaikki.org/dictionary/English/kaikki.org-dictionary-English.jsonl (3,431,211,190 B, streamed, not hashed) | slim: 113,661,063, `6ceac41ba7360c36ed3a2c6f7ee0b6a7fc574bd23e3f47c740065fa49defa677` |
| Russian Wiktionary, dump 2026-11-01, extracted 2026-11-02 | https://kaikki.org/ruwiktionary/raw-wiktextract-data.jsonl.gz (285,783,049 B, `98bebfb8013064d23bc6f0981b64cd097f64e098c9e434ebb97684c9606cc2da`) | slim: 111,671,840, `bc6994b223fefbf0d5a1a4487836e985710d7348c7e9f8b7dee287a1c975bacd` |
| Open English WordNet 2025 | https://en-word.net/static/english-wordnet-2025-json.zip | 9,986,555, `7d749f6e2c39e6970e4997839dcf6e42fd281f3c2fae0171d2192bae8cfa4b51` |
| `lexicon-hybrid.tsv` | built by `design/russian/` | `dd12ed8f9e709b1b62ffbae51c0426cfbc88a9cf64d0cde26a3227bec10280c2` |
| `yo-spellings.tsv` | built by `design/russian/yo.py` | `1db87f800043222f60ea971de26891ebe9dc3bd41016f57e24f1fd87219814b3` |
| `ldnoobw-ru` | see `design/russian/README.md` | `2598adabd2b761733d72a68d8ee4fcc1d2c38f2f85b6ff489985c6ce1d93bf75` |

`WNDB_License.txt` comes from https://github.com/globalwordnet/english-wordnet at tag `2025-edition`
(`df30ec18fbabcdaf031b79ea026d3e6b959010cffe6dd7be9ac137822175b904`).

## Licences and changes

- Wiktionary text (`S`, `E`, `R`) is by the Wiktionary contributors, CC BY-SA 4.0
  (https://creativecommons.org/licenses/by-sa/4.0/). The authors of a line are listed in the history of its page:
  `https://simple.wiktionary.org/wiki/<word>`, `https://en.wiktionary.org/wiki/<word>`,
  `https://ru.wiktionary.org/wiki/<headword>`, with the headword spelled with ё where it has one.
  Dumps: Simple English Wiktionary 2026-10-02, English Wiktionary 2026-10-01, Russian Wiktionary 2026-11-01.
- Open English WordNet text (`O`): attribution to Princeton WordNet and the Open English WordNet team, CC BY 4.0
  (https://creativecommons.org/licenses/by/4.0/), under the WordNet licence reproduced in
  `app/src/main/assets/NOTICES.txt`.
- Changes: selected one sense per word and shortened long texts.
  Cross-references were resolved and field and register labels were removed.
  Override texts were added.
- The English file `definitions.bin` mixes CC BY 4.0 and CC BY-SA 4.0 lines; apart from its `W` lines (GPL-3.0) it is distributed as a whole under CC BY-SA 4.0.
- The Russian file `ru/definitions.bin` is distributed under CC BY-SA 4.0, apart from its `W` lines (GPL-3.0).

## Princeton WordNet licence

```
WordNet Release 3.0

This software and database is being provided to you, the LICENSEE, by
Princeton University under the following license.  By obtaining, using
and/or copying this software and database, you agree that you have
read, understood, and will comply with these terms and conditions.:

Permission to use, copy, modify and distribute this software and
database and its documentation for any purpose and without fee or
royalty is hereby granted, provided that you agree to comply with
the following copyright notice and statements, including the disclaimer,
and that the same appear on ALL copies of the software, database and
documentation, including modifications that you make for internal
use or for distribution.

WordNet 3.0 Copyright 2006 by Princeton University.  All rights reserved.

THIS SOFTWARE AND DATABASE IS PROVIDED "AS IS" AND PRINCETON
UNIVERSITY MAKES NO REPRESENTATIONS OR WARRANTIES, EXPRESS OR
IMPLIED.  BY WAY OF EXAMPLE, BUT NOT LIMITATION, PRINCETON
UNIVERSITY MAKES NO REPRESENTATIONS OR WARRANTIES OF MERCHANT-
ABILITY OR FITNESS FOR ANY PARTICULAR PURPOSE OR THAT THE USE
OF THE LICENSED SOFTWARE, DATABASE OR DOCUMENTATION WILL NOT
INFRINGE ANY THIRD PARTY PATENTS, COPYRIGHTS, TRADEMARKS OR
OTHER RIGHTS.

The name of Princeton University or Princeton may not be used in
advertising or publicity pertaining to distribution of the software
and/or database.  Title to copyright in this software, database and
any associated documentation shall at all times remain with
Princeton University and LICENSEE agrees to preserve same.
```
