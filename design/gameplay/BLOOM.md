# Bloom: more words per stage, logarithmic difficulty (S4)

Base: HEAD `3030d9c`, prototype pinned in `design/gameplay/scratch/bloom/`.
`gen.py`, `bloom.py`, `oracle.py` and `lexicon.tsv` are byte-identical to
`final-proto` (`SHA256.txt`), and `genb.py` = `gen.py` + a `min_new` knob.
`eqy.py` shows that the variant harness `bloomy.py` reproduces the shipped
`bloom.py` exactly at its defaults. **M** = measured in this study.
**U** = unmeasured (arithmetic, assumption, or a figure that needs a device or
a playtest).

## Current growth rule

Growth stages add two or three words with a wheel below eight letters.
Bloom tries the full chain of wheel changes and dissolves at this minimum
before retrying the chain with a minimum of one. If that pass also fails,
the run continues on a fresh board of unused words. Russian Bloom uses
a start rank cap of 12,000 and answer caps of 17,000, 25,000, 32,000,
40,000 and 40,000 for wheel lengths four through eight. Its wheels can
reach the main eight-letter swap network through growth and bridge
moves. During growth, Bloom prefers Russian layouts that can still add
two words at the next wheel length without dissolving the grid.

## Current HP restore rule

At stage `s`, a grid word of length `L` restores
`min(1, 0.75 + 0.1 × (L − 3)) / (1 + 0.6 × ln(s))` bars. A bonus word from
the current language's main answer list restores 50% of that amount.
Other accepted bonus words, including hidden forms, restore 30%. A word
found earlier as a bonus restores the full grid amount when traced in
its slot. The bar caps at 100%, and the HUD shows the amount actually
restored. Drain is `(1 + 2.5 × ln(s)) / 300` bars per second.

| Grid word length | Stage 1 | Stage 5 | Stage 10 | Stage 20 |
|---|---:|---:|---:|---:|
| 3 | 75.0% | 38.2% | 31.5% | 26.8% |
| 4 | 85.0% | 43.2% | 35.7% | 30.4% |
| 5 | 95.0% | 48.3% | 39.9% | 34.0% |
| 6–8 | 100.0% | 50.9% | 42.0% | 35.7% |

A three-letter word at stage 1 takes the bar from 20% to 95%, making early
recovery generous. The logarithmic divisor reduces gains most quickly
in the early stages, then tapers as the logarithmic drain continues to rise.

## 0. Recommendation from the S4 study

The simulations and implementation notes below describe the earlier
fixed-restore rule used in the S4 study.

| Lever | Now | Proposed |
|---|---|---|
| New grid words per stage | at most 2 (mean 1.6–1.8; 25–43% of stages add one word) | growth stages (1–5): at most 3, at least 1. 8-letter swaps: at most 4, at least 2 for stages 6–15 and at least 3 from stage 16. If a swap stage cannot meet its minimum anywhere in the chain, the chain reruns once at minimum 1. Mean words per stage rise 2.4 → 2.9 → 3.4. Costs: 11% of stages 2–5 still add one word (shipped: 25%), and early dissolves rise from 15 to 40 per 800 growth stages (fallbacks 7.2% → 11.2%) |
| Wheel length | 4 → 8 over stages 1–5, then swaps | unchanged (the log-length schedule was measured and rejected, §1.3) |
| Drain (bar per second) | `1.08^(s−1) / 45` | **`(1 + 2.5 ln s) / 300`** |
| Restore | `0.03 L`, bonus × 0.5 | **`0.1 (L − 1)`, bonus × 0.5**: a fixed share of the bar at every stage |
| Grid word already found as a bonus word earlier in the run | solves the slot but restores **nothing** (`scored = false`) | restores HP (no points, so a word still scores once per run) |
| Start HP | 1.0 | 0.5, so the first words visibly fill the bar (U: feel) |
| Points | unchanged | unchanged. Points per minute rise with stage (§2.4) |

Model player, 200 runs (**M** on the model, with skill speeds anchored
**U**). Each cell gives the stage reached as median (p10–p90), the score as
p10/p50/p90, and the run minutes as the median:

| | Beginner | Good | Expert |
|---|---|---|---|
| Now (shipped generation and HP) | 3 (2–4) · 100/200/365 · 1.2 min | 5 (3–7) · 255/550/1,095 · 1.6 min | 6 (4–9) · 640/1,235/2,195 · 2.1 min |
| Proposed | **7 (5–10)** · 1,210/2,315/4,225 · 12 min | **20 (15–28)** · 9,815/17,355/29,600 · 37 min | **82 (54–119)** · 107k/229k/462k · 103 min; 4/200 still alive at 150 |

## 1. Words per stage (a)

### 1.1 Variants, 200 runs × 40 stages (M)

`fallback` = growth stage that is not plain old + 1 (bridge, early dissolve,
reset). `cross` = share of new words that share a cell with a pre-existing
word.

| Variant (`out/`) | New words: start · 4→5 · 5→6 · 6→7 · 7→8 · 8-swap | 1-word stages at 8 | Fallback | Resets | Dissolved per 8-swap | Cross | Ops/stage p95 · max |
|---|---|---|---|---|---|---|---|
| shipped, max 2 (`runs_base`) | 2.33 · 1.73 · 1.79 · 1.73 · 1.75 · 1.64 | 36% | 7.2% | 0 | 1.67 | 83% | 7.3k · 111k |
| hard min 2, max 4 (`runs_m4n2`) | 3.48 · 3.08 · 3.16 · 2.88 · 2.83 · 2.78 | 0% | 26.4% | 0 | 2.86 | 64% | 26k · 613k |
| hard min 3, max 4 (`runs_m4n3`) | 4.30 · 3.46 · 3.51 · 3.44 · 3.39 · 3.43 | 0% | 47.3% | 0 | 3.52 | 62% | 41k · 781k |
| soft min 2 (retry the candidate at 1), max 3 (`y_s23`) | 2.65 · 2.38 · 2.52 · 2.50 · 2.23 · 1.99 | 31% | 12.8% | 0 | 2.03 | 71% | 23k · 700k |
| soft min 2→3 at 8 letters, max 3→4 (`y_s23_34`) | 2.65 · 2.38 · 2.52 · 2.50 · 2.75 · 2.16 | 37% | 12.2% | 0 | 2.19 | 66% | 32k · 704k |
| log2 wheel length, swaps dissolve first (`y_log_s23_34`) | 2.65 · 2.38 · 2.38 · 2.19 · 1.92 · 2.16 | 37% | 20.0% | **3** | 2.20 | 66% | 30k · 615k |
| log2 wheel length, swaps attach first (`y_log_s23_34_att`) | 2.65 · 2.37 · 2.39 · 1.87 · 1.96 · 2.18 | 35% | 37.8% | **4** | 2.29 | 64% | 72k · 691k |
| strict crossing: every new word shares a cell with an old word, with the proposed schedule (`y_g13r234cross`) | 2.33 · 1.07 · 1.09 · 1.21 · 1.37 · 2.52 | 20% | 39.1% | **35** | 2.50 | 100% | 120k · 1.57M |
| **proposed** (`y_g13r234v2`) | **2.58 · 2.23 · 2.49 · 2.53 · 2.19 · 3.26** | **0%** | **11.2%** | **0** | 3.30 | 63% | **30k · 400k** |

Two findings:
- The 10×8 box binds, not the search. By 7→8 every multi-word variant sits
  at about 12–13 visible words and 36–40 cells. A hard minimum during growth
  raises fallbacks to 26–47%. A soft minimum during growth gains little over
  "at most 3, at least 1" (mean 2.4 vs 2.4) and costs a second mechanism.
- At 8 letters a dissolve happens every stage by design, so a hard minimum
  costs only churn (dissolved per stage ≈ added per stage). A per-candidate
  soft minimum instead leaves 31–37% one-word stages. The minimum is
  therefore hard at 8 letters, and the chain-level rerun at 1 keeps the
  never-fail guarantee.

### 1.2 The proposed schedule over long runs, 200 × 150 (M)

| Stages | New words mean | 1/2/3/4 words | Dissolved | Visible p50 | Ops p95 · max |
|---|---|---|---|---|---|
| 1 | 2.58 | 0/54/34/12% | 0 | 2 | 190 · 466 |
| 2–5 | 2.36 | 11/41/47/0% | 0.12 | 8 | 16.5k · 400k |
| 6–15 | 2.86 | 0/39/35/25% | 2.91 | 11 | 26.5k · 54k |
| 16–40 | 3.42 | 0/0/58/42% | 3.46 | 10 | 32.1k · 87k |
| 41–150 | 3.41–3.42 | 0/0/58–59/41–42% | 3.43 | 10 | ≤ 31.7k · 98k |

- 30,000 stages had 0 invariant errors and 0 resets. Every stage used the
  new letter, and no word repeated within a run. The chain-level rerun at
  minimum 1 fired 6 times (counted directly).
- The shipped generator had **2 resets** in the same 200 × 150 (after stage
  60). FINAL measured only up to 60 stages.
- Words per stage rise as a step that is roughly logarithmic: about 2.4 at
  stages 1–5, 2.9 at 6–15, 3.4 from 16.

### 1.3 Rejected or open

- **Log-length wheel** `min(8, 4 + ⌊log2 s⌋)`: 3–4 resets per 200 × 40, and
  swaps on 5–6-letter grids dissolve about 2 of 5–8 visible words per stage.
  Rejected.
- **"Every new word crosses the old grid"**: measured and rejected (M, the
  `cross` row in §1.1). With it, 82% of stages 2–5 add a single word,
  visible words drop to 4–6, fallbacks reach 39%, and there are 35 resets
  in 200 × 40. Even the shipped generator meets it for only 83% of new
  words (proposed: 65%). The other new words cross a new word, which
  crosses the old grid.
- **Latency (U).** Ops per stage are 4× at p95 (30k vs 7.3k), and the worst
  case is 400k at 7→8 (shipped worst case: 111k). Device ms are not
  measured. Generate `bloomNext` off the main thread while the stage-clear
  animation plays.

## 2. HP economy (b)

### 2.1 Model player (M on the model; its constants are U)

Script: `hpsim.py`. It replays the generated runs through the effort model
E, made rule-aware:
- **Order of attempts.** Per stage the player tries valid listed words
  (answers + listed bonus words) that have not been found in the run. Only
  lengths of unsolved slots count. Words with the new letter come first,
  then known before unknown words (rank above the skill's vocabulary or
  unranked), then frequency order.
- **Effect of an attempt.** Every attempt is a valid word: a grid word solves
  its slot (and any slot that its letters complete), and any other word is a
  bonus word. A grid word found earlier as a bonus word is re-traced.
- **Attempt time.** `a × (1 + 0.5 clamp(log10 rank − 3, 0, 2)) × lognormal(σ 0.35)`,
  plus 2 s of reading per stage.
- **Rules.** Drain, flow, points and the stage clear follow `BloomRun.kt`.

| Skill | `a`, s per valid word (U anchor) | Vocabulary |
|---|---|---|
| Beginner | 6.0 | rank ≤ 10k |
| Good | 3.6 | rank ≤ 25k |
| Expert | 2.4 | all |

- **Crossings ignored.** The player does not use crossing letters, so the
  model is pessimistic for real players.
- **Speeds are anchors, not data.** `a` is a free parameter, so §2.3 shows
  ±15% and ±30%.

### 2.2 Formulas (proposed)

- `drain(s) = (1 + 2.5 ln s) / 300` bar per second. Equivalently, HP is
  measured in stage-1 seconds: the bar holds 300 and drains `1 + 2.5 ln s`
  per second.
- `restore(L) = 0.1 (L − 1)` of the bar (30 s per letter after the first,
  in stage-1 seconds), × 0.5 for a bonus word. It is the same share of the
  bar at every stage, so each word's gain looks the same throughout the run.
- **Minimum gain**: a 3-letter bonus word gives **10% of the bar** (now
  4.5%). A 3-letter grid word gives 20%, a 5-letter grid word 40%, an
  8-letter grid word 70%.

| Stage | 1 | 2 | 3 | 5 | 10 | 20 | 40 | 80 | 150 |
|---|---|---|---|---|---|---|---|---|---|
| Full bar now (s) | 45 | 41.7 | 38.6 | 33.1 | 22.5 | 10.4 | 2.2 | 0.1 | 0.0 |
| **Full bar proposed (s)** | 300 | 110 | 80 | 60 | 44 | 35 | 29 | 26 | 22 |
| 3-letter bonus word, seconds bought now | 2.0 | 1.9 | 1.7 | 1.5 | 1.0 | 0.47 | 0.10 | 0 | 0 |
| **3-letter bonus word, seconds bought proposed** | 30 | 11 | 8 | 6 | 4.4 | 3.5 | 2.9 | 2.5 | 2.2 |
| 5-letter grid word, seconds bought proposed | 120 | 44 | 32 | 24 | 18 | 14 | 12 | 10 | 8.9 |

- **Stage 1 is a warm-up, generous by design.** Drain grows fastest early
  (×2.7 from stage 1 to 2), then slowly: ×1.25 from 10 to 20, ×1.2 from 40
  to 80.
- **Bonus farming is no exploit.** From stage 20 a 3-letter bonus word buys
  ≤ 3.5 s, which is about one think-and-trace. Bonus words score and restore
  once per run, and the bar is capped, so they buy time but never clear a
  stage.

### 2.3 Simulated distributions (M on the model), 200 runs × 150 stages, proposed generation

Each cell gives the stage reached (p10/p50/p90), then the score p50 and the
run minutes p50.

| Rules · speed `a` | Beginner | Good | Expert |
|---|---|---|---|
| current HP · ×1 | 2/3/4 · 190 · 1.2 min | 3/4/5 · 500 · 1.6 min | 4/5/7 · 985 · 2.1 min |
| current HP · ×1, shipped generation | 2/3/4 · 200 · 1.2 min | 3/5/7 · 550 · 1.6 min | 4/6/9 · 1,235 · 2.1 min |
| current HP · ×0.7, shipped generation | 3/4/6 · 405 | 4/6/9 · 1,110 | 6/8/12 · 2,590 |
| **proposed · ×1** | **5/7/10 · 2,315 · 12 min** | **15/20/28 · 17,355 · 37 min** | **54/82/119 · 228,845 · 103 min** (4 alive at 150) |
| proposed · ×0.85 | 6/9/13 | 22/32/47 | 122/151/151 (150 alive) |
| proposed · ×1.15 | 5/6/8 | 10/15/19 | 33/47/66 |
| proposed · ×0.7 | 10/14/19 | 47/67/98 | 151/151/151 (199 alive at 150) |
| proposed · ×1.3 | 4/5/7 | 8/11/15 | 21/29/42 |
| proposed, but no HP for grid words found earlier as bonus | 5/7/9 | 12/17/22 | 37/53/71 |
| proposed HP on the shipped 1–2-word generation | 6/9/14 · 10 min | 17/25/36 · 24 min | 63/88/132 · 56 min |

- **Steep dependence on speed.** With a logarithmic drain, the stage
  reached grows exponentially with player speed. ±15% speed moves the good
  player between 15 and 32. This is the intended "experts go far" shape,
  but it makes calibration matter.
- **Tuning knob.** Tune with one constant after the playtest. Both
  constants scale the drain at every stage (M):

  | Change | Beginner (median) | Good (median) | Expert (median) |
  |---|---|---|---|
  | slope 2.5 → 2 | 9 | 35 | 151 |
  | slope 2.5 → 3 | 6 | 14 | 42 |
  | 300 → 250 | 6 | 13 | 40 |
  | 300 → 360 | 9 | 33 | 151 |
- **Words already found as bonus words.** 39% of the expert's grid words
  (21k/55k) had been found earlier as bonus words. Today they restore
  nothing, and that alone cuts the expert median from 82 to 53. Every skill
  is affected; it grows with run length.

### 2.4 Score by stage (M, proposed, medians over cleared stages)

| Stage | 1 | 3 | 5 | 8 | 10 | 20 | 40 | 60 | 100 | 120 |
|---|---|---|---|---|---|---|---|---|---|---|
| Seconds per stage, good player | 14 | 27 | 68 | 102 | 83 | 74 | – | – | – | – |
| Seconds per stage, expert | 10 | 18 | 48 | 69 | 54 | 66 | 63 | 58 | 44 | 44 |
| Points per stage, expert | 75 | 220 | 428 | 725 | 675 | 1,402 | 2,285 | 3,475 | 4,735 | 5,440 |
| **Points per minute, expert** | 437 | 751 | 539 | 628 | 752 | 1,266 | 2,175 | 3,608 | 6,411 | 7,436 |

- **Effort jumps with the 8-letter wheel.** Time per stage jumps at stages
  4–6 (7 and 8 letters), then stays flat. Beginners die there, which is the
  intended 5–8 band.
- **Late stages pay more.** Points per minute rise about ×17 from stage 1 to
  120 (stage multiplier, rarer words, flow). The drain rises ×13. A higher
  stage is worth reaching, and the existing points formula needs no change.
  Late medians carry survivor bias (U).

## 3. S4 implementation notes

`BloomRun.kt`:
- `drainPerSecond(stage) = (1 + 2.5 * ln(stage.toDouble())) / 300.0`.
- `restore(length, bonus) = 0.1 * (length - 1) * if (bonus) 0.5 else 1.0`.
- `start`: `hp = 0.5`.
- `submit`: `val hp = if (scored || grid != null) (run.hp + restore(...)).coerceAtMost(1.0) else run.hp`.
  Points and flow stay `scored`-only.

`Bloom.kt` and `Search.kt`:
- `search(..., minNew: Int = 1)`: accept a state only if
  `stripped.words.size - frozen.size >= minNew` (the one-line `genb.py`
  change).
- `attach(..., minNew, maxNew)` passes `maxWords = board.size + maxNew`.
  It is keyed on the stage kind:
  - start and growth stages (`prev.wheel.length < 8`, the 7→8 stage
    included): maximum 3, minimum 1;
  - 8-letter swaps: maximum 4, and in `next()` the chain loop is wrapped in
    `for (min in listOf(if (stage < 16) 2 else 3, 1))`.
- Regenerate `golden/bloom.json` (FINAL §18).
- **Owner decision: versioning.** Bloom output changes. The determinism rule
  ties a level to the generator version, but `GEN_VERSION` also seeds
  tiers, Custom, share codes and the asset header. Either bump it, which
  reshuffles all of them, or mix a Bloom-only version into
  `Bloom.rng`.

`bloom.py`:
- `ADD = {4: 3, 5: 3, 6: 3, 7: 3, 8: 4}`.
- Add the `min_new` knob in `gen.search`.
- `next_stage`: the min-2/3 swap pass, then the minimum-1 rerun.
- Reference implementation: `scratch/bloom/bloomy.py` with
  `BY_MIN=1 BY_MAX=3 BY_MIN8=6:2,16:3 BY_MAX8=4` (same keying).

UI (U):
- `BloomHud` shows a gain only as a 125 ms tween on an 8 dp bar. Flash the
  gained segment and float a `+N%` from the bar, so every word's gain shows.

CONCEPT.md "Bloom (timed)", text to replace:
- "45 s … ×1.08 … 0.03 per letter" → the §2.2 formulas;
- "starts with … one letter joins" → "2–4 new words per stage (rising with
  the stage)";
- "about 6–8% of growth stages" → 11% (M).

## 4. Risks and open items

- **Run length (M on the model, U in play).** A good run lasts a median 37
  min and an expert run 100+ min. The cause is the time per 8-letter stage
  (60–100 s), not HP. If sessions should be shorter, cut the 8-letter
  minimum to 2 throughout (the `r24` schedule: 2.78 words per stage), or
  make the new words easier to find (rank weight). The HP formulas do not
  need to change.
- **Calibration (U).** The skill speeds are anchors. Log `a` (time per valid
  word) in the playtest and retune the 2.5.
- **Device latency (U)** for the 30k p95 and 400k max ops per stage.

## 5. Reproduce (`design/gameplay/scratch/bloom/`)

```sh
python3 -I eqy.py                                      # bloomy defaults == shipped bloom.py
sh run_y.sh; sh run_y3.sh; sh run_y5.sh                # generation variants -> out/y_*.json
python3 -I bstat2.py out/y_*.json; python3 -I bands.py out/y_g13r234v2_200x150.json
REGRID=1 T0=300 K=2.5 RG=0.1 HP0=0.5 SIMOUT=out/sim.json python3 -I hpsim.py out/y_g13r234v2_200x150.json prop [a_scale]
python3 -I hpsim.py out/y_g13r234v2_200x150.json now     # current rules
python3 -I hpcurve.py out/sim.json
```
