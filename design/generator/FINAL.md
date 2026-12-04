# Wordwisp level generator: FINAL merged design

S1, 2026-11-29. **v5 gameplay adjustments in §19.** v2 was signed
by S2 (`review-s2/FINAL-review.md`); v3 applied S2's round-2 items and the
archaic class; v4 adds the no-repeat rule for Bloom, removes Bloom
restarts, makes the prototype float-exact and adds golden outputs (§18).
Changelogs: §15 (v1 → v2), §16 (v2 → v3), §17 (v3 → v4), §19 (v4 → v5). v1 outputs are kept in `final-proto/out/v1/`
and `final-proto/data/built/v1/`; v3 working files in `final-proto/out/v3/`.

It merges `S1/` and `S2/`, applies both reviews
(`S1/review/S2-corrected.md`, `S2/review/S1-corrected.md`), and follows the
owner's binding decisions.

All numbers come from the merged Python prototype in `final-proto/`. That
code is stdlib only and runs one level per process; a 16-process pool runs
seeds in parallel. Outputs are in `final-proto/out/`. **Kotlin and JVM
timings are NOT RUN.** All ms figures are CPython.

## 0. Summary

- **One search core.** A beam search over word placements. Open and dense
  tiers differ only in the `check()` rule and in four numbers: beam width,
  moves per state, restarts and budget. Greedy with restarts is the same
  core at beam width 1.
- **One metrics pass**, **one gate table**, **one fallback chain**:
  1. the level's seed;
  2. two derived seeds;
  3. the build-certified probe seed.

  The last step cannot fail, because the build already ran exactly that call
  for every certified root. Measured on 2,000 levels: 0 ungated levels,
  0 empty results, 0 oracle errors.
- **Bloom uses the same search core** (beam 1, a start state and a
  must-use letter), so there is one placement loop and one strip loop. No
  word is placed twice in a run (owner rule, v4); the run's used words are
  part of the save state.
- **Box (owner decision): columns × rows, fixed per mode.** It does not
  depend on the device.
  - Easy, Medium, Hard and Custom Grid: **9×7**. Levels may be transposed
    to fit.
  - Expert: **10×8 with 10–14 effective words**.
  - Bloom: **10×8, never transposed**, chosen by measured break rate and
    cell size (§8.2).
  - Cell size at 360×640: 29.6 dp in 9×7 and 25.9 dp in 10×8 (computed from
    the mockup formula, not rendered).
- **The final pick is ranked by `score + neff`.** Without the size term the
  smallest gated grid won, and most levels sat at the floor of their range.
- **No hanging words anywhere.**
  - Levels: `stripHangs` removes hanging non-root words, and a gate rejects
    a hanging root.
  - Bloom: the search strips hanging new words, and every stage is checked.
  - The oracle checks both.
- **Ablation dropped:**
  - the `multi` metric and gate;
  - the generic hang gate, which became construction plus a root-only gate;
  - the `plural` cap (`ndup` already counts every plural pair; Expert has
    `ndup 0`).
- **Words.**
  - Answers are ENABLE ∩ SCOWL ≤ 50 ∩ not blocked ∩ not archaic ∩ has a
    Google Books count. The `archaic` class (113 reviewed words such as
    `thee`, `fro`, `ire`) is never a grid answer but stays a listed bonus
    word.
  - Each tier has a frequency-rank cap and a SCOWL gate. 3-letter grid
    words in tier levels need SCOWL ≤ 35.
  - Bonus words are ENABLE minus slurs. Blocked non-slur words are
    *hidden*: accepted and scored, never listed.
- **Kotlin size:** about 1,250 lines in `:engine` and about 450 in `:tools`
  (§11).

## 1. Data structures (`:engine`)

```kotlin
class Lexicon(                                // asset built by :tools (§9); words 3..8 letters, sorted
    val words: Array<String>, val rank: IntArray,   // rank: 1 = most frequent, 0 = no count
    val scowl: ByteArray, val flags: ByteArray,     // flags: ANSWER, BONUS (listed), HIDDEN, GROWABLE
    // logRank(id) = floor(20*log10(rank)) by integer table (§1), derived on load
) {                                           // slurs are not in the asset: absent = rejected
    val byKey: Map<String, IntArray>          // sorted letters -> answer ids (built on load)
    val bonusKey: Map<String, IntArray>       // sorted letters -> listed bonus ids (BONUS)
    fun classify(w: String, grid: Set<String>, wheel: String): Trace   // GRID | BONUS | HIDDEN | NONE
    fun spell(letters: String, minLen: Int, idx: Map<String, IntArray> = byKey): List<Int>
        // distinct sorted sub-multisets (<= 255 for 8 letters), one lookup each
}
data class Placed(val word: String, val r: Int, val c: Int, val dir: Int)   // 0 = H, 1 = V
data class Level(val tier: Tier, val wheel: String, val root: String, val words: List<Placed>,
                 val reveal: List<Cell>, val autoFound: List<Int>, val difficulty: Double,
                 val step: Int, val ops: Int)
// Search state: cell map (r,c) -> letter + direction bits, word list, bbox,
// running near-dup pair counter, chosen 3-letter count.
data class BloomStage(val stage: Int, val kind: Kind, val wheel: String, val words: List<Placed>,
                      val added: List<String>, val dissolved: List<String>,
                      val tabu: List<String>,   // last 6 wheels
                      val used: List<String>)   // every word placed in this run, in placement order
// (seed, BloomStage) is the whole save state. `used` is carried, not derived:
// deriving it needs every earlier stage (a replay from stage 1). It grows by
// about 1.8 words a stage; stored as lexicon ids (17 bits) it is about 230
// bytes after 100 stages.
```

**Save and resume.** A `Level` is re-derived from (mode, seed) and needs no
save. A `BloomStage` is saved as is. Tested in the prototype: a stage saved
as JSON at stage 6 and resumed gives the same stages 7–12 as the
uninterrupted run, 20/20 (`out/bloom.txt`).

**PRNG and determinism.**
- SplitMix64 (`gen.Rng`).
- `mix(parts…)` chains SplitMix64 over the parts and seeds every stream.
- `below(n)` uses an unsigned remainder; `unit()` uses the top 53 bits.
- No hash-order iteration and no wall clock. Kotlin uses `LinkedHashMap` or
  sorted arrays.
- **Floating point: no transcendental calls (v4).** The only floats are
  IEEE `+ − × ÷` on doubles, the 53-bit `unit()` and integer-to-double
  conversions, so the prototype is a bit-exact reference if Kotlin
  evaluates each expression in the same order (left to right, as written
  in `gen.py`, `custom.py`, `bloom.py`). Every former `log10`/`ln` uses the
  integer `logRank(r) = floor(20·log10 r)`: the number of entries of a
  99-entry integer table `LOG_TH` that are ≤ r, where `LOG_TH[k−1]` is the
  smallest r with r²⁰ ≥ 10ᵏ (an exact integer test; Kotlin hard-codes the
  table from `golden/vectors.json`). It equals the float formula for every
  r ≤ 99,999 (checked) and saturates at 99 from r = 89,126; the largest
  rank is 80,775. Uses: search preference `−0.015·logRank`, `lrank =
  ΣlogRank / (20·n)`, Custom word order `logRank/20 + 1.5·U`, Custom slack
  `Σ need·logRank(1 + cands − need)` (an integer).
  `grep -nE "math\.|log10\(|[^_]log\(|sqrt|exp\(|\*\*|round\(|float\(" gen.py custom.py bloom.py`
  (`out/v4/float_grep.txt`) finds only: `r ** 20 < 10 ** k` (integer),
  `**{…}` dict unpacking (`gen.py:557`), `round()` in two report prints
  (`custom.py:274`, `gen.py:606`), and comments/docstrings. Wall-clock ms
  (`time.perf_counter`) appear only in reports, never in outputs.
- **`sum()` is integer only.** Every `sum(` in `gen.py`, `custom.py`,
  `bloom.py` adds ints or bools (`out/v4/sum_grep.txt`); the float
  divisions after it (`mean_len`, `lrank`, `elbow`, `fill`, `cpw`) divide
  exact integers once. (Python 3.12+ compensates float `sum()`, which
  Kotlin would not match; there is none.)
- **RNG inside sort keys.** Python computes a sort key once per element,
  in list order (Bloom's candidate-wheel shuffle, Custom's root sample and
  word order, the search preference map). Kotlin must precompute the keys
  in that order and then sort; `sortedBy { rng.unit() }` would draw once
  per comparison.
- Golden outputs (§18) are therefore the Kotlin reference values, not just
  a guide. `:tools` still re-pins them from Kotlin if any differ.
- **No device safety net.** JVM and ART run the same integer and IEEE
  double code, so the `:tools` certify test is the guarantee. A failed probe
  throws. This removes a device-only path that is never exercised. It is an
  argument, not a run on ART.

## 2. Algorithms and budgets

### 2.1 Candidates

`spell(root, 3)` filtered by tier caps: `rank <= tier.rank` and
`scowl <= (|w| == 3 ? tier.scowl3 : tier.scowl)`. `scowl3` is 35 in every
tier and in Bloom, so among tiers it binds only Hard and Expert. Custom Grid
has no `scowl3`, because a 4-letter wheel needs its 3-letter words. This
uses S2's sorted-key index, with no dictionary scan.

### 2.2 Placement rule `check(state, w, r, c, dir, tier)`

Shared rules:
- touched cells are empty or agree;
- the cells just past both ends are empty;
- no overlap with a same-direction word;
- no extension of a perpendicular word;
- 1 ≤ crossings < |w|;
- the bbox fits `tier.box` (columns × rows). Levels may use either
  orientation (max side ≤ columns, min side ≤ rows), because assembly
  transposes them. Bloom sets `fixed`: rows ≤ box rows and columns ≤ box
  columns, because its frozen cells are never transposed.

Mode rules:
- **open:** a new cell must not touch any cell side by side.
- **dense:** each new perpendicular run of 2+ letters must be an unused
  candidate of length ≥ 3, and it is added as an *incidental* word.
  - A property of this rule: incidental runs are always exactly 3 letters
    with all cells crossed. These are the "glue" words.
  - In Expert (min length 4), 3-letter words exist **only** as glue.

**Op counter.** Budgets cut the search, so the op rules decide the output.
Every increment in the prototype:
- +1 per `check` call;
- +run length per incidental run examined;
- +|placed words| per candidate word (variety-cap pair scan);
- +1 per candidate word that passes the caps;
- +2·|words| per new child (metrics pass, plus strip and metrics).

The Kotlin source is the normative definition. `:tools` re-pins digests from
Kotlin, as §1 says.

### 2.3 Search core

```
search(tier, letters, start = root placed H at (0,0), must = none):
repeat tier.restarts:
  pref[w] = (len-2) - 0.015*logRank(rank) + 1.5*U - [w inflected]
  beam = [start]
  while beam not empty and ops < tier.budget:
    for each state (skip if |words| >= maxWords, default nMax + fullxCap):
      moves over candidates (variety caps §3.4 and chosen-3-letter cap first;
                             the first added word must contain `must`) x free cells:
        h = 8*(crossings + incidental cells - 1) + lenw*|w| + pref - grow*bboxGrowth - 3*[hangs] + 2*U
      beam width 1: take move 0/1/2 with p .6/.25/.15; otherwise keep the top `moves`
    children, deduped by normalised word set:
      m = metrics(child); if m.hang: child' = stripHangs(child)
      if neff(child') >= nMin, it holds the first start word, and (must = none or an
         added word contains it): apply the gates; keep the best by score + neff
    beam = top `beam` children by score + 0.5*n + 0.5*U
```

`lenw` = 1.5 and `grow` = 0.6 in tier levels; Bloom passes 1.0 and 2.0. The
final pick's `+ neff` term draws no RNG, so it changes neither the search
path nor the certified lists: with it alone, S2's lists were byte-identical
to v1's.

| Tier | beam | moves | restarts | op budget per attempt |
|---|---|---|---|---|
| Easy | 1 | 3 | 16 | 90k |
| Medium | 1 | 3 | 16 | 120k |
| Hard | 8 | 6 | 2 | 450k |
| Expert | 8 | 6 | 2 | 600k |
| Bloom (per wheel tried) | 1 | 1 | 1 | 20k |

**`stripHangs`** repeatedly deletes a non-root word that has exactly one
crossing, at its first or last letter. This is safe in both modes: such a
word has no other neighbour, so no run changes and the grid stays connected.
A hanging root is rejected by the `hang` gate (§6).

**Score** (ranking only, compared within a tier):
`3·min(cpw,3) + 2·min(loops,4)/4 + 3·fill + (meanLen−3) − 3·elbow − 1.5·leaves4/n`.

### 2.4 Assembly

- Shift to the origin; transpose if H > W.
- Shuffle the wheel with Fisher–Yates.
- Reveal `(pct·cells + 50) / 100` crossing cells, with integer division
  (avoids Python's half-even `round`).
- Compute D (§5).
- Bonus words are computed on load: `spell(wheel, 3, bonusKey)` minus the
  grid words.

### 2.5 Roots, Endless, Daily

- **Root list.** Answers of a tier wheel length, one per anagram class:
  - `rank <= rootRank`;
  - no plural root;
  - at most one `s`;
  - at least `minc` distinct candidate classes.
- **Certified list** (built by `:tools`). The roots for which
  `generate(root, PROBE_SEED = 0)` passes every gate. A probe that fails at
  run time throws (§1).
- **Endless(tier, i).**
  - Root = `certified[permIndex(n, i mod n, mix(tierId, i div n))]`.
  - `permIndex` is a 4-round Feistel network on the next power of two,
    cycle-walked. It is a tested bijection.
  - Seeds: `i+1`, `mix(i,1)`, `mix(i,2)`, `PROBE_SEED`.
  - No root repeats until the certified list is exhausted. Easy has 283
    certified roots and repeats roots after that (§13).
- **Daily(day).**
  - `:tools` runs the same chain with its own salt, with tier by weekday
    (Mon–Tue Easy, Wed–Thu Medium, Fri–Sat Hard, Sun Expert).
  - NOT RUN: the second day of each pair must be harder, so that the
    week rises (S2 m9). It picks with the ramp line below, aimed at the upper half of
    the tier's neff range.
  - It verifies each daily with the oracle and writes `dailies.bin`. The app
    only decodes that file.
- **Ramp.** NOT RUN. Proposal (S2), with no extra mechanism: the final pick
  ranks by `score − |neff − target(i)|` instead of `score + neff`, where
  `target(i)` climbs through the tier range as a sawtooth. Certification
  still holds: the pick draws no RNG and only chooses among gated
  candidates, so the probe seed still finds one.

## 3. Metrics (one pass, from the word list)

### 3.1 Formulas

| Metric | Formula | Use |
|---|---|---|
| n, neff | words; neff = n − fullx | gate (neff range) |
| X | cells shared by an H and a V word | loops, cpw |
| blocks | filled 2×2 squares | gate: dense ≥ 1; open must be 0 |
| **loops** | `X − n + 1 − blocks` | gate |
| fullx | words whose every cell is a crossing | gate (cap), auto-found |
| hang | words with exactly one crossing, at an end letter | gate (root only, after strip); oracle = 0 |
| elbow | crossings where two word ends meet / X | gate (open ≤ 0.5), score |
| s3 | 3-letter words that are not fully crossed (chosen, not glue) | in-search cap |
| family | largest anagram class | in-search cap |
| ndup | near-duplicate pairs (inflection, plural pairs included, or long shared prefix) | in-search cap |
| cpw, fill, meanLen, leaves4 | 2X/n; cells/(W·H); mean length; 4+ letter words with one crossing | score |
| lrank | ΣlogRank / (20·n), i.e. mean log10(rank) in 1/20 decades | D |

### 3.2 Loops not inflated by blocks

`X − n + 1` is the cycle rank of the word-crossing graph. Each filled 2×2
adds a 4-cycle that a player does not see as a loop, so `loops` subtracts
`blocks`. Unit oracle (`out/selftest.txt`):
- solid 3×3, 3×4, 4×5 and 3×8 blocks score 0;
- a ring scores 1.

### 3.3 Fully crossed words

- Such a word counts as found when its last cell fills. It earns no Bloom
  points and adds no flow.
- Its share square is green unless a hint touched one of its cells.
- Tier ranges count `neff = n − fullx`.
- The cap is set per tier. In dense tiers this cap **is** the glue cap,
  because glue words are exactly the fully crossed 3-letter runs.

### 3.4 Variety constraints (in search; recounted by the oracle)

A move or incidental word is rejected if it would exceed any of:
- `family`;
- `ndup` (total near-duplicate pairs);
- `s3`.

There is no separate plural cap: every plural pair is also a near-duplicate
pair, and Expert sets `ndup 0`.

## 4. Tiers

### 4.1 Table (frozen, measured)

| | Easy | Medium | Hard | Expert |
|---|---|---|---|---|
| Mode | open | open | dense | dense |
| Box (columns × rows) | 9×7 | 9×7 | 9×7 | **10×8** |
| Wheel | 5 | 6 | 6–7 | 7–8 |
| neff | 4–7 | 6–9 | 8–11 | **10–14** |
| Min length (chosen) | 3 | 3 | 3 | 4 (3 only as glue) |
| Grid rank cap · SCOWL · SCOWL for 3 letters | **12k** · ≤35 · ≤35 | 15k · ≤35 · ≤35 | 25k · ≤50 · **≤35** | 40k · ≤50 · **≤35** |
| Root rank · richness floor | **12k** · 6 classes | 8k · 9 | 12k · 12 | 20k · 14 |
| loops ≥ | 1 | 1 | 2 | 2 |
| blocks | 0 | 0 | ≥ 1 | ≥ 1 |
| elbow ≤ | 0.5 | 0.5 | – | – |
| fullx ≤ (dense: glue cap) | 0 | 0 | 2 | 3 |
| family ≤ | 1 | 1 | 2 | 2 |
| ndup · s3 ≤ | 1 · 4 | 1 · 3 | 1 · 3 | **0** · 0 |
| Reveal | 15% | 5% | 0 | 0 |
| Certified roots | 283/597 | 732/851 | 1,133/2,690 | 1,864/4,190 |

**Declared deviations from CONCEPT:**
- **No 4-letter tutorial wheel.** Both reviews listed one for Easy. It is
  dropped here: the first-level ghost-finger tutorial uses an Easy level.
  A 4-letter wheel conflicts with the Easy gates: a 4-letter multiset has
  at most 5 sub-keys of length ≥ 3, and `minc` is 6 (S2 m11).
- **Easy rank cap 12k, not ~5k; Easy root cap 12k.** At 5k, 5-letter wheels
  have a median of 4 candidate classes. The root cap went from 8k to 12k
  (S2 m10) to widen Easy variety; that widens the deviation.
- **Expert uses 3-letter glue** (owner decision).

The v1 Expert row (9×7, 8–12) is retired by the owner's decision. In 9×7
Expert delivered fewer effective words than Hard (8.23 vs 8.61 mean), which
inverted CONCEPT's word-count axis.

### 4.2 Expert box (v1 study; owner chose 10×8)

The study below is the v1 evidence that led to the owner's decision. It
was run on v1 code (`out/v1/box_table_expert.txt`) and reproduced by S2.
It was not rerun for v2; the v4 Expert certification in 10×8 is 1,864/4,190
(46%).

**Method.** `box_table.py`, 200 Expert roots, probe seed, every other gate
on.

**Reference (v1).** The v1 certified yields: Hard 1,263/2,840 = 44% and Expert at
floor 8 = 38%. The acceptance rule was stated *after* the first box run, so
read it as a yardstick, not a pre-registered test: a box is acceptable for
an Expert floor when its per-root yield is at least Hard's 9×7 yield (44%).

The cell column uses the mockup formula `0.9·min(328/W, 230/H)` for a
360×640 phone. It reproduces both reviews' figures: 30 dp for 9×7, 29 for
10×7 and 22–23 for 9×9. It is computed, not rendered.

| Expert box | cell dp | floor 8 | floor 9 | floor 10 |
|---|---|---|---|---|
| 9×7 | 29.6 | 83/200 (42%) | 38/200 (19%) | 10/200 (5%) |
| 10×7 | 29.5 | 101/200 | 78/200 | 47/200 (24%) |
| 11×7 | 26.8 | 116/200 | 107/200 | 83/200 (42%) |
| 9×8 | 25.9 | 119/200 | 101/200 | 57/200 (29%) |
| **10×8** | **25.9** | 136/200 | 129/200 | **104/200 (52%)** |
| 12×7 | 24.6 | 124/200 | 122/200 | 116/200 (58%) |
| 9×9 | 23.0 | 141/200 | 135/200 | 102/200 (51%) |

- **Result.** Floor 10 reaches the 44% reference first at **10×8** (25.9 dp).
  - 11×7 gives bigger cells (26.8 dp) but falls just short at 42%.
  - 12×7 passes but with smaller cells.
  - In 9×7, only floor 8 reaches the reference.
- **Decided (owner):** Expert in 10×8 with neff 10–14. Cells are not touch
  targets (tracing happens on the wheel), so 25.9 dp affects legibility only.
  The box is one per-tier constant.

## 5. Difficulty D (provisional)

`D = (wheel−4) + 0.3·neff + 0.8·(meanLen−3) + (lrank−3) + [dense] + [minLen=4] − 0.4·cpw − 0.03·reveal%`.

p10–p90 over 500 levels per tier (v4): Easy 1.82–2.92, Medium 4.14–5.26,
Hard 6.25–8.01, Expert 9.14–10.84. The tiers do not overlap, but that is by
construction: the constant terms (`wheel−4`, `[dense]`, `[minLen=4]`,
`0.03·reveal`) separate them. Without them the content part overlaps between
adjacent tiers (S2 m2). It is not evidence of calibration. Calibration with
the owner is NOT RUN.

## 6. Gates and ablation

**Method.**
- Run 200 Endless levels per tier through the full chain with one gate or
  constraint off.
- Count the changed delivered levels and those that violate the gate.
- A gate with 0 changes is dropped, unless it enforces a binding owner rule.

Files:
- `out/v1/ablation_v0_all_gates.txt`: v0, all candidate gates (`multi`).
- `out/v1/ablation.txt`: v1 (where `plural` bound only Expert).
- `out/ablation.txt`: v4 code, v4 certified roots.

v4 pass, cell = changed / violating [E = empty chains]:

| Gate or constraint | Easy | Medium | Hard | Expert | Verdict |
|---|---|---|---|---|---|
| multi (v0) | 0/0 | 0/0 | 0/0 | 0/0 | **dropped** in v1 |
| plural (v1) | 0/0 | 0/0 | 0/0 | 78/19 E2 | **dropped** in v2: `ndup` covers it; Expert `ndup 0` |
| hang (root only after strip) | 0/0 | 0/0 | 0/0 | 0/0 | kept: binding "no hanging words" (strip cannot drop the root); never fired |
| stripHangs (mechanism) | 11/0 E1 | 10/0 | 5/0 E1 | 3/0 | keep |
| loops | 82/82 | 38/38 | 46/46 | 14/14 | keep |
| elbow | 11/11 | 1/1 | 0/0 | 0/0 | open tiers only |
| blocks | – | – | 78/78 | 55/55 | dense tiers |
| fullx | 20/20 | 7/7 | 18/18 | 3/3 | keep |
| s3 | 9/0 | 110/23 | 82/16 E5 | 0/0 | keep (in-search; Expert has no chosen 3s) |
| family | 180/142 E6 | 193/141 E1 | 100/28 E2 | 101/23 E2 | keep (in-search) |
| ndup | 36/4 | 85/22 E1 | 134/37 E5 | 197/119 E11 | keep (in-search) |

**Not carried over from either design:**
- X2, F and tail as gates;
- the `infl` share gate;
- S2's 0–100 score floor;
- S1's per-level wheel redraws;
- the per-root count table.

Certification replaces wheel-quality heuristics. S2's rectangle seed was not
needed for 100% delivery, but its effect on Easy *yield* (283/597 roots) was
**not tested**.

## 7. Measured results (500 Endless levels per tier, tier box)

**Determinism.** `out/bench500.txt` (`-I`, so a random hash seed in each
worker process) was rerun without `-I` under `PYTHONHASHSEED=7` with
reversed job order (`out/bench500_h7_rev.txt`) and under
`PYTHONHASHSEED=99` (`out/bench500_h99.txt`). All three give identical
digests: Easy `7b9cb1bc`, Medium `4b3c35fc`, Hard `44e130a2`, Expert
`8d95c03d`. (v1 claimed a `PYTHONHASHSEED=99 -I` run; `-I` ignores that
variable, so it was really a random seed per process, S2 m1.)

v4 numbers (integer `logRank`, v4 lexicon, v4 certified lists):

| | Easy | Medium | Hard | Expert (10×8) |
|---|---|---|---|---|
| Delivered / empty / oracle errors | 500/0/0 | 500/0/0 | 500/0/0 | 500/0/0 |
| Step 0 / 1 / 2 / 3 (probe) | 431/37/13/19 | 471/14/9/6 | 346/81/26/47 | 315/93/40/52 |
| Ops p50 / p95 / max (whole chain) | 9.0k/22k/48k | 24k/53k/92k | 144k/374k/772k | 237k/824k/1.66M |
| Op bound 4 × (budget + 5k) | 380k | 500k | 1.82M | 2.42M |
| Python ms p50 / p95 / max | 35/94/224 | 74/167/385 | 419/1136/1821 | 521/1747/2982 |
| Distinct roots / grids / shapes | **283 / 444** / 314 | 500/500/498 | 500/500/500 | 500/500/500 |
| neff mean · at the floor | 5.52 · 153 | 8.01 · 40 | 9.69 · 67 | 10.90 · 204 |
| neff histogram | 4:153 5:54 6:171 7:122 | 6:40 7:92 8:190 9:178 | 8:67 9:135 10:182 11:116 | 10:204 11:179 12:85 13:26 14:6 |
| fullx p50/max · blocks p50/max | 0/0 · 0/0 | 0/0 · 0/0 | 1/2 · 2/6 | 1/3 · 2/8 |
| loops mean (p10/p50/p90) | 1.00 (1/1/1) | 1.24 (1/1/2) | 2.56 (2/2/4) | 3.15 (2/3/4) |
| cpw mean · leaves4 mean | 2.00 · 0.19 | 2.06 · 0.67 | 2.73 · 0.62 | 2.82 · 1.29 |

Files: `out/bench500.txt`, `out/bench500.json`, `out/audit.txt`; v2's
JSON is kept as `out/v3/bench500_v2.json`.

- **Size spread (M1).** v1 put 341/312/293/399 of 500 levels at the floor of
  their range; v4 puts 153/40/67/204 there. Expert's 204 at 10 is the floor
  of the new range. Loops do not drop. The cost is more single-crossed long
  words (`leaves4`), as S2 measured.
- **Expert in 10×8** has the worst op count (1.66M, under the 2.42M bound)
  and the worst Python time (3.0 s for the whole chain). Kotlin timing is
  NOT RUN.
- **Words.** 0 grid words are blocked, hidden or reviewed-archaic (§16).
  Other book-register hits, which are not archaic and stay: rhea 12, ides
  10, lire 7, pis 7, ecru 5.

**Oracle coverage.** The oracle checked every level (invariants §12). The
bonus-set full scan, including the hidden-word half, ran on the first 50
levels per tier.

**Certification cost** (`out/certify.txt`): 4.2M, 20M, 238M and 702M ops for
Easy, Medium, Hard and Expert. That is about 2.2 min of wall time on 16
Python processes, at build time only.

## 8. Entry points

### 8.1 Custom Grid (`custom.py`, `out/custom.txt`, 20 seeds per shape)

**Shape check.**
- Every maximal run of 2+ cells is 3–8 long.
- Every cell lies in a run.
- The shape is 4-connected and fits 9×7.
- Errors carry their cells, so the editor can highlight them live.

**Fill.**
1. Crop the shape to its bounding box. The share code crops too, so a
   shifted drawing gives the same puzzle.
2. Wheel L = min(8, longest run + 1).
3. Rank **every** root (rank ≤ 12k) by
   `Σ_len need·logRank(1+cands−need) + 1.5·U` (integer slack, v4). Each root costs ≤ 255 index
   lookups. A 400-root sample filled "dense Hard-like" only 11/20; all roots
   fill it 20/20.
4. Try the top 40 roots with DFS + MRV and bitset forward checking, 300
   nodes each.
   - Pass 1 is strict: no near-duplicates, one word per anagram class.
   - Pass 2 is relaxed.
   - Words: the Hard caps, read from the tier table (rank ≤ 25k,
     SCOWL ≤ 50), without the 3-letter SCOWL rule. With that rule
     `block 3x3` falls from 20/20 to 0/20 (S2, `review-s2/out/custom_glue35.txt`).
5. If nothing fills: NoFill, plus the most-wiped slot as the most
   constrained region.

**Results.**
- **20/20:** plus 5×5, plus 7×5, ring 5×4, ring 6×5, staircase, hash 7×5,
  comb 7, frame 8×4 (relaxed pass), dense corner 6, block 3×3 (relaxed: one
  anagram family), block 3×3 + row 6, mockup shape, dense Hard-like, and
  S2's suite shapes "S1 hard 2 (dense)" and "S1 hard 3 (dense)".
- S2 had measured 17/20 on "S1 hard 2" with L+1.
- **lattice 7: 0/20.** It needs seven distinct 7-letter words from 8
  letters. This is reported, not a crash.
- Nodes max 384. Python ms max 298, dominated by ranking every root.
  Independent rescan: 0 errors. v2 rerun on the v2 lexicon: same fill
  rates as v1.

**Share code.** Crockford base32 of: gen version 4 | dict version 4 | W−1 4 |
H−1 3 | W·H cells | seed 24 | CRC-8.
- 12–21 characters.
- 48/48 round trips.
- Shifted shape → code → fill gives the same words in 12/12 cases.
- Decode rejects a code whose length differs from the length its W and H
  imply.
- With that check, an exhaustive single-character substitution test gives
  **0 of 24,552** codes that decode to a different puzzle without error.
  Before the length check it was 6.
- A code from another generator or dictionary version: the app says the fill
  may differ.
- The 4-bit generator version wraps after 16 versions. An app exactly 16
  versions apart would read a code as its own and could fill it
  differently without a warning. Accepted; widen the field if releases
  ever approach that.

### 8.2 Bloom (`bloom.py`, `out/bloom*.txt`)

**Mode.** Open mode in a **10×8 box (10 columns × 8 rows), never
transposed**, with the same `check()`, `put()`, `search()` and `stripHangs`
as the tiers.

**Box choice (owner: by measured break rate and cell size).** 200 runs × 12
stages, final code:

| Bloom box (fixed orientation) | cell dp | Growth stages not "old + 1" | bridge · early dissolve | Runs dissolving before 8 | Resets |
|---|---|---|---|---|---|
| 9×7 (`out/bloom_9x7.txt`) | 29.6 | 101/800 (12.6%) | 68 · 33 | 33/200 | 0 |
| **10×8** (`out/bloom.txt`) | 25.9 | **51/800 (6.4%)** | 37 · 14 | 14/200 | 0 |

v4 code. 10×8 halves the break rate and cuts early dissolves (the break
that destroys solved words) from 33 to 14. (v2: 13.7% vs 8.1%; v3: 13.2%
vs 7.8%.) Expert already uses 10×8, so the
renderer gains no new cell size. v1's 12% for 9×7 was orientation-blind
(S2 M4): 555 of its 2,400 stages were 8–9 rows tall.

**Growable list** (build time; GROWABLE flag on every word of a growable
key):
- Keys of length 4–8 with an answer within the stage cap, from which +1
  steps reach 8.
- An 8-key needs a one-swap neighbour in the set (fixpoint).
- v4: an 8-key needs **at least 3** swap neighbours (`SWAP_MIN`; B below).
- Since 0.7.0 an English form that was a 0.6.5 answer (not a crude or never
  word) also makes its letters growable. It carries GROWABLE without ANSWER,
  is never placed and stays a bonus word, so Bloom reads the flag from all
  words. Without this the 8-keys fall from 4,299 to 752 and wheels repeat.
  The sizes below are those of 0.6.5.
- Next wheels that an answer spells are tried before form-only ones.
- Sizes: 467 / 672 / 1,218 / 2,405 / 4,299 keys (v3, one neighbour: 483 /
  718 / 1,382 / 3,034 / 6,553). `bloom.py` asserts that the flags equal
  `growable()` recomputed. 51 growable keys are themselves
  answer words (`best`, `almost`); the search excludes only the first start
  word, so such a word can still be attached.

**Stage RNG** = `mix(GEN_VERSION, 9, seed, stage)`. `bloomNext(seed, prev)`
needs only the seed and the previous stage, which carries the wheel, the
visible words and the tabu list (last 6 wheels).

**Stage content (attach).**
- `search` at beam 1, one restart, budget 20k ops, from the frozen grid as
  the start state, with the new letter as `must`; at most 2 new words.
  `must` is the multiset difference new wheel − old wheel (for a bridge,
  the larger of its two letters). A new word must contain that letter; a
  duplicate letter may be served by its old copy (S2 n3: the strict rule
  measured 8.7% vs 7.3% breaks over 1,000 runs, so the wording changed, not
  the rule).
- **No word repeats within a run (owner rule, v4).** Every word placed in
  the run, at any stage, is in `used`; `search` never places a word of
  `used` (`ban`), including after it dissolved and after a reset. This
  replaces v3's narrower "not in the same stage" ban (S2 n2). Bonus words
  score once per run: the app passes the run's found set to `classify`
  (§10). `used` is carried in `BloomStage` (§1), not derived.
- A bridge whose added pair contains the dropped letter is plain old + 1
  and is labelled `grow` (S2 n1).
- Caps by wheel length: rank 8k/10k/15k/25k/40k; SCOWL ≤ 50; 3-letter words
  SCOWL ≤ 35; family 2; no near-duplicates.
- Hanging new words are stripped; if the new letter does not survive, the
  attach fails and the grid is unchanged.
- One new word per stage was tried and rejected: one word alone often
  hangs, and breaks rose to 28.7% with 15 resets (before the fix below).

**Invariants, asserted every stage:**
- on every stage, including swaps, dissolves and resets: every old word
  that was not dissolved keeps its letters and cells, even when the wheel
  can no longer spell it, and no dissolved word returns in the same stage
  (S2 n4);
- only new words must be spellable;
- every run is a word, the grid is connected, no word hangs;
- rows ≤ 8 and columns ≤ 10, without transposition.

**Chain per stage:**
1. grow: old + 1, up to 30 candidate wheels, tabu on the last 6;
2. bridge: drop 1, add 2 (still +1 length);
3. swap: drop 1, add 1 (0 times below 8 in v4's 200 × 12, 10×8);
4. **dissolve before 8** (owner-accepted last resort). v4: it retries grow,
   then bridge, then swap candidates. All 14 dissolve stages in 200 × 12
   and 200 × 60 were net grows (old + 1), so no compound "bridge + early
   dissolve" or "swap + early dissolve" was observed
   (`out/v4/dissolve_kinds_*.txt`);
5. terminal reset: a fresh small board, kept only as the never-fail last
   resort. v4: **0 observed in about 21,600 distinct stages** (seeds
   0–999 × 12 stages and seeds 0–199 × 60 stages; the 200 × 12 and 50 × 60
   runs are prefixes of these; `out/v4/resets_*_final.txt`). The trigger is
   reduced, not proven impossible.

**Restart cause (B, v4).** `out/v4/reset_diag.py` replays each reset's
chain. Every v3 reset (seeds 78, 110, 141; v3 rebuilt in the scratchpad
and checked against the v3 digest `3dec4047`) and every v4 reset before the
fixes had the same trigger: a **dead-end wheel** with one or two onward
moves in the growable graph (`afilr`: 1 grow candidate; `deggilrw`: 1 swap
neighbour; `ddeelovv`, `acdiilsu`: 1 after tabu), where every candidate's
attach failed even after the grid dissolved down to its last connected
pair of words. Two minimal fixes, measured:
- *Growth stages:* the dissolve step retried only grow candidates. It now
  retries grow, then bridge, then swap candidates (a chain-table change).
  Growth resets at 1,000 × 12: 1 → 0.
- *8-letter swaps:* long runs then reset at swaps after stage ~50, when the
  no-repeat rule had used up the words around a wheel with 1–2 swap
  neighbours (200 × 60: 3 resets). Requiring 3 swap neighbours for an
  8-key (data, build time): 3 → 0 (2 neighbours: 1). Requiring 2 onward
  keys at every length (measured only at 1,000 × 12, before the dissolve
  retry: 0 resets) cuts the 4-keys from 483 to 111, so it was not taken.

**No-repeat rule and swap floor, measured** (10×8; all with the dissolve
retry; break = growth stage not "old + 1"). Growth happens only in stages
2–5, so growth statistics come from 200 × 12; a 50 × 60 run repeats seeds
0–49 of it and adds only long-run information (resets, repeats):

| Variant | 200 × 12: breaks · early dissolves · resets | Long runs: resets | Stages repeating a word (200 × 12 / 50 × 60) |
|---|---|---|---|
| no-repeat off (v3 ban only), 1 swap neighbour (`out/v4/bloom_noA_*`) | 61/809 (7.5%) · 14 · 3 | 2 in 50 × 60 | 39 / 191 |
| no-repeat on, 1 swap neighbour (`out/v4/bloom_deg1_*`, `resets_200x60_fix.txt`) | 63/800 (7.9%) · 10 · 0 | 0 in 50 × 60; 3 in 200 × 60 | 0 / 0 |
| **no-repeat on, 3 swap neighbours (v4)** | **51/800 (6.4%) · 14 · 0** | **0 in 50 × 60; 0 in 200 × 60** | **0 / 0** |

At 12 stages neither rule moves breaks beyond run-to-run noise (6.4–7.9%).
The no-repeat rule removes 39 and 191 repeating stages; the swap floor
removes the long-run restarts (200 × 60: 3 → 0). It shrinks the 8-letter
keys from 6,553 to 4,299.

At 8 letters the stage is a swap. It first dissolves the oldest word whose
removal keeps the grid connected and every run a word. Words that this
removal leaves hanging dissolve with it (cascade).

| Stage (200 runs × 12, 10×8, v4) | Count | First wheel worked | Dissolved words | Ops p95 / max |
|---|---|---|---|---|
| 4→5 grow / bridge | 189 / 11 | 153 | 0 | 367 / 1.2k |
| 5→6 grow / bridge / dissolve | 189 / 5 / 6 | 175 | 14 | 1.1k / 8.1k |
| 6→7 grow / bridge / dissolve | 188 / 11 / 1 | 175 | 2 | 3.2k / 27k |
| 7→8 grow / bridge / dissolve | 183 / 10 / 7 | 171 | 26 | 7.3k / 145k |
| 8 swap | 1,400 | 1,399 | 2,621 | 7.6k / 20.7k |

Ops now count the whole search (caps scans and metrics too), so they are
not comparable with v1's check counts.

**200 × 12 stages:** 200/200 complete; 0 resets; 0 invariant errors (the
check covers every stage, including "no word placed twice" and "`used`
grows by exactly the added words"); identical digest `179ff3ff` under
`PYTHONHASHSEED` 5 (`out/bloom_h5.txt`); resume from a JSON-saved stage 6
matches the uninterrupted run 20/20. In 240 of 2,200 stages every new word
is spellable from the previous wheel (a duplicate new letter served by its
old copy, n3).

**50 runs × 60 stages:** 50/50 complete, 0 resets, 0 errors; 20/200 growth
stages break the rule (10.0%: 14 bridges, 6 early dissolves); resume from
stage 30 20/20.

**Shared search vs v1's own attach** (S2 m5, measured on the v2 lexicon),
200 × 12, 10×8. Files in
`out/m5/` (`bloom_attach.py` reruns the old attach):

| Bloom attach | 3-letter SCOWL | Breaks | Bridges · early dissolves | Resets |
|---|---|---|---|---|
| own attach (v1 code, oriented) | ≤ 50 | 46 (5.8%) | 29 · 17 | 0 |
| own attach | ≤ 35 | 61 (7.6%) | 36 · 24 | 1 |
| **shared search (shipped)** | **≤ 35** | **65 (8.1%)** | **51 · 14** | **0** |
| shared search | ≤ 50 | 65 (8.1%) | 54 · 10 | 1 |

At the shipped config the two attaches break about equally often (65 vs
61; 200-run noise is a few stages). The shared search dissolves early less
often (14 vs 24) and never reset. The lowest rate measured is the v1
attach without the 3-letter rule (5.8%); taking it costs a second placement
loop and archaic 3-letter words in Bloom. That trade is open for S2 and the
owner (§13). Restarts 2 or length weight 0 in the shared search did not
help (7.5–10.2%, `out/m5/bloom_m5_knobs.txt`, run before the fix below).

S2's 1,000-run rerun (`review-s2/out/v2_bloom1000.txt`) confirms the
choice: 7.3% vs 7.0% breaks, early dissolves 59 vs 117.

**Fix found in review:** the shared search first excluded the candidate
equal to `root`, which for Bloom is the sorted wheel key. The 51 keys that
are words could never attach that word. It now excludes the first start
word. Tier digests at N=50 and all four certified lists are unchanged
(`out/m5/post_fix_50.txt`, `out/m5/certify_cmp.txt`); the Bloom numbers
above are after the fix.

## 9. Build pipeline (`:tools`)

| Step | Inputs | Output | Ships |
|---|---|---|---|
| `lexicon` | SCOWL 2020.12.07 (MIT-like); ENABLE (PD); Google Books V3 counts via hackerb9/gwordlist (CC BY 3.0); LDNOOBW en (CC BY 4.0); dsojevic/profanity-list en.json (MIT, LICENSE file checked, sha256 33962cb4…); `reviewed.tsv` | `lexicon.bin`: 80,199 words (33,396 answers; 79,863 listed bonus; 336 hidden; slurs omitted). Packed estimate ≈ 380 KB: front-coded words + rank 17 bits + SCOWL 3 bits + flags 4 bits. The prototype TSV is 2.05 MB. | yes |
| `lexicon` audit | same | `blocked.tsv` (429 words: 352 block, 77 slur, with origin); `build_report.txt`. **The step fails** if an expansion-only hit in ENABLE has no `reviewed.tsv` line and is inside the answer caps (SCOWL ≤ 50, rank ≤ 40k) or is slur class. | repo |
| `certify` | lexicon + generator | `certified.bin`: word ids per tier (4,012 × 3 bytes ≈ 12 KB) | yes |
| `growable` | lexicon | GROWABLE bit in `lexicon.bin` (second pass over the written lexicon; 467 / 672 / 1,218 / 2,405 / 4,299 keys, 8-keys with ≥ 3 swap neighbours) | yes |
| `dailies` | lexicon + certified + generator | `dailies.bin`: ≈ 3,650 levels × ~50 B ≈ 180 KB; oracle-verified | yes |
| `stats`, `ascii` | generator | distributions, ablation, gallery | no |

**Word policy.**
- **Filter bases:**
  - LDNOOBW;
  - dsojevic (tags `racial` or `lgbtq` → slur, otherwise block);
  - `reviewed.tsv` (slur, block, or allow for false positives).
- **Inflection expansion** keeps real words only, and proposes; review
  decides:
  - `+s`; `+es` only after `s x z ch sh o` (no `heroin` → `heroines`);
  - `+ed +ing +er +ers +y`; a one-syllable CVC base takes only the doubled
    forms (`jap` → `japped`, not `japed`; `tit` → `titter`, not `titer`);
  - e-final: `+d +r +rs −e+ing −e+y`. The `+d` form closes the
    raped/groped/whored gap.
  - y-final: `−y+ies −y+ied`.
  - Every expansion-only hit inside the answer caps needs a `reviewed.tsv`
    line, or the build fails. v2 added 64 lines: 49 block (including
    `anally` and `gypsies`), 8 slur and 7 allow (`peer`, `peers`,
    `bloodied`, `breasted`, `sucked`, `sucking`, `craps`). `chinking` and `gypsy` are
    reviewed as block, not slur, so they stay accepted as hidden bonus
    words.
- **Credit.** Shortlisting aids for the archaic review, not used by the
  build: Wiktionary (CC BY-SA 4.0) and hermitdave/FrequencyWords,
  OpenSubtitles 2018 (CC BY-SA 4.0).
- **Archaic class** (director's finding, v3). `reviewed.tsv` class
  `archaic`: never an answer in any mode, still a listed bonus word, not
  expanded. 113 answer words, reviewed by S1 against the criterion "the
  main modern sense is archaic, poetic or literary, or the word survives
  only in set phrases". The shortlist came from Wiktionary register
  categories combined with OpenSubtitles rank > 5 × Google Books rank,
  plus archaic function words that film dialogue keeps alive (`thee`,
  `thou`), plus 4 found by inspecting the v3 residue (`aery`, `bate`,
  `petard`, `weer`). Neither source is read by the build or shipped: Wiktionary
  (CC BY-SA, `data/dl_wiktionary/`, fetched by `fetch_wiktionary.py`) and
  hermitdave/FrequencyWords 2018 en_50k (content CC BY-SA 4.0, sha256
  `5351ff40…`, `data/dl_subtitles/`) are audit inputs only. Director
  decision: the list is S1's own hand-reviewed selection of uncopyrightable
  facts; the sources get the courtesy credit above.
- **Slur-class review rule (S2 n5).** An expansion-only hit in ENABLE that
  is slur class needs a `reviewed.tsv` line at any rank, because a slur
  is removed from the asset. 19 lines: 11 block, i.e. accepted as hidden
  bonus words because they have an innocent sense (`chinked`, `dyked`,
  `dyking`, `fagging`, `faggoted`, `fagoted`, `fagoter(s)`, `fagoting`,
  `retarder`, `hebes`), and 8 slur. Block, not allow, is consistent with
  v2's `chinking`; allow would have made `chinked` and `fagging` grid
  answers.
- **Answers:** 236 would-be answers are lost to the filter, and 113 more
  to the archaic class (33,509 → 33,396 answers).
- **Bonus:** every ENABLE word except slurs. Blocked non-slur words carry
  HIDDEN: accepted and scored as bonus words, never listed. Slurs are not in
  the asset.
- **Rank:**
  - position over the vocabulary by case-folded Google Books count;
  - case-folding is needed because the source lacks some lowercase forms,
    e.g. `pilgrim`;
  - rarity multiplier (Bloom scoring), in integer `logRank` form (v4):
    `1 + 0.015·max(0, logRank − 60)`: ×1.0 at rank ≤ 1k (logRank 60),
    ×1.3 at 10k (80), ×1.48 at the answer ceiling of 40k (92). ×1.6 is
    unreachable for answers.
- **Sources:** hashes and licence in
  `final-proto/data/dl_gbooks/README.md` (source sha256 `708693e7…`).

## 10. Public `:engine` API

`engine/src/main/kotlin/com/miklushov/wordwisp/engine/Api.kt` already holds
the first part of this API (`Tier`, `Cell`, `Placed`, `Level`, `Trace`, and
`Engine` with `endless`, `daily`, `classify`). FINAL follows it. The rest is
specified here and not yet in `Api.kt`:

```kotlin
// in Api.kt today
class Engine(lexicon: ByteArray, certified: ByteArray, dailies: ByteArray) {
    fun endless(tier: Tier, index: Int): Level                 // never null; a failed certified probe throws
    fun daily(day: Int): Level                                 // decodes dailies.bin
    fun classify(level: Level, traced: String, found: Set<String>): Trace
        // Grid(i) | Bonus | Hidden | Found | None, checked in this order:
        // an unsolved grid word gives Grid(i) even if it is in `found`; otherwise a
        // word in `found` gives Found. In Bloom the app passes the run-wide found
        // set, so a bonus word scores once per run. A word found as a bonus earlier
        // can still become a grid word later (the no-repeat rule covers placed
        // words only); then it is solvable and scores as a grid word.
// to add
    fun shapeErrors(shape: Set<Cell>): List<ShapeError>        // live editor feedback
    fun custom(shape: Set<Cell>, seed: Int): CustomResult      // Filled(Level) | Invalid(errors) | NoFill(region)
    fun bloomStart(seed: Long): BloomStage
    fun bloomNext(seed: Long, prev: BloomStage): BloomStage    // never null (chain §8.2)
}
object ShareCode { fun encode(shape: Set<Cell>, seed: Int): String; fun decode(code: String): Decoded }
const val GEN_VERSION = 1   // with the dictionary version: part of every seed and code
```

**One difference with `Api.kt`.** Its doc comment calls `Level.autoFound`
"indices into words that are solved at start". In this design they are the
fully crossed words (§3.3): they are **not** solved at start; each counts as
found automatically when its last cell fills. The field is right; the
comment should say so. The golden `endless.json` gives `autoFound` for every
level.

Save/resume: a `Level` needs only (mode, seed); `(seed, BloomStage)` is
serialised as is.

Internal only: `Rng`, `Lexicon`, `logRank`, `check`, `search`, `metrics`,
`gates`, `stripHangs`, `assemble`, `CustomFill`, `Bloom`.

## 11. Kotlin size estimate

Line items, unverified (no Kotlin was written). v1 omitted the codecs,
`classify`, save/resume and the ramp (S2); they are added here.

| Component | v1 | v2 | Change |
|---|---|---|---|
| Rng, mix, permIndex, logRank table | 40 | 50 | v4 integer logRank |
| Lexicon: binary codec (front coding, bit unpacking) | – | 70 | added (omitted in v1) |
| Lexicon: key index, spell, inflection test, `classify` | 120 | 130 | `classify` added |
| Variety predicates and caps | 50 | 40 | `plural` removed |
| State, check, put | 110 | 110 | box per tier, `fixed` flag |
| metrics, score, gates, stripHangs | 120 | 115 | `plural` removed |
| Search core | 110 | 115 | start state, `must`, `maxWords` |
| Assembly (normalise, wheel, reveal, D, bonus) | 60 | 60 | |
| Tier table, endless, fallback | 70 | 60 | safety net removed |
| `dailies.bin` codec and version check | – | 50 | added (omitted in v1) |
| Ramp (sawtooth target in the pick) | – | 20 | added (omitted in v1) |
| Custom Grid (shape check, CSP, share code) | 200 | 200 | |
| Bloom (next wheels, attach via search, dissolve with cascade, chain, used set) | 180 | 145 | own placement and strip loops removed; v4 used set |
| Save/resume (Level key, BloomStage serialisation) | – | 40 | added (omitted in v1) |
| API types | 50 | 55 | Trace.HIDDEN, BloomStage.tabu |
| **`:engine`** | **1,100–1,150** | **≈ 1,200–1,300** | |
| `:tools`: lexicon + filter + review checks + archaic class 210, codec writer 40, certify 40, growable 40, dailies 60, stats/ascii 60 | 430 | **≈ 450** | |
| JVM tests reading `golden/` (not counted above) | – | ≈ 150 | v4 |

Prototype, non-blank non-comment lines before `__main__`: `gen.py` 444
(v1 452), `bloom.py` 216 (254 before m5), `custom.py` 213, `build.py` 126.
v3 added no mechanism: the archaic class is data plus one set in the build,
and `ban` is one filter in `search`.

## 12. Executable invariants

Each invariant is checked by `oracle.py` on every bench level unless marked
otherwise.

1. Every run of 2+ letters equals a placed word at its position, and vice
   versa. Words are distinct.
2. The grid is 4-connected and fits the tier box (W ≤ columns, H ≤ rows;
   levels are rendered with W ≥ H).
3. The wheel is the root multiset. The root is in the grid. Every grid word
   is spellable from the wheel.
4. Every grid word is an answer within the tier caps.
   - The root is within the root cap.
   - In a min-length-4 tier, every 3-letter word is fully crossed.
5. hang = 0 in every tier. Bloom: every stage (`bloom.py`).
6. Gates:
   - neff in range, loops ≥ floor, fullx ≤ cap;
   - open: blocks = 0, no side contact, elbow ≤ 0.5;
   - dense: blocks ≥ 1.
7. family, ndup and s3 are within their caps. The counts are recomputed by
   the oracle, but it imports the generator's `near_dup` predicate, so the
   near-duplicate recount is not independent (S2 m12).
8. Reveal cells are crossings, and their count is `(pct·cells+50)/100`.
9. Listed bonus = full scan of BONUS-flag spellable words minus grid words.
   No HIDDEN word is listed, and every spellable HIDDEN word classifies as
   HIDDEN. Checked on the first 50 levels per tier. `selftest.py` checks
   `classify` on a listed, a hidden, a slur (absent from the asset), a grid
   and an unspellable word.
10. Determinism: digests over 500 levels per tier match under
    `PYTHONHASHSEED` 7 (reversed order), 99 and random per process. Bloom
    digests match under `PYTHONHASHSEED` 5.
11. `endless` and `bloomNext` are never null. step ≤ 3. Every certified root
    passes at `PROBE_SEED`.
    - The certify run is the test.
    - The `dailies.bin` version check is specified, not in the prototype.
    - Every expansion-only hit inside the answer caps has a reviewed line
      (the build fails otherwise).
12. ops ≤ 4 × (budget + 5k) (bench). Custom nodes ≤ 2 × 40 × 300 is
    specified, not asserted.
13. Loops: a solid a×b block gives 0 and a ring gives 1. `permIndex` is a
    bijection (`selftest.py`).
14. Custom Grid (`custom.py`):
    - filled runs equal the slot words;
    - `decode(encode(x)) = x`;
    - shifted shape → code → fill gives identical words;
    - single-character substitutions are rejected or harmless (0/24,552
      escapes, exhaustive).
15. Bloom (`bloom.py`):
    - on every stage: old words that were not dissolved are unchanged, no
      word of `used` is placed again, and `used` grows by exactly the added
      words;
    - new words are spellable from the current wheel;
    - every stage is connected, every run is a word, no word hangs, and
      rows ≤ 8 and columns ≤ 10 without transposition;
    - the lexicon's GROWABLE flags equal `growable()` recomputed (assert);
    - a stage saved as JSON and resumed continues identically (20/20).

## 13. Required CONCEPT.md edits, and open risks

The owner and director decisions are final; no owner question is open.
CONCEPT.md was **not** edited. These are the edits the decisions require
(line numbers as of commit `b769c55`):

| # | CONCEPT.md place | Current text | Replace with |
|---|---|---|---|
| C1 | Bloom, l. 75–77 | "The new wheel is a word one letter longer whose letters contain the previous ones." | "The new wheel is a word one letter longer whose letters contain the previous ones. When no such word fits the grid, the stage may drop one old letter and add two (still one letter longer), and as a last resort the oldest part of the grid may dissolve before 8 letters (about 6–8% of growth stages in prototype runs). A new letter that duplicates an old one may be used through either copy. No word is placed twice in one run, and a bonus word scores once per run." |
| C2 | Bloom, l. 78–80 | "…and the oldest part of the grid dissolves, so the grid always fits the screen." | add: "Bloom's grid is at most 10 columns × 8 rows and never rotates." |
| C3 | Difficulty table, l. 205 | Wheel letters "4–5" | "5" (no 4-letter wheel: it cannot meet the Easy gates) |
| C4 | Difficulty table, l. 206 | Grid words "3–5" | "4–7" |
| C5 | Difficulty table, l. 207 | Minimum word length "4" | "4 (3-letter words only as fully crossed glue in dense blocks)" |
| C6 | Difficulty table, l. 208 | Word rarity "top ~5k" | "top ~12k (and the root word within ~12k)" |
| C7 | Level generator, step 3, l. 229–230 | "Words that are offensive, proper nouns, or abbreviations are excluded." | "Words that are offensive, archaic or literary (reviewed list), proper nouns, or abbreviations are excluded. A word whose every letter is a crossing is found automatically when its last cell fills; it earns no Bloom points." |
| C8 | Invariants, l. 250 | "The layout fits the maximum grid size." | "The layout fits the tier's box: 9 columns × 7 rows for Easy, Medium, Hard and Custom Grid; 10 × 8 for Expert. No word hangs (one crossing, at its first or last letter)." |
| C9 | Words, l. 280–281 | "Matching words are never grid words and are not shown as bonus words." | "Matching words are never grid words and are not shown as bonus words. Slurs are rejected; other filtered words are accepted and scored as bonus words but never listed. Archaic or literary words (reviewed list) are never grid words but are listed bonus words." |
| C10 | Words, after l. 281 | – | "Archaic or literary words are our own hand-reviewed selection, recorded in the reviewed in-repo list. Wiktionary and an OpenSubtitles frequency list were used only as shortlisting aids; neither is read by the build or ships." |

**Risks:**
1. **Easy variety.** 283 certified roots give 444 distinct grids in 500
   levels, with one loop per level. Each Easy root recurs about 3.7
   times over ten years of dailies.
2. **Archaic list (kept as reviewed, director 2026-11-29).** It may still
   miss a word; debatable inclusions (`alas`, `unto`, `steed`, `damsel`,
   `thrice`, `nay`, `naught`, `morrow`) stay.
   Remaining book-register words (ides, rhea, lire, pis) are not archaic
   and stay.
3. **Anagram pairs in dense tiers.** Family 2 allows pairs such as
   scarlet/cartels. Family 1 in dense tiers is not measured.
4. **Custom variety** (v1 `out/v1/custom_variety.txt`, not rerun). A
   re-roll often gives the same puzzle.
5. **Kotlin speed NOT RUN.** Python worst case: about 3.0 s for the whole
   Expert chain in 10×8 (1.66M ops; bound 2.42M).
6. **Expert range in practice.** Most Expert levels have 10–12 effective
   words; 13–14 are rare (S2 observation). More would need a larger box.
7. **Not run:** ramp/sawtooth, Daily second-day rule, D calibration,
   `dailies.bin`, Kotlin line counts.

## 14. Reproduce

```
cd design/generator/final-proto
python3 -I -B build.py && python3 -I -B certify.py
# fetch_wiktionary.py is not part of the chain: it hits a live API and would
# overwrite the snapshot the archaic review used (data/dl_wiktionary/README.md)
sh run_all.sh        # selftest, bench 500 x3 (determinism), custom, bloom variants, ablation,
                     # gallery, Bloom restart diagnostics, golden outputs (golden.py)
python3 -I -B audit.py > out/audit.txt
```

## 15. Changelog v1 → v2 (S2 review and owner decisions)

Each S2 item, the verdict, and the evidence. "S2 lists" means
`review-s2/out/v_joint/` and `v_joint108/`.

| Item | Verdict | Evidence | Change |
|---|---|---|---|
| M1 pick ignores size | **accept** | `audit.py`: at the floor 341/312/293/399 → 138/41/87/225; Easy grids 389 → 455 | pick by `score + neff` (§2.3) |
| M2 inflection blocks real words | **accept**, all three rules | own diff of `blocked.tsv`: 442 → 430, same unblocked/newly blocked words as S2; rule 3 fired on 62 hits, then on `gypsies` (a reviewed `gypsy` line expanded) | narrowed `forms()`; build fails on unreviewed hits; 64 reviewed lines (§9) |
| M3 flags cannot hide | **accept** | `selftest.py`: classify → HIDDEN for `shit`, NONE for `retard`; oracle: hidden never listed (first 50 levels per tier) | flags A/B/H/G; slur rows omitted (93 → 0) |
| M4 Bloom ignores orientation | **accept** | own rerun, old attach, v2 lexicon: oriented 9×7 14.0%, 10×8 5.8% (S2: 13.9%, 5.6%; `out/m5/bloom_attach_base.txt`) | `check(tier.fixed)`; stage check oriented and tests connectivity |
| m1 determinism label | **accept** | `-I` ignores `PYTHONHASHSEED` | reruns without `-I` under 7 and 99 (§7) |
| m2 D separation by construction | **accept** | S2's numbers; not rerun | §5 reworded |
| m3 one near-dup cap | **accept** | lists identical to S2's joint run (which has `ndup 0`, `plural` off) | `plural` deleted |
| m4 archaic glue | **accept, extended to Bloom** | `ere` 53 → 0 (`out/audit.txt`); Custom kept out (S2: `block 3x3` 20 → 0); Bloom with the shared search: 65 vs 65 breaks, 0 vs 1 reset (`out/bloom.txt` vs `out/bloom_scowl3_50.txt`). With the old attach it cost 61 vs 46 breaks | `scowl3 = 35` in tiers and Bloom |
| m5 Bloom duplicates search | **accept** | tier digests identical at N=50; at the shipped config breaks 61 → 65 of 800 (noise), early dissolves 24 → 14, resets 1 → 0; `bloom.py` 254 → 215 lines; one wart found and fixed (wheel key excluded as a word), certified lists unchanged (`out/m5/`) | `attach` calls `search` |
| m6 dead safety net | **accept** | argument only (same integer code and StrictMath) | deleted; failed probe throws |
| m7 Bloom state | **accept** | resume from a JSON stage 20/20 (`out/bloom.txt`, `out/bloom_long.txt`) | `BloomStage.tabu`; `bloomNext(seed, prev)` |
| m8 op spec incomplete | **accept** | `gen.py` increments listed | §2.2 lists all; Kotlin is normative |
| m9 daily pair ramp | **accept** | NOT RUN | §2.5 |
| m10 Easy variety | **accept** | Easy certified 241 → 293 | Easy `root_rank` 12k |
| m11 4-letter wheel reason | **accept** | `minc` 6 > 5 sub-keys | §4.1 reworded |
| m12 reuse items | **accept** | Custom caps read from `TIERS["hard"]`; oracle note; version wrap documented | §8.1, §12 |
| Owner: Expert 10×8, 10–14 | applied | certified lists identical to S2's (`cmp`), then re-certified on the v2 lexicon: 1,933/4,228 | tier `box` field |
| Owner: Bloom box by measurement | applied | §8.2 table | Bloom 10×8 fixed |
| Advisor (S1): save/resume, hidden-word oracle | applied | §12 items 9, 15 | |

Generator-only deltas were applied first and certified on the v1 lexicon:
all four lists are byte-identical to S2's joint lists
(`out/certify_oldlex.txt`). The v2 lexicon then changed them slightly
(Easy 292 → 293, Medium 734 → 735, Hard 1,129 → 1,134, Expert
1,924 → 1,933).

## 16. Changelog v2 → v3 (S2 round 2, director's archaic finding)

| Item | Verdict | Evidence | Change |
|---|---|---|---|
| n1 bridge that is old + 1, wrong `must` | **accept** | `must` = max of the multiset difference new − old; a bridge that re-adds the dropped letter is labelled `grow`. New counters in `bloom.py`: bridges that are old + 1: 0; stages whose new words miss the must letter: 0, in all Bloom runs (`out/bloom*.txt`) | §8.2 |
| n2 dissolved word returns in the same stage | **accept** | S2: re-adds 201 → 0 at equal breaks over 1,000 runs. Mine: with the ban 0 frozen errors; a copy without it trips the new check 50 times in 200 × 12 (`out/v3/bloom_noban.txt`) | `ban` filter in `search` |
| n3 duplicate `must` letter | **accept S2's recommendation: reword, keep the rule** | S2: strict rule 8.7% vs 7.3% breaks; measured here: 275/2,200 stages have only old-copy spellable new words (`out/bloom.txt`) | §8.2 wording |
| n4 frozen check skips most stages | **accept** | check now runs on every stage, `old − dissolved ⊆ new` plus "no dissolved word re-added" (resets exempt from the second half: a fresh root may equal an old word): 0 errors in 200 × 12, 9×7, 50 × 60 | `bloom.py` main, §12.15 |
| n5 slur-class expansion hits unreviewed | **accept** | the extended rule failed the build on 19 hits; reviewed: 11 block (hidden), 8 slur (list in §9). A first pass used allow, which made `chinked` and `fagging` answers (answer count 33,398 instead of 33,396); corrected | build rule, 19 `reviewed.tsv` lines |
| n6 §13 stale | **accept** | – | §13 lists CONCEPT edits C1–C10; no open owner question |
| nit `pool[root]` dead | **accept** | deleted; tier digests at N=50 identical before/after all v3 code edits (`out/v3/pre_nits_50.txt`, `post_nits_50.txt`) | `gen.py` |
| nit `rebuild` double `n3` | **accept** | `rebuild` resets `nd` and `n3` | `bloom.py` |
| nit stale `run_all.log`; probe "throws" | **accept** | `run_all.log` regenerated by the v3 run; `endless` now raises on a failed probe; bench and ablation report it as EMPTY | `gen.py`, `bench.py`, `ablate.py` |
| Director: archaic/literary grid answers | **confirmed and measured; cause partly supported; fixed with data only** | see below | `reviewed.tsv` class `archaic` (113 words) |

**Archaic finding.**
- *Finding confirmed and measured; cause partly supported.* Google Books
  ranks `thou` 1,390, `thy` 1,423, `thee` 1,968, `thence` 3,036, `ere`
  5,407, `fro` 8,337 and `ire` 10,343, all inside the Easy/Medium caps, and
  SCOWL rates them common (20–35), so neither gate catches them. Books
  overweights some of them against modern speech (OpenSubtitles rank:
  `thence` 36,974, `ire` 41,570, `fro` 22,435, `whence` 20,837), but not
  `thou` (2,322) or `thee` (2,599), which film dialogue keeps alive. The
  early-vs-recent-years Books comparison is NOT RUN: the local counts have
  no per-year split, and the SCOWL release has no archaic category.
- *Criterion.* The S1-reviewed `archaic` list. Definition: the word's
  main modern sense is archaic, poetic or literary, or it survives only in
  set phrases. The shortlist came from Wiktionary register categories ∧
  OpenSubtitles rank > 5 × Books rank (within the answer caps), plus seed
  function words. It was built without looking at the bench grids, except
  the 4 words added after inspecting the v3 residue. The 797-word
  automatic shortlist is `out/v3/archaic_shortlist.txt`. Wiktionary categories
  alone are unusable: they include `and`, `this`, `can` through
  sense-level labels.
- *Before / after*, 500 levels per tier, reviewed list (`audit.py`;
  before = v2 levels, `out/v3/archaic_before_v2bench.txt`):

  | Tier | Before: grid answers (levels) | After |
  |---|---|---|
  | Easy | 24 (24): ire, fro, unto, thee, thou, nigh | 0 |
  | Medium | 36 (35): ire, fro, ado, nay, thou, thee, thence, unto, smote | 0 |
  | Hard | 63 (60): ire, ado, thy, thee, steed, lief, … | 0 |
  | Expert | 71 (64): sere, ire, steed, repast, smite, … | 0 |

  After is 0 by construction (an archaic word is not an answer). Delivery
  stays 500/500 with 0 oracle errors in every tier. The cost: certified
  roots 293 → 284 (Easy), 735 → 729, 1,134 → 1,123, 1,933 → 1,844;
  distinct Easy grids 455 → 448. Custom fill rates are unchanged (15
  shapes 20/20, lattice 0/20). Bloom resets: §8.2 (3 per 200 × 12, cause not isolated).
- *Needs the director's audit, both ways.* The list may miss words (only
  a shortlist was reviewed) and may over-include: `alas`, `unto`, `steed`,
  `damsel`, `thrice`, `nay`, `naught` and `morrow` are debatable. Each
  removal costs answers; together the list cost Expert 89 certified roots.
- *Not caught by design:* book-register but modern words (rhea, ides,
  lire, pis, ecru) stay. The automatic shortlist criterion is too noisy to
  serve as a measure: it flags 534 v2 grid answers and still 476 in v3,
  mostly modern formal words such as `rate`, `ore`, `act`
  (`out/v3/archaic_shortlist_check.txt`).

## 17. Changelog v3 → v4 (owner rule, restarts, float exactness, golden)

| Item | Result | Evidence |
|---|---|---|
| Director: archaic list | kept as reviewed | §9 |
| Director: licence | the list is S1's own hand-reviewed selection; Wiktionary and OpenSubtitles get a courtesy credit (§9); neither is read by the build | `build.py` reads neither (`grep dl_wiktionary build.py` and `grep dl_subtitles build.py` print nothing) |
| A. No word repeats in a Bloom run | `BloomStage.used` (carried); `search` bans it; also covers resets | §8.2 table: 0 repeating stages (39 and 191 without it); breaks 7.9% vs 7.5% at 200 × 12 with equal code (noise level) |
| B. Bloom restarts | cause found: dead-end wheels; dissolve step retries all candidate kinds; 8-keys need ≥ 3 swap neighbours | 0 observed in about 21,600 distinct stages (`out/v4/resets_*_final.txt`); reduced, not proven impossible; diagnostics `out/v4/reset_diag.py` |
| C. Float exactness | integer `logRank` replaces all 4 transcendental calls (`gen.py` 2, `custom.py` 2) | §1; equality with `floor(20·log10 r)` for r ≤ 99,999; grep in §1 |
| D. Golden outputs | `golden.py` → `golden/` (7 files, about 225 KB); Bloom seeds 0, 3, 8 cover grow, bridge, early dissolve and swap8 | byte-identical under `PYTHONHASHSEED=31` (`out/v4/golden_determinism.txt`); format §18 |
| E. API | §10 follows `Api.kt` (`classify(level, traced, found)`); `BloomStage.used`; one comment difference (`autoFound`) stated | §1, §10 |

v4 reruns everything (integer `logRank` changes the search): certified
283 / 732 / 1,133 / 1,864; 500/500 per tier, 0 oracle errors, identical
digests under hash seeds 7 (reversed), 99 and random; Custom fill rates
unchanged (15 shapes 20/20, lattice 0/20; 0/24,552 code escapes);
reviewed-archaic grid answers 0.

## 18. Golden reference outputs (`final-proto/golden/`, `golden.py`)

Kotlin tests load these files and compare field by field. All JSON is
written with sorted keys and no spaces. Floats are Python `repr` (shortest
round-trip), so parsing them gives the identical `Double`. 64-bit values
are unsigned decimal integers (Kotlin: `ULong`, or `Long` compared through
`toULong()`). Coordinates are `[r, c]`; a placed word is
`[word, r, c, dir]` with dir 0 = across, 1 = down.

| File | Content |
|---|---|
| `vectors.json` | `rng`: for 5 seeds, the first 5 `next()`, then (fresh) `below(n)` for n = 1, 2, 7, 1000, 2⁴⁰ in sequence, then (fresh) 3 `unit()`. `mix`: parts → value. `perm_index`: (n, salt) → first ≤ 12 values. `log_th`: the 99-entry table; `log_rank`: samples. `sub_keys`: word → sorted sub-multiset keys (min length 3, in generation order). `crc8`: (value, nbits) → crc. |
| `lexicon.json` | word count; count per flag string (`AB`, `ABG`, `B`, `H`); answer count; `answers_sha256` over the sorted lines `word\trank\tscowl\tflags` joined by `\n` (no final newline); sha256 of `lexicon.tsv`; growable keys per length; `log_th`. |
| `certified.json` | tier → certified roots in list order (the order `permIndex` indexes). |
| `endless.json` | first 50 Endless levels per tier: `tier`, `index`, `seed` (the seed that succeeded), `wheel` (shuffled), `root`, `words` (normalised, transposed), `reveal`, `autoFound` (indices of fully crossed words), `difficulty`, `step`, `ops`, plus `grid` rows, `metrics` (all §3 metrics) and `score` for debugging. |
| `custom.json` | 20 fills: `shape` name, `cells`, `seed`, `result`. A fill has `ok`, `root`, `wheel_len`, `strict`, `slots` (`[dir, cells]`), `words`, `tried`, `nodes`, `ops`, `code`; the lattice case has `ok: false`, `reason`, `region`, `wheel_len`, `tried`, `nodes`, `code`. |
| `bloom.json` | 3 runs (seeds 0, 3, 8) × 20 stages: every stage record (`stage`, `kind`, `wheel`, `added`, `dissolved`, `words`, `tabu`, `used`, `ops`, `tried`). |
| `sharecode.json` | `pairs`: cells + seed → `code` → decoded fields; `rejected`: corrupted codes and the error each must raise. |

### From 0.7.0: engine regression pins

`vectors.json` and `sharecode.json` stay Python contracts. `lexicon`,
`certified`, `endless`, `custom` and `bloom` are written by the Kotlin
engine and only guard against accidental change. No second implementation
reproduces levels, certification, Custom fills or Bloom stages any more.
After `:tools:run`, rewrite them with this command (both languages):

    WRITE_GOLDENS=1 sh ./gradlew --no-daemon :engine:test --tests '*WriteGoldens' --rerun

0.7.0 (generator 2) also removes the letters open at the start, applies
the lists in `tools/data/grid/` and `tools/data/inflections.tsv`, and adds
rare words on Hard and Expert (`Rules.rare`, `Rules.rareBonus`). Sections
above describe the earlier rules where they differ.

## 19. Changelog v4 → v5 (S3 gameplay, owner decisions 2026-11-30)

- Reject the reviewed slurs ABO/ABOS and the clippings BRO/BROS.
- Obvious answers meet the tier's spelling-list cap and minimum slot
  length, with rank at most 12,000 at length 5+ and 5,000 at length 3–4.
  Every obvious 5+ word and at least two thirds of all obvious words must
  be placed. Medium retains a full-wheel answer.
- Drop loop minimums in all tiers. The loop metric still rewards layouts
  in the search score. The other layout gates remain.
- Effort E sums the position of the rarest required word of each length
  in frequency order among spellable listed words and required answers.
  Auto-found words are excluded. Unranked words sort last and ties sort
  alphabetically. E is the difficulty field for newly generated Endless
  and Daily levels and orders the certified roots into five ramp phases.
- Endless indices 0–9 use phase `min(i / 2, 2)` with integer division.
  The first ten use the lowest-probe-E roots whose certified grids include
  every obvious answer. The phase target may change their layouts only
  when the new grid keeps full coverage and stays within the probe effort.
  Their displaced roots fill the vacated slots, keeping the first cycle
  free of repeats. The regular sawtooth targets the tier's effective word
  count range in four equal steps.
- Daily draws keep their weekday tiers and salt. Within each Mon/Tue,
  Wed/Thu and Fri/Sat pair, put the higher-E draw second. Ties stay in
  draw order. Published records are append-only. Across weekday tiers,
  the scheduler compares letter multisets, prioritizes scarce pools for
  shared wheels, and chooses the least recently used wheel when every
  eligible wheel has appeared. New repeats are at least 60 days apart
  after pair ordering.
- Bloom attach uses rank weight 0.1. Tier searches keep 0.015.
