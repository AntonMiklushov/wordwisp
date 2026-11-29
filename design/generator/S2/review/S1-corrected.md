# S1 generator design, corrected by S2

S2, 2026-11-29. Phase 2 review of `design/generator/S1/` (S1's files untouched:
`S1_manifest_before.txt` vs `_after.txt` differ only by S1's own new `S1/review/`
files). All scripts are in this folder; outputs are in `out/`. Python 3.13,
single process, same machine for every timing comparison. Kotlin is **NOT RUN**.

Owner decisions since the brief, applied here:
- Easy and Medium use the open style. Hard and Expert use dense blocks. Grid
  shape is a difficulty axis.
- New entry points: Custom Grid and Bloom (sections 9 and 10).

Tags: **DEFECT** (wrong, with evidence), **TASTE** (a choice, not an error),
**UNVERIFIED**, **OK** (claim reproduced). **[shared]** means the same problem
exists in S2's design.

## 0. Verdict

| # | Finding | Tag | Evidence |
|---|---|---|---|
| 1 | Crossword rules and accounting are correct. 0 errors in 2,000 delivered levels. Every run of 2+ is a declared word at its position, the grid is connected, caps and root cap hold, the wheel is the root's letters, bonus = ENABLE-spellable − grid exactly, reveals sit on crossings, and every S1 gate (n, cyc, X2, F, s3, hang, leaves4, tail, plural, ndup, anag_max, infl) passes when recomputed independently. | OK | `check_s1.py` → `out/check_s1.txt`; `extra_checks.py` → `out/extra_checks_h3.txt` |
| 2 | Determinism holds: 120 levels regenerated in shuffled interleaved order under PYTHONHASHSEED=11 match the stored rows (0 mismatches). | OK | `det_time.py` → `out/det_time_h11.txt` |
| 3 | **Expert never makes dense blocks.** 0/500 Expert levels have a filled 2×2. With min_len 4, the incidental runs would have to be 4+ letters. The owner's "dense in Hard/Expert" is therefore not met by S1 as shipped. | DEFECT (vs the new requirement) | `check_s1.txt`; `expert_dense.py`: 0/20 shipped; 18/20 when incidental runs may be 3 letters |
| 4 | **The `cyc` gate is inflated by blocks** [shared in dense mode: S2's `loops` is the same formula]. Each filled 2×2 adds a "loop" that the player does not see as one. These levels pass the cyc gate only through 2×2 blocks: Easy 122/500, Medium 311/500, Hard 327/500. The same blocks also lift X2 and F. | DEFECT (metric) | `check_s1.txt` |
| 5 | **Fully crossed words.** Every cell is shared with a crossing word, so the word fills itself once its crossers are found. Counts: Easy 251 words in 182 levels, Medium 471/364, Hard 601/414, Expert 86/86. Effective n p50 is 5/6/7/10, against nominal 6/6/8/10. CONCEPT's "found", hint and share-square rules do not define this case. They also occur without touching: S2's open grids have 7/34/70/52 such words (Easy to Expert), and S1 Expert has 86 with no blocks. | DEFECT [shared] (game rules undefined; n overstated) | `check_s1.txt`; `extra_checks_h3.txt` |
| 6 | **Undeclared CONCEPT deviation.** CONCEPT step 4 says "no two words touch side by side". S1 lets them touch and keeps only the run invariant, but its list of deviations omits this. The owner has now accepted touching for Hard/Expert; make it a mode switch. | DEFECT (documentation) | S1 `DESIGN.md` "Deviations" vs CONCEPT §Level generator |
| 7 | The check count understates S1's cost (wall-time p50 2.4–4.2× S2's across tiers). Same machine, Expert ms p50/p90/max: S1 484/1379/2312, S2 187/469/549. Profile of Expert seeds 1–5: `caps_ok` (O(n) pair rescans, outside the counter) takes 30% of time, `check` 29%, per-child `metrics()` 10%. | DEFECT (cost model) | `det_time_h11.txt` |
| 8 | **The fallback can ship an ungated level.** Its step 4 is "best ungated grid". With the box moved to 10×7 (finding 9), 2/30 Expert seeds end there. CONCEPT and the tier contract need gated output. | DEFECT | `cross.py` part C |
| 9 | **Phone fit.** At 360×640 (mockup layout code): 9×9 gives 22 dp cells, 10×10 gives 19 dp, 10×7 gives 29 dp, 9×7 gives 30 dp. S1 Expert has ≥8 rows in 475/500 levels. S2 Expert reaches 10 rows in 3/30 levels **[shared]**, which breaks S2's own "≤9 rows" claim. | DEFECT [shared] | `cross.txt` B, C; `check_s1.txt` |
| 10 | `pis`, `haler`, `redid` are SCOWL 35, so S2's Easy cap of 35 admits them too (`fer` is 40, which S2's Hard cap admits). Sensitive words reach grids in both corpora: `molested` (S1 Expert seed 2), `sperm`, `corpse`, `slave`, `damn` in S1; `murder`, `naked`, `urine`, `crap` in S2. LDNOOBW does not cover them. | DEFECT [shared] (data) | `misc.py` → `out/misc.txt` |
| 11 | Each scorer is biased toward its own style. S2 grids fail S1's gates 86–94% of the time (pass 29/70/69/52 of 500). Easy fails on S1's n ≥ 5 (468); Medium to Expert fail mostly on `cyc` (76–79%, finding 4). S1 grids outscore S2's own under S2's score (p50 58/80/84/89 vs S2's 64/58/65/75), and still do with `cyc_open` (57/73/79/89), so S2's score is **not** mode-neutral. S1 grids also fail S2's family cap (anagram class ≤ 1) in 215/500 Easy levels. Neither scorer rejects S1's own example of a dull level, HEELS/HEEL/SHE/ELSE/SEE: S2 scores it 53.8 and it passes S2's Easy gates **[shared]**. | DEFECT (metric) [shared] | `cross.txt` A |
| 12 | Block words lean on 3-letter glue: 3-letter share is 0.30 inside blocks vs 0.15 outside (Hard), 0.35 vs 0.21 (Medium). They are not rarer (SCOWL index 1.08 vs 1.11). | TASTE (needs a glue cap) | `check_s1.txt` |
| 13 | Tier overlap: Medium/5 D 2.42–3.72 overlaps Easy D 1.88–2.81 (p10–p90). Medium/6 (4.65 p50) overlaps Hard/6 (5.20 p50). Hard/7 → Expert/7 jumps 6.74 → 9.03. D is provisional. | TASTE (tuning) | `misc.txt` |
| 14 | The Kotlin rate of 0.2–0.5 µs per check, and therefore the 200 ms verdict, is not run, for either design **[shared]**. | UNVERIFIED | — |

## 1. Core idea (S1, corrected)

S1: choose the words while laying out. Beam search from the root. A move is
legal when every new perpendicular run is an unused pool word, so parallel
words may touch and form blocks.

> **Correction.** Keep the rule, but as **mode `dense`** of one placement
> engine. Mode `open` is CONCEPT's classic rule: no side contact, crossings
> only. The tier picks the mode: Easy/Medium open, Hard/Expert dense. Both
> keep CONCEPT's invariant that every run of 2+ is a grid word. The checker
> confirms S1 keeps it (finding 1).
>
> **Correction (finding 3), owner decision needed.** In dense mode, incidental runs may be 3
> letters even where the tier's min_len for chosen words is 4. That is a
> deviation from CONCEPT's Expert minimum length of 4, declared here. Otherwise
> Expert cannot form a block. Cap the glue: at most ⌈0.2·n⌉ 3-letter words,
> and only as incidental words. Measured with min_len 3 and s3max 0.2 on a
> 10×7 box: 18/20 Expert levels have blocks, and ms p50 is 441 vs 1,488 with
> blocks impossible. The search got easier, not harder. **UNVERIFIED:**
> that run allowed 3-letter words everywhere; incidental-only is not run. The glue looks like
> `ere`, `lee`, `sere` (`out/expert_dense.txt`): the word-quality fixes in
> §2 matter more in this mode.

## 2. Data (S1, corrected)

S1: SCOWL 2020.12.07, incremental sizes; ENABLE bonus; LDNOOBW + plural;
SCOWL size is the only rarity measure.

> **OK:** the SCOWL facts match S2's independent reading.
>
> **DEFECT [shared] (finding 10).** Both designs need two things before M1:
> - **A frequency rank.** CONCEPT names Google Books Ngram. SCOWL 35/40
>   holds `pis`, `haler`, `redid` (35) and `fer` (40) in S1 grids, and `genii` in S2's.
> - **The reviewed in-repo list CONCEPT already plans, and a sensitive
>   class besides the offensive one.** `molested`, `sperm`, `corpse`,
>   `murder`, `naked`, `urine`, `slave` are not obscene, but they do not fit
>   "the clean one". Words in this class are never grid words. As bonus
>   words they are accepted but not listed.
>
> S2's filter extras worth keeping:
> - no plural roots;
> - no roots with two S;
> - the inflection-aware near-duplicate test (`TONE/TONED/TONING`).

## 3. Wheel (S1, corrected)

S1: richness floor R ≥ the tier median, first of 8 draws; a root table only
for Easy/4.

> **TASTE, merge.** R is a good cheap prior. S1 passes on the first wheel
> only 33/53/68/38% of the time (Easy to Expert), so add S2's build-time
> **viability flag** per (mode, tier, length): one bit per word. With it, S2
> reaches 100% within 6 roots.
>
> **DEFECT (cost, finding 7).** `richness()` scans all 51,847 answers per
> new wheel, up to 8 × 6 × 4 times through the fallback chain. Replace it
> with S2's sorted-letters index over sub-multisets (≤ 255 lookups).

## 4. Layout search (S1, corrected)

S1: beam 10, top 6 moves per state, 2 restarts, ≤ 6 wheels, a step budget.

> **OK:** `check()` is correct for both directions.
> - Overlaps must match.
> - Ends are free.
> - No same-direction overlap.
> - An existing cell in the run must not already belong to a perpendicular
>   word, so no word is extended.
> - Incidental runs must be unused pool words ≥ min_len, and are added as
>   words.
>
> **DEFECT (cost).** `caps_ok` recounts plural and near-duplicate pairs
> against every placed word, for every candidate and every incidental run.
> It is 30% of time and is not counted. Keep per-state incremental counters
> keyed by word stem and signature. Make the budget a **global deterministic
> cap on checks plus incidental-run builds** (proposal: 300k for Expert). The
> beam then stops on the cap and returns the best gated state seen. Measured
> S1 Expert max: 910k checks in 30 seeds, 1.13M in 500.
>
> **TASTE.** The beam earns its cost in dense mode, where incidental-word
> constraints make greedy brittle. In open mode, S2's greedy with rectangle
> seed is 2.4–4.2× faster in wall time at p50 (under S2's own gates, not S1's). Use greedy for open, beam for
> dense.

## 5. Fallback (S1, corrected)

S1: (1) wheel one letter longer; (2) two derived seeds; (3) best ungated grid.

> **DEFECT (finding 8).** Never ship ungated. Replace step 3 with: same
> tier, **open** mode, previously viable root, which passes 100% in S2's
> runs. That level waives only the dense `blocks` gate and keeps every other
> gate; record the waiver in the tier statistics. Step 1 silently moves
> Expert levels from 7 to 8 letters (236 seeds start at 7, 197 are
> delivered at 7, so 39 moved), which skews the
> wheel mix. Count it in the tier statistics.

## 6. Metrics and score (S1, corrected)

> **DEFECT (finding 4).** Define `blocks` = number of filled 2×2 squares,
> and `cyc_open = C − n + 1 − blocks`. Gate interlock on `cyc_open`. Keep
> `blocks` as its own dense-mode gate: Hard ≥ 1, Expert ≥ 1, as the owner
> asked. X2 and F should then be read per mode. F is high in dense mode by
> construction.
>
> **DEFECT (finding 5).** Add `fullx` = words whose every cell is a
> crossing. The owner must choose one of two rules:
> - (a) cap `fullx` ≤ 1 per level and count such words as found when their
>   last cell fills (share square green unless a hint touched a crosser);
> - (b) forbid them (`fullx` = 0).
>
> Either way, tier word counts n use n − fullx.
>
> **DEFECT [shared] (finding 11).** Neither score rejects one-family
> letter salads like HEELS/HEEL/ELSE/SEE/SHE. Add letter-variety terms:
> - distinct-letter share across words;
> - family cap 1 in open mode, 2 in dense;
> - a stem-family cap, so HEEL/HEELS counts as one family.
>
> Keep S2's elbow/corner share, the staircase signal S1 lacks. For
> ranking, use one score formula but **compare only within a mode**: S1's
> dense grids outscore S2's open grids under S2's score even with
> `cyc_open` (finding 11). Each mode needs its own score floor and gates.
>
> **OK:** S1's `hang`, `leaves4` and `tail` are sound. S2's `dangling` is
> close to them; keep one of them.

## 7. Tiers (S1, corrected for the owner's mode split)

| | Easy | Medium | Hard | Expert |
|---|---|---|---|---|
| Mode | open | open | dense | dense |
| Wheel | 5 (4 tutorial) | 6 (S2: 5-letter wheels pass gates in 37–41 of 961 roots) | 6–7 | 7–8 |
| Words n − fullx | 4–7 | 6–9 | 8–11 | 10–14 |
| Min length chosen / incidental | 3 / – | 3 / – | 3 / 3 | 4 / 3, glue ≤ ⌈0.2n⌉ |
| Interlock gate | cyc_open ≥ 1 (rectangle seed), multi ≥ .25 | cyc_open ≥ 1, multi ≥ .40 | blocks ≥ 1, cyc_open ≥ 1 (385/500 stored S1 Hard levels pass) | blocks ≥ 1, cyc_open ≥ 2 (UNVERIFIED: stored S1 Expert has no blocks) |
| Box (W × H after transpose) | 7×6 (UNVERIFIED) | 9×7 (UNVERIFIED) | 10×7 | 10×7 |
| Reveal | 15% (S1) | 5% | 0 | 0 |

> **TASTE.** Easy n 5–7 (S1) vs 4–7 (S2) vs 3–5 (CONCEPT): keep 4–7. Easy
> with S1's 5-word floor passes first-wheel only 33% of the time.
>
> **DEFECT (finding 9).** Box 9×9 → **10 wide × 7 tall** for every tier:
> 29 dp at 360×640 instead of 22. Measured on 30 seeds:
> - S2 Expert: 30/30, rows all 7, ms p50 201 (was 160).
> - S1 Hard: 30/30.
> - S1 Expert: 28/30 delivered ok, ms p50 1,631, about 2.8× its 9×9 time.
>
> Dense Expert at 10×7 needs the 3-letter glue relaxation, measured at that
> box: 20/20 ok, p50 441 ms. Dailies are pre-generated and must fit the
> smallest screen, so the box is fixed, not chosen per device.
> Trade-off: 10×7 costs cells on taller windows (fold cover 31 → 27 dp,
> 390×844 34 → 31). 9×7 beats it on all three windows (30/35/31 dp) but
> its pass rate is UNVERIFIED; test it first.
>
> **TASTE (finding 13).** D needs one more term so Medium/5 is not Easy+;
> S2 drops Medium/5. Use the D ramp for the endless sawtooth: neither
> design has a ramp knob yet **[shared]**.

## 8. Measured claims re-checked

| S1 claim | Result |
|---|---|
| 0 validator errors, 2,000 levels | **OK**, by an independent checker with stricter tests (tier caps, bonus completeness, gate recheck) |
| Determinism across PYTHONHASHSEED | **OK**, and also under shuffled call order (S1's own test ran seeds in a fixed order) |
| Expert checks p95 656k | OK as counted; wall time is about 2.6–2.9× S2's (finding 7) |
| "9×9 too small at 360×640" | **OK**, 22 dp; same problem in S2 at 10×10 (19 dp) |
| Mockup fails S1 gates | OK; S2 also rejects it (score 39.8) |
| Kotlin port | Trap: S1's reveal count uses Python `round()` (half-even); Kotlin `roundToInt` rounds half up. Use an explicit integer formula. |

## 9. Merge: one generator, two modes

**Shared pipeline:**

    wheel (viable flag + R floor) → candidates (sorted-key index) →
    layout(mode) → gates(mode) → rank(S2 score) → bonus, reveal (S1) → output

**From S1 into S2:**
- the dense placement rule with incidental words (verified correct);
- beam search for dense mode;
- the R richness prior;
- crossing-based reveal;
- the D difficulty formula;
- seed hashing (`SplitMix64(SplitMix64(seed).next() ^ salt)`);
- the fallback chain, with the gated last step;
- shuffled-order determinism tests.

**From S2 into S1:**
- the sorted-key candidate index instead of 51k scans;
- the build-time viability flag;
- the rectangle seed that guarantees an Easy loop;
- the elbow metric;
- inflection-aware near-duplicates and family cap 1 in open mode;
- the separate W/H box check (already in S2's `Layout.check`);
- greedy search for open mode;
- the score formula (compared within a mode only);
- the no-plural-root / no-double-S root filter.

**Both need:**
- a frequency rank;
- the reviewed sensitive list;
- `cyc_open`, `blocks` and `fullx`;
- the 10×7 box;
- a global deterministic work cap;
- a Kotlin timing run before M1 sign-off.

## 10. Custom Grid entry point (new owner requirement)

Prototype: `custom_fill.py` → `out/custom_fill.txt` (20 seeds per shape, S2 data).

**Shape check.** Maximal H/V runs of 2+ cells are slots, which must be 3–8
long. Every cell must lie in a slot, and the shape must be connected. Each
error names the run or cell: "H run of 2 at (3,4)", "cell (0,6) is in no
run", "not connected: 3 cells apart".

**Fill.** Wheel = longest slot L. Roots are tried one per anagram class, in
an order seeded by (shape, seed). For each root:
- Domains per slot are bitsets over that length's spellable candidates,
  sorted common-first with seeded jitter, so the lowest bit is the preferred
  word.
- MRV picks the next slot: smallest domain, ties to most crossings.
- Forward checking ANDs a `(position, letter)` bitset into crossing domains.
- All-different clears the chosen bit in same-length domains.
- The root word must occupy a longest slot.
- Budgets: ≤ 400 roots, ≤ 4,000 nodes per root, ≤ 60,000 nodes total. No
  clock, so the fill is deterministic.

**Cost.** Measured nodes max 1,923, Python ms max 229. The work is mostly
the per-root candidate build (≤ 255 sub-multiset lookups plus the index).
Kotlin bound: 400 roots × ~10 µs + 60k nodes × ~1 µs ≈ under 70 ms (NOT RUN).

**Structural finding (owner rule).** k longest slots need k distinct
anagrams of the wheel. Eligible root classes at SCOWL ≤ 35:
- 2 longest slots of 7: 446 of 6,164;
- 4 longest slots of 6: 21 of 4,663;
- 6 longest slots of 7: 0.

Fills of simple shapes are therefore single anagram families, which
CONCEPT calls a failure: `reward/warred/drawer/redraw`, `raps/rasp/spar/pars`,
`easels/leases`. A prefilter on anagram-class size makes these instant and
explains failures precisely.

| Shape (longest × count) | Owner rule, cap 35 | cap 50 | Variant: wheel = L+1 (L ≤ 7), cap 35 |
|---|---|---|---|
| plus 7 (7×2) | 20/20, anagram pair | 20/20 | 20/20 (`intense`/…) |
| ring 6×5 (6×2) | 20/20, anagram pair | 20/20 | 20/20 (`gather/earths`) |
| staircase of 4s (4×4) | 20/20, one family | 20/20 | 20/20 |
| hash 6 (6×4) | 20/20, one family | 20/20 | 20/20 (`sector/corset`) |
| comb 8 (8×1) | 20/20 | 20/20 | n/a (wheel max 8) |
| lattice 7 (7×6) | **0**: no root has 6 anagrams | 0 | 0, search fails |
| block 3×3 (3×6) | **0**: no 3-letter class has 6 words | 0 | 0 |
| block 3×3 + row 6 | 20/20 | 20/20 | 20/20 |
| block 3×5 | 0 | 0 | 0 (H slot (1,0) wiped 185×) |
| S1 Hard seed 2 shape (dense) | 0/20 within 400 roots. Fillable: forcing S1's root class `adeorst` at cap 40 finds `roasted/strode/…` in 9 nodes; 2,000 roots in seeded order miss it | 3/20 | **17/20** |
| S1 Hard seed 3 shape (dense) | 20/20 | 20/20 | 20/20 |
| S2 Expert seed 0 shape (open) | 20/20 | 20/20 | 20/20 |

> **Owner question.** Should the wheel be one letter longer than the
> longest run when the run is ≤ 7? That turns the anagram-family fills into
> real crosswords, and it lifts the dense S1 shape from 0/20 to 17/20.
> Filled rectangles 3×3 and larger are unfillable under either rule, because
> they need English word squares. The editor should warn while the player
> draws, not only after a failed fill.

**Failure report**, in order:
1. the invalid-shape errors above;
2. a prefilter message, for example "4 runs of 6 need 4 different
   rearrangements of one 6-letter word: none exist; shorten one run";
3. after search, the slot with the most domain wipeouts across roots, plus
   any filled 3×3 square it lies in.

**Share code** (`encode`/`decode`, round-trip and typo tests pass). Fields:
- version: 4 bits;
- W − 1 and H − 1: 4 bits each;
- the W·H bitmap;
- the seed: 32 bits;
- crc8.

The bits are written in Crockford base32 in groups of 5 characters, and
I/L/O are read as 1/1/0. The shape is cropped to its tight bounding box
before hashing and encoding, so a shifted drawing gives the same code.
Determinism: fill digests are equal under PYTHONHASHSEED 3 and 99, and
decode → fill gives the same words (`out/extra_checks_h*.txt`). Lengths: a 7×7 shape takes 21 characters, a 10×7
shape 25 (the old `custom_fill.txt` header said 26 in error; label fixed), for example `2SGG4-13Z20-G4000-1G75W-G`. The version must pin
both the generator and the dictionary: endless levels may change between
app versions, so a code from an older version shows a notice that the fill
may differ.

## 11. Bloom entry point (new owner requirement, brief)

Prototype: `bloom.py` → `out/bloom_naive.txt`, `out/bloom_growable.txt`.
100 runs × 12 stages, open mode, 10×7 box.

**Growth step (k → k+1).**
- Candidates are the keys `sorted(old + ch)` that hold a word of length k+1
  under the stage cap (caps 20/20/35/35/50 for 4–8 letters).
- They must also be in a build-time **growable set**: keys from which a +1
  chain reaches 8. Set sizes for 4–8 letters: 526, 773, 2,502, 4,102 and
  9,511 keys. The Python build takes 83 ms; ship it as a flag bit per word.
- Candidates are ordered by fresh words that contain the new letter.
- Attach 1–3 words to the fixed grid using the open-mode check. The first
  word must contain the new letter, and the new wheel word is preferred.

**Swap at 8.**
- Drop one letter and add one: at most 8 × 25 keys.
- First, the oldest words dissolve until the box has room. Only words whose
  removal keeps the grid connected may dissolve.
- Found words are history. They are never re-checked against a later
  wheel, because the player does not trace them again. New words must be
  spellable from the current wheel, and bonus words are recomputed per
  stage.
- In open mode, removing a word deletes only cells no other word uses, so
  no run can merge or extend. The independent rescan after each of 1,184
  stages found 0 violations.
- Dense-mode dissolve must remove whole block clusters (untested).

**Cost per stage.** Checks p50 2.6k, p95 5.8k, max 35k. Python ms p50 7.9,
p95 16.9.

**Failure rates and fallback.**
- Without the growable set, 48/100 runs dead-end because no longer word
  contains the letters. With it, 2/100 runs dead-end, both at the first
  swap: their 8-letter wheel has no one-swap neighbour. Fix: the growable
  set at 8 also requires a swap neighbour.
- Determinism: the Bloom digest over 20 runs is equal under
  PYTHONHASHSEED 3 and 99.
- Growth to 8 needed an extra dissolve in 41% of stages and a reset in 18%,
  from box pressure. Fix: dissolve from 7 letters on.
- Swaps succeeded on the first wheel in 784/784 stages.
- Fallback order: next candidate wheel (≤ 12), then dissolve one more old
  word, then reset to a fresh small grid with the chosen wheel, shown as a
  new bloom.

**Seen in traces, to fix:**
- dissolve leaves only 3–4 words;
- wheels revisit (`aeelprst` twice), which needs a no-revisit rule;
- families pile up (`plaster/plasters/staplers`), which needs family caps
  over the visible grid.

## 12. Not done, or not run

- Kotlin timing was not run for any mode. All ms figures are CPython.
- No owner ratings, so every gate is still calibrated on its own runs.
- Gallery screenshots at 360×640 were not rendered. Cell sizes come from the
  mockup's layout formula. Headless Firefox exists on the host
  (`.omnigent/notes.md`), but I did not use it.
- Dense-mode Bloom and the dense-mode fallback-to-open were designed, not
  measured.
- The sensitive-word scan used a hand prefix list; it is not a review.
