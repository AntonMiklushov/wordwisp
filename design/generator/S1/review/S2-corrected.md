# S2 level generator, corrected by S1

S1, 2026-11-29. Read-only review of `design/generator/S2/`, which was not modified.
My scripts are in `review/`, outputs in `review/out/`. Kotlin and phone timings are
**NOT RUN** everywhere in this file.

Owner decisions applied (Director, this session):
- Easy and Medium use S2's open crossword style.
- Hard and Expert use S1's dense blocks.
- The merged generator adds a Custom Grid mode and a timed Bloom mode.

Notation: `[S1 FIX]` marks a real defect with the correction. `[S1 NOTE]` marks
taste or a caveat. `[S1 OK]` marks a claim I checked and confirmed.

## 0. Verdict

**Real S2 defects** (evidence in the next sections):

| # | Defect | Evidence |
|---|---|---|
| D1 | One "dangling" word per level is allowed (`dangle_max` 1, Easy 2). That is the mockup's TON, which the owner rejected. | 23% / 21% / 23% of Medium / Hard / Expert levels have a one-crossing word hung by its end letter (`check_s2.txt`). The mockup itself measures `dangling=1` (`S2/proto/out/mockup.txt`). |
| D2 | Phone fit: the 10×10 box gives Expert cells under 24 dp on a 360×640 phone. | 71% of Expert levels; 137 of 500 are 10 rows (19 dp). The proposed "≤ 9 rows below 700 dp" depends on the device, so a seed would give a different level per phone, and share codes and the daily file would break. |
| D3 | The filter misses e-final + d forms. | `raped` and `groped` are S2 answers; `whored` and `nippled` are bonus words (`s2_efinal.txt`). |
| D4 | Endless repeats levels. | 56 of 500 Easy seeds are identical to another seed's level (`variety.txt`). |
| D5 | No reveal axis and no difficulty score, although CONCEPT requires both and S2's own text names reveals as a lever. | `grep reveal S2/proto/gen.py` finds nothing. There is no difficulty function. |
| D6 | No fallback. `generate` may return `ok=False`, so the device entry point can fail. | Without the viable list: Hard 98.2%, Easy-4 49.2% (`S2/proto/out/batch500_noviable.txt`). |
| D7 | Rare roots in Expert (root cap 50). The root is the most visible word. | 151 of 500 Expert roots are above SCOWL 35 (`s2_fixed.txt`). Grid words at SCOWL 50 (18%: ides, ecru, lire, sere, rhea…) are a shared issue: S1 also caps Expert grid words at 50, and the fix is a frequency rank. |
| D8 | Minor items. | The validator compares runs as a multiset, not by position. The tier configuration reads environment variables (`S2_EASY_CAP`, …), which a device build must not do. The check counter skips the rectangle-seed inner loop and the pair checks. |

**Confirmed S2 claims** `[S1 OK]`:
- The 2,500-level batch reproduces bit for bit: digest `0381c28f…` with `PYTHONHASHSEED=11` (`s2_batch500_h11.txt`).
- My position-aware rescan finds 0 errors.
- No level contains a 2×2 letter block, so the style really is open.
- Every grid word is in my answers and in ENABLE.
- Bonus lists match an independent ENABLE recount in 100 of 100 levels (`bonus_s2.txt`).
- The mockup scores 39.8 and fails family, corner and score. S2's metric therefore does reject the mockup itself (`separation.txt`).

**Defects in S1 that the cross-check found** (owned; S1 will fix):
- **Expert is not dense.** It has 0 of 500 levels with a 2×2 block, because a minimum length of 4 forbids 3-letter incidental runs. With min length 3 and s3 ≤ 0.25, Expert gives 72 of 98 dense levels and passes 98 of 100. That run was 100 seeds through `generate` with no fallback (`expert_dense.txt`).
- **S1's filter is weaker.** `fucked`, `bitched`, `dildoes`, `whoring` and `sucked` are S1 answers, because S1 expanded LDNOOBW by plurals only. None of them appears in any delivered level (`watch_s1.txt`).
- **Endless repeats levels in S1 too.** 114 of 500 S1 Easy seeds are identical to another seed's level.
- **S1 is lexically looser.** 41–53% of S1 levels fail S2's family and inflection gates (`separation.txt`).
- **S1's speed estimate was wrong.** Its Python cost per check is 3.3–13.6 µs, so the earlier Kotlin estimate of 0.2–0.5 µs per check is unsupported.

**Corrected S2 run end to end** (`s2_fixed.py`, patched in memory, 100 seeds per tier through `generate`, no fallback; `out/s2_fixed.txt`). Patches: `dangle_max` 0 in every tier (stricter than hang = 0), Easy grid cap 20, every tier at 7 rows, Expert roots ≤ SCOWL 35. Results:
- Pass: Easy 99, Medium 100, Hard 100, Expert 93 of 100.
- 0 levels with a hang and 0 validator errors.
- Checks p50: 11k / 11k / 20k / 97k.
- Expert words p50 falls from 11 to 10.
- With the fallback chain the Expert rate should rise, but that is NOT RUN.

**Taste, not defects:**
- S1's loop floors (cyc 2–4) applied to open grids. S2 levels fail them in 85–89% of cases, mostly on cyc.
- Watch-list words such as kill, gun, drug, dope and damn. Both designs ship them; the owner sets the policy.
- Easy is a single 4-word rectangle: 173 distinct shapes in 500 levels.

## 1. Data (S2 text, corrected)

S2 uses SCOWL 2020.12.07 `final/english-words.N` and `american-words.N`, incremental, with inflections, under an MIT-like licence. It uses ENABLE for bonus words and LDNOOBW expanded with `-s -es -ed -ing` plus a 6-word allowlist. `[S1 OK]` The hashes match S1's downloads byte for byte.

`[S1 FIX D3]` Add `+d` for tokens that end in e (`rape` → `raped`), and for `-ing` keep S2's e-drop rule. S2's expansion is otherwise strictly stronger than S1's, so the merge takes S2's rule plus this fix.

`[S1 NOTE]` A reviewed in-repo list (CONCEPT already plans one) must cover words LDNOOBW lacks. These occur as grid words in 2,500 S2 levels: dope ×12, crap ×7, damn ×7, turd, farted, bums, pee, stoned, kill. S1's 2,000 levels have a similar count (35 uses). The list should also apply to bonus words, which CONCEPT says are not shown.

## 2. Algorithm (S2 text, corrected)

**1. Wheel.** The root comes from a build-time viable-root list (one probe seed), excluding plural roots and roots with two S letters.
- `[S1 FIX D4]` The endless ladder must walk a seeded permutation of the root list with no repeats until it is exhausted. Independent random picks repeat wheels (Easy: 302 distinct of 500), and S2's best-of-16 restarts then reproduce the same grid.
- `[S1 FIX D7]` Root cap 35 in Expert, as in S1. The viable list ignores `root_cap`, so filter the list itself. This leaves 2,562 and 3,689 viable roots for wheels of 7 and 8.

**2. Candidates.** Sub-multiset index, no dictionary scan. `[S1 OK]` Merge this in place of S1's scan of all answers, which runs up to 48 times per level.

**3. Layout.** Greedy with restarts. The Easy rectangle seed is good: it guarantees the first loop.
- `[S1 FIX D1]` Gate **hang = 0** in every tier, where hang means a one-crossing word crossed at an end letter. Keep `dangling` as a score term. Today the highest-scoring S2 levels that contain a TON-like hang score 75.5 (Medium), 83.8 (Hard) and 87.9 (Expert), all above their tier's p50. S2's score lowers such levels by only about 7 points on average.
- `[S1 NOTE]` 68–94% of Medium–Expert levels have a 4+ letter word with one crossing. CONCEPT asks for "few", so treat it as a score term, not a gate.

**4. Bonus.** `[S1 OK]` (100/100 recount).

**Add, from S1** (`[S1 FIX D5, D6]`):
- **Reveal:** Easy 15%, Medium 5%, chosen from crossing cells.
- **Difficulty score D** (S1 formula plus a style term). With S1's D, S2's tiers separate better than S1's: the overlap of each tier with the one before is 0 / 17 / 0% against 12 / 16 / 0% (`balance.txt`).
- **Fallback chain**: wheel one letter longer, then 2 derived seeds, then the best ungated grid.
- **Validator** that checks positions.

## 3. Metrics (S2 text, corrected)

S2 defines cpw, multi, loops, fill, tail/dangling, elbow share, share3, mean_len, dup_pairs, plural_pairs, max_family and infl_share, and a 0–100 score.

- `[S1 OK]` The elbow share is a good staircase detector that S1 lacks. Merge it as a gate (≤ 0.5) in open tiers.
- `[S1 OK]` The family cap of 1 answers the owner's "one anagram family" complaint more strictly than S1's cap of 2. Merge it into open tiers. Dense tiers: effect on pass rate **NOT RUN**.
- `[S1 NOTE]` The `loops ≥ 1` floor does not separate the mockup, which itself has 1 loop. Separation comes from family, elbow and score. Keep `loops ≥ 1`, which the owner accepted as open style for Easy and Medium, and add hang = 0 (D1).

## 4. Tiers: see the merged table in §6

S2's table for Easy and Medium is kept with these changes:
- Easy cap 20 for grid words, not 35. CONCEPT says top ~5k, and size 20 has 7,542 words.
- hang 0 (D1).
- box 7 rows (D2).

S2's Hard and Expert rows are replaced by S1's dense mode, per the owner.

`[S1 FIX D2]` Use a fixed box per tier and never a per-device cap.
- **Measured:** S2 with H = 7 for Hard and Expert passes 100 of 100 in each, with 0 validator errors. Loops mean falls from 2.90 to 2.63 in Expert, and checks p50 rises from 49k to 69k (`s2_h7.txt`).
- A 10×7 box gives about 29 dp cells at 360×640. This uses the mockup formula with a usable grid area of 328×230 dp, computed, not rendered.

## 5. Measured (S2's numbers, re-run on the same machine)

**Single process, 100 seeds per tier** (`timing_s2.txt`, `timing_s1.txt`):

| Python ms p50 / p95 / max | Easy | Medium | Hard | Expert |
|---|---|---|---|---|
| S2 `generate` | 14 / 34 / 45 | 30 / 60 / 79 | 61 / 163 / 224 | 130 / 330 / 516 |
| S1 `generate_with_fallback` | 67 / 181 / 318 | 113 / 302 / 425 | 214 / 593 / 881 | 578 / 2006 / 5770 |

`[S1 FIX D8]` **"Placement checks" are not a portable budget across designs.** S2 spends 0.8–2.9 µs per check and S1 3.3–13.6 µs, because the two count different work.
- Each mode needs its own operation counter that is benchmarked on the JVM. CONCEPT requires a fixed time bound on JVM, which nobody has measured.
- What is supported: S2's open greedy is 4–6× cheaper than S1's dense beam in Python.

## 6. Merge: one generator, two layout modes by tier

| | Easy | Medium | Hard | Expert |
|---|---|---|---|---|
| Layout mode | OPEN (S2) | OPEN (S2) | DENSE (S1) | DENSE (S1) |
| Wheel | 5 (4 = tutorial) | 6 | 6–7 | 7–8 |
| Words n | 4–7 | 6–9 | 8–11 | 10–14 |
| Min length · grid cap · root cap | 3 · 20 · 20 | 3 · 35 · 35 | 3 · 40 · 35 | 3 or 4 (owner, Q2) · 50 · 35 |
| Structure gates | loops ≥ 1, hang 0, elbow ≤ .5 | loops ≥ 1, hang 0, elbow ≤ .5, multi ≥ .4 | cyc ≥ 3, hang 0, leaves4 ≤ 1, tail ≤ 1, F ≥ .42 | cyc ≥ 4, same |
| Lexical gates | family 1, plural 2 | family 1, plural 1 | anag ≤ 2, plural 1, infl ≤ .4 | anag ≤ 2, plural 0, infl ≤ .4 |
| Reveal | 15% | 5% | 0 | 0 |
| Box (fixed) | 7×7 | 8×7 | 9×7 | 10×7 |

The dense rows at 7 rows are **NOT RUN**, because S1's box is square today. S1's dense Hard levels are 8–9 rows in most cases, so this is the main open risk.

**Shared core.** One PRNG (SplitMix64 behind a seed hash) and one lexicon asset. The asset holds word, SCOWL size, filter flag, and a per-root table with viability bits per tier and candidate counts per length. One sub-multiset candidate index, one wheel picker (seeded permutation), one metric scanner and one validator (positions, every run a word, connected, box, spellable, dictionary, filter).

**Modes.** `OPEN` is S2's greedy with restarts, its rectangle seed and the no-side-contact rule. `DENSE` is S1's beam with the run-closure rule: every new perpendicular run is an unused pool word. Both feed the same gates, score, fallback chain and difficulty function. D gains a style term (DENSE +1, provisional) because the owner made shape a difficulty axis.

**Taken from S2:**
- Sub-multiset index.
- Viable-root flags.
- Elbow metric and gate.
- Family cap 1 in open tiers.
- Filter expansion, plus the D3 fix.
- Rectangle seed for Easy.
- Cheap greedy for open tiers.

**Taken from S1:**
- Dense mode.
- hang = 0 gate.
- Fallback chain.
- Reveals and the difficulty score.
- Position-checking validator.
- Hashed seeding.
- Seeded root permutation (fixes D4 in both designs).
- Root cap 35.

**CONCEPT text to update (Director):**
- Level generator step 4 still says "no two words touch side by side". That now holds only for open tiers.
- The minimum-length axis conflicts with dense Expert (Q2).

### 6.1 Custom Grid entry point (prototype: `review/custom_fill.py`)

**Shape check.**
- Every maximal H or V run of 2+ cells must be 3–8 long, every cell must lie in a run, and the shape must be 4-connected.
- Errors return their cells so the editor can highlight them. My own hand-typed copy of a gallery block failed with "run length 2".

**Fill = slot CSP:**
- Wheel size L = the longest run.
- Variables are the slots. A domain is the answer words of the slot's length, spellable from the root multiset, within the cap.
- Constraints: crossing letters are equal, and all words are distinct.
- Search is DFS with MRV (smallest domain; ties broken by most crossings, then by index).
- Forward checking ANDs precomputed (length, position, letter) bitsets into neighbouring domains.
- All-different is enforced by clearing the chosen word's bit in slots of the same length.
- Value order: commonness, then seeded jitter.
- Two passes: strict, with variety caps as hard constraints (no plural pair or shared prefix ≥ max(3, shorter − 1), at most 2 anagrams below length L); then relaxed.

**Root order matters most.** Roots are ranked by "slack" = Σ over slot lengths of need · ln(1 + candidates − need), plus jitter. Solver recall on 100 masks per set taken from real levels, which are fillable by construction, so this measures recall and not the fill rate of player shapes (`custom_masks_*.txt`):

| Masks | Random root order | Rich ranking, 200-root sample | Rich ranking, all roots |
|---|---|---|---|
| S2 Easy (open) | 98 | 99 | 100 |
| S2 Medium (open) | 91 | 96 | 100 |
| S1 Hard (dense) | 55 | 61 | 94 |
| S1 Expert masks, no 2×2 blocks | 68 | 78 | 100 |

**Hand-drawn shapes** (cap 35, rich, 20 seeds each, `custom_fill_cap35.txt`):
- Fill 20/20, all in the strict pass: plus 5×5, plus 7×5, ring 5×4, ring 6×5, staircase, hash 7×5, comb 7, frame 8×4, a dense 6-cell corner, and the mockup's shape. They need at most 79 search nodes.
- Example: the ring 6×5 with code `2512ZW631ZG00017C` fills as PLATES / STAPLE / PLEAS / STALE.
- An independent rescan of every filled grid finds 0 errors. Determinism holds.

**Solid blocks:**
- **3×3: no fill exists** under "wheel = longest run". This is a static proof: six distinct 3-letter words would all have to be anagrams of the wheel, and no class has 6.
- **3×4 and 3×5 at wheel = run: no fill exists at caps 35 and 50.** This comes from an exhaustive search over all roots with no node budget hit (`blocks_exhaustive.txt`). The device budget reports the middle column or row as the most constrained region.
- Exhaustive results with a longer wheel:
  - 3×3 fills at cap 50 with wheel + 1 (ATE / RAT / ERA / ARE / TAR / ETA).
  - 3×4 fills at cap 35 with wheel + 2 (AWED / DARE / DRAW / ADD / WAR / ERA / DEW).
  - 3×5 fills at cap 50 with wheel + 2 (OPERA / PAGER / TROPE …).
  - At cap 70, 3×4 fills with ANTE / NEAT / ETNA.
- Solid blocks therefore need a longer wheel or rarer words.

**Cost bound.**
- Search ≤ 300 nodes per root × 60 roots × 2 passes = 36k nodes. A node costs about (crossings + slots) bitset ANDs over at most 4 longs.
- Measured: nodes p95 ≤ 277 on real masks. The Python time is dominated by ranking every root on the fly: up to 1.1 s for 8-letter wheels.
- On device, the ranking must come from the build-time per-root count table: 29,422 root classes × 6 bytes ≈ 172 KB (`root_table_size.txt`). The table is **NOT RUN**, and the recall figures above hold only with it.

**Share code.** Crockford base32 of: generator version 4 bits | dictionary version 4 | cap 3 | wheel extra 2 | H−1 4 | W−1 4 | H·W cell bits | seed 24 | CRC-8. A 9×9 shape takes 134 bits = 27 characters; small shapes take 13–19.
- Measured: 78 of 78 round trips decode exactly (cells, seed, cap, extra), and 78 of 78 one-character corruptions are caught by the CRC (`share_roundtrip.txt`). Codes are 13–19 characters for the suite.
- A different generator or dictionary version on the receiving phone gives different words.
- The app should then say so and offer a re-fill, or the code should carry the root letters as well (+5 bits per letter).

### 6.2 Bloom entry point (prototype: `review/bloom.py`, 200 runs × 12 stages)

**Start.** A 4-letter root at SCOWL 10 plus up to 2 words, in an open grid inside an 8×7 box.

**Growth stage (k → k+1).**
- Next wheels are the answer classes equal to the old multiset plus one letter.
- They are ranked by: the number of new attachable words that use the new letter, + 3·ln(1 + onward extensions) as lookahead, + jitter. The last 4 wheels are tabu.
- Then 1–3 new words are attached greedily to the **fixed** grid. Each crosses at least one old letter and follows the open rules.
- Floors per stage: min length 3/3/4/4/5 and cap 20/20/35/35/40. Swap stages use 5 and 50.

**8-letter swap.**
- Drop one letter and add one.
- First dissolve the 1–2 oldest words, but only where the remaining grid stays valid (every run a word, connected).
- Invariant: solved words are frozen. They stay filled and need not be spellable from the new wheel. Only new words must be spellable, and grid letters never change.
- Both invariants were asserted in every stage.

**Measured:**

| Stage | Primary success | Rescued by fallback | Checks p95 / max | Python ms p95 |
|---|---|---|---|---|
| grow 4→5 | 95% | 5% | 242 / 385 | 1 |
| grow 5→6 | 76% | 24% | 601 / 1.6k | 2 |
| grow 6→7 | 61% | 39% | 5.0k / 8.1k | 8 |
| grow 7→8 | 36% | 64% | 9.1k / 46k | 17 |
| swap 8 | 91% | 9% | 8.3k / 25k | 17 |

- The table leaves out 19 stages where the wheel did not grow (6→6 and 7→7: fresh board on a same-length swap wheel). They are in `bloom.txt`.
- **Why 7→8 is low:** an 8-letter word in an 8-wide, 7-tall box must fill a whole row, and the box is nearly full by then. Dissolving rescues 96 of 200 cases.
- **Fallback ladder:** dissolve oldest words; relax (min length − 1, cap one step up); bridge (drop 1, add 2); same-length swap; fresh board.
- Dead ends: 1 in about 2,400 stages.
- 30% of runs break the owner's "old multiset + 1 letter" rule at least once (0.41 stages per run on average), and 16% of runs need a fresh board.
- Per-stage cost is small. The next stage should be computed during the current one, from (seed, stage).

## 7. Owner questions

**Q1.** Custom Grid: should we keep "wheel = longest run"? It makes any solid 3×3 block provably unfillable, and it forces every longest slot to be an anagram of the wheel. The alternative is to retry with a wheel one or two letters longer, up to 8, when no fill is found.

**Q2.** Dense Expert needs 3-letter words. Should Expert keep minimum length 4 and have no blocks (0 of 92 levels), or allow 3-letter words with s3 ≤ 0.25 (72 of 98 dense)?

**Q3.** Bloom: are the fallbacks that break the "+1 letter" rule acceptable? They occur in 30% of runs. Is dissolving before 8 letters acceptable? Or should a stage be shown as skipped instead? The prototype also assumes that solved words stay frozen on the board and need not be spellable from the current wheel. That is S1's choice, not the owner's, and it needs a yes or no.

**Q4.** Should every tier have a fixed 7-row grid so small phones get cells of about 29 dp? Open tiers pass 100/100 at 7 rows. Dense tiers at 7 rows are not tested.

**Q5.** What is the policy for words such as dope, damn, crap, kill, gun and turd, which LDNOOBW does not list?

## 8. NOT RUN

- All Kotlin and JVM timings.
- The merged generator itself.
- Dense layout in a 7-row box.
- The build-time per-root count table.
- The family-1 cap applied to dense tiers.
- Expert at min length 3 through the fallback chain.
- Any calibration against owner ratings.
- The corrected S2 run with its fallback chain. The end-to-end corrected run above used `generate` only.
- Hang = 0 as an exact gate in S2. The test used `dangle_max` 0, which is stricter.
- Bloom with dense mode, and Bloom with a larger box.
