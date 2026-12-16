# Generator data

Raw inputs for `:tools:run`. The hashes pin the exact files consumed by the
build. The app includes only the derived binary assets.

| File | Source | Version | Licence | SHA-256 |
|---|---|---|---|---|
| `enable1.txt` | [Upstream](https://github.com/dolph/dictionary/blob/master/enable1.txt) | ENABLE2K / enable1 | Public domain | `3f16130220645692ed49c7134e24a18504c2ca55b3c012f7290e3e77c63b1a89` |
| `ldnoobw-en` | [Upstream](https://github.com/LDNOOBW/List-of-Dirty-Naughty-Obscene-and-Otherwise-Bad-Words/blob/master/en) | English snapshot, 2026-11-29 | CC BY 4.0 | `af851ecef1d5f212caba17339b12ac39cc2fef7d78c74876f67237644fcee8bd` |
| `dsojevic-en.json` | [Upstream](https://github.com/dsojevic/profanity-list/blob/main/en.json) | English snapshot, 2026-11-29 | MIT | `bcf8bfc09dd3f7480972cb041a4cba291a6ff16a6fbf29022d5d679e3c39502c` |
| `gb_counts_vocab.tsv` | [Upstream](https://github.com/hackerb9/gwordlist) | Google Books English V3 (20200217) | CC BY 3.0 | `7395f020be6df9da5a642383f4e5786195e39fe238d5efcdbcb36068524069d9` |
| `reviewed.tsv` | [Upstream](../../design/generator/final-proto/data/reviewed.tsv) | Wordwisp FINAL v5 and F20 review | GPL-3.0 | `5c6432ef14a5b06143b11028a51ac58216bbceb93b3050872516946287b55ecf` |

SCOWL lists below come from the [SCOWL 2020.12.07 release](https://sourceforge.net/projects/wordlist/files/SCOWL/2020.12.07/).
The source archive SHA-256 is
`5587667caa20c4891390c2d42dbb4d5c4c3f41bee77af1457ece3ba23fb859cc`.
The extracted files are covered by [SCOWL's permissive licence](scowl/Copyright).
ENABLE credits and permission are in [its upstream README](README-enable2k.txt).
The dsojevic copyright and permission are in [its MIT licence](dsojevic-LICENSE).

`gb_counts_vocab.tsv` contains Google Books Ngram Viewer data, Google Inc.,
[CC BY 3.0](https://creativecommons.org/licenses/by/3.0/), aggregated by
hackerb9/gwordlist. Wordwisp case-folded and summed tokens and retained only
3–8-letter vocabulary words. The upstream `frequency-all.txt.gz` SHA-256 is
`708693e73ec059b7a764eb94db29c4f4d86f820cec0c1760d5ce0548b9727ef4`.
The LDNOOBW contributors' list is under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).
Wordwisp selects single-word bases, expands inflections, and applies its
reviewed overrides. Wiktionary and OpenSubtitles helped shortlist candidates
for the project’s manual archaic review.

| SCOWL 2020.12.07 input | SHA-256 |
|---|---|
| `scowl/american-words.10` | `6ed66394d8b46ed12feac7aad989dfc4620c4f2051316ab774560aae71140994` |
| `scowl/american-words.20` | `a7ae730cd5f2ee11b584c163bf0750cc7659e336c3a04da1a8a2e9c44b604b9e` |
| `scowl/american-words.35` | `c999d002cfe31a2c3d9726eee1b87697402bb71cc831a2c63d064403c6a3a7fb` |
| `scowl/american-words.40` | `5a9c03d207087acabc969b32c6ef93ed376208287b2c8343f7952d0d06085577` |
| `scowl/american-words.50` | `1846537a15d7cf9f0b5fde8d2f69a9d3606856695c68de1701fc85d698646994` |
| `scowl/american-words.55` | `d5b6d504b907ef159b164286519fc96168737d60a62310ff5d74d2076ed97027` |
| `scowl/american-words.60` | `3296121b977bcc2fc3fab374b69d2a0891c825bb473ef8078161245b2a990f2f` |
| `scowl/american-words.70` | `96b09f0f5db4203fa41fca64d6c40833da0ccdc1c02f913628c7ed129a68f6c3` |
| `scowl/english-words.10` | `f19988ecdb0280ab63340e5c5e155a814ab3d0f225ae60f5cb9e000252283b0b` |
| `scowl/english-words.20` | `618998fff18fb9e143a5bab49e669ec48c023758f0db476d6b64ec06994ba71e` |
| `scowl/english-words.35` | `f36ace33ff09bd5eda5f3ccbcc9971c1b6a8887fa62f5ad7f93e3c220d871388` |
| `scowl/english-words.40` | `fc5c2058cd24af4ca6a9bca97ce7d300c8899753715d029fc8bb3cbe602eef7f` |
| `scowl/english-words.50` | `ff5b1f1752df695e0512c1e9e096f22af2dc127119918b1e43a35582ef90da90` |
| `scowl/english-words.55` | `be646fbdc9c4b4fef5b23e9c5678f7479534c428a7581745178642dfd9c744d6` |
| `scowl/english-words.60` | `8922ac79ea926ae876d68f178fcb1107bbdf1b90996086f63ffc3e97da55427f` |
| `scowl/english-words.70` | `283f54865410e896bdab53bdaf04fa4e1a3a189dc6961a4033714944ee67cb6a` |

## Russian inputs

The Russian sources are prepared into the ignored `design/russian/data/`
directory. The [source table](../../design/russian/README.md#sources-and-licence)
lists the original URLs, pinned versions, SHA-256 hashes and licences.

Run `python3 -B design/russian/fetch.py` once, then `sh ./gradlew :tools:run`.
The fetch streams the two pinned Google Books shards if the validated
surface-count cache is unavailable. The tools use the local 3–8-letter
projection and build `app/src/main/assets/ru/` offline. Run the fetch again
after changes to the Russian review lists.
