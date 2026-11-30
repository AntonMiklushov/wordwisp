# Hybrid Russian tiers

Easy, Medium and Hard use the strict variant because their strict pools
have at least 300 distinct wheels. Expert uses the primary variant
because the strict Expert pool had 140 wheels.

| Tier | Vocabulary | Wheel | Root / grid rank cap | Effective words | Pool | Delivered / distinct | Mean R1 | Noun-first E median/p90 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Easy | Strict | 5–6 | 17,000 / 17,000 | 4–7 | 620 | 500 / 500 | 95.9% | 5 / 8 |
| Medium | Strict | 6 | 40,000 / 40,000 | 6–9 | 495 | 500 / 495 | 95.0% | 7 / 11 |
| Hard | Strict | 7–8 | 32,000 / 40,000 | 8–11 | 450 | 500 / 450 | 87.7% | 11 / 15 |
| Expert | Primary | 8 | 85,000 / 85,000 | 10–14 | 255 | 500 / 255 | 91.2% | 14 / 19 |

Every measured level met both R1 gates. The first ten levels per tier
had complete R1 coverage. All 2,000 hybrid Endless levels, including
their effort and operation counts, equaled those of the corresponding
pure variants.

The [300-placement sample](hybrid-sample.tsv) had 7 bad (2.3%) and 14
borderline placements by my lexical judgment. The bad counts by tier
were 1, 2, 0 and 4. The separate [100-placement Expert sample](hybrid-expert-sample.tsv)
had 4 bad (4.0%) and 6 borderline placements. The 300-panel took 75
placements per tier from Endless indices 20–499. Sampling sorted
SHA-256 of salt, tab, and the original five-field row, with salts
`f25-hybrid-300-v1` and `f25-hybrid-expert-100-v1`. Both earlier
published audits were excluded by tier, index and placement. The
Expert panel also excluded all 300-panel placements.

## W2 handoff

Use [data/lexicon-hybrid.tsv](data/lexicon-hybrid.tsv) as the packing
input. It has 446,305 rows, with 7,548 strict answers and 10,602 primary
answers in lengths 3–8. Its SHA-256 is
`19bc9d58a8eb1248acb3faa2f0ef49cf803e34af03c26ffcdeab7cae7c05f617`.
`python3 -B design/russian/fetch.py` regenerates it. The earlier primary
TSV remains available to the pure-variant prototype.

The [Kotlin patch](hybrid-kotlin.patch) is the isolated configuration used
for the measurements. It sets the caps above in `Generator.kt`.
The hybrid TSV has the same five columns. For shared `AB` rows the
rank column holds the strict rank and the second column holds the
primary-minus-strict rank delta. For primary-only `AB` rows the rank
column holds the primary rank and the second column is `127`.
The measured maximum delta is 100. The build checks that all deltas
fit the encoding. The packer stores that value in the Russian SCOWL
byte and builds one shared bonus vocabulary. The port uses the tier
rank for root selection, search, R1 and effort. Custom and Bloom use
strict ranks and strict Growable keys. The English SCOWL byte retains
its existing meaning.

Apply the patch when integrating the hybrid, then regenerate the
Russian lexicon, certificates and authorized pre-release Daily
archive together. Update the Russian dictionary version and fixtures
with the new assets. Source provenance remains in [README.md](README.md).

## Checks

The run is under `/home/admin/toolchain/tmp/ru-hybrid.L92OTYk7`.
`build.py --data-dir`, the Kotlin compile, the production asset
builder invoked via `ProbeKt build`, and `ProbeKt compare` exited 0.
The verifier rebuilt and checked 3,650 Russian Dailies. The standalone
JUnitCore run for the unchanged F25 and F24 files exited 0 with
`OK (8 tests)`. `ProbeKt modes` exited 0 and matched the strict
variant for 160 Bloom stages and 40 Custom cases. `git apply --check`
accepted the port patch. Gradle and native playtesting were unrun.
