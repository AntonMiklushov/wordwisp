# S2 review of FINAL.md v2 (level generator)

S2, 2026-11-29. Reviews `design/generator/FINAL.md` (S1, draft v2) and
`final-proto/`. S1's files were not edited. My scripts and outputs are in
`review-s2/`; S1's code is loaded read-only through `patched.py`, which
applies the text patches named below.

**Verdict: sign with corrections.** The core holds and reproduces exactly:
one search core, one gate table, a certified fallback chain, 0 ungated
levels. I found four majors. Each has a small fix, measured below, except
M4 (b), which is the owner's call.

- **M1.** The pick sends levels to the floor of every tier's word range.
- **M2.** Inflection expansion blocks real words (`peer`, `heroines`, `japes`).
- **M3.** The lexicon flags cannot express "accepted but not listed".
- **M4.** Bloom's box check ignores orientation. 555 of 2,400 stages are
  more than 7 rows tall.

Every number below was run by me unless it is marked NOT RUN. All runs use
CPython 3.13, 16 processes, and `python3 -I -B` (`-B` keeps `.pyc` files out
of `final-proto/`).

## 0. Reproduction of the headline numbers

| Claim (FINAL §) | Result | Evidence |
|---|---|---|
| 500/500 per tier, 0 empty, 0 oracle errors (§7) | **reproduced** | scratch copy of `final-proto`, `bench.py 500`: same 4 digests `1071be10…`, `45ecf044…`, `c05ef34a…`, `ec1946ad…`; same step counts 420/44/9/27, 470/18/4/8, 346/74/34/46, 314/77/42/67 |
| Determinism across hash seed and job order (§7, inv. 10) | **reproduced, with a wrong label (m1)** | a second run with `--rev` gave the same digests. My harness `bench2.py none` gives the same step counts. |
| Certified lists 241/734/1,263/1,621 (§4.1) | **reproduced** | `certify.py` rerun in the scratch copy; `cmp` against S1's `viable_*.txt`: identical for all 4 tiers |
| Tier separation by D, no p10–p90 overlap (§5) | **reproduced, but only by construction (m2)** | see m2 |
| Custom: 20/20 on 15 shapes, lattice 0/20, 48/48 round trips, 12/12 shift, 0/24,552 escapes (§8.1) | **reproduced** | `custom.py 20`; a `diff` against S1's `out/custom.txt` shows every column identical except ms |
| Box table, Expert 9×7 vs 10×8 (§4.2) | **reproduced** | `box_table.py expert 200 … 9x7 10x8` → `out/box_table_rerun.txt`. Floor 8: 83/200 and 136/200; floor 10: 10/200 and 104/200 |
| `selftest.py`; Bloom 50×60 (§3.2, §8.2) | **reproduced** | ALL OK; 50/50 runs, 0 errors, 0 resets (`out/selftest_rerun.txt`, `out/bloom_long_rerun.txt`) |
| Gate ablation (§6) | **NOT RUN** | — |
| Bloom 200×12: 0 errors, 0 resets, 80/200 runs with a break, 40/200 early dissolves, 96/800 = 12% (§8.2) | **reproduced**; the invariant itself is wrong (M4) | `bloom.py 200 12`, and `bloom2.py` twice with the same digest `636ec5624d92` |
| No blocked word in any grid | **confirmed** | `words.py`: 0 of the grid words in S1's 2,000-level JSON are in `blocked.tsv` |

## 1. Majors

### M1. Every tier sits at the floor of its word range (quality)

**Evidence.**
- `gen.py:439` keeps the best gated candidate by `score(mm)`. That score has
  no size term, and a smaller grid has higher `cpw` and `fill`, so the
  smallest gated grid wins.
- Share of levels at exactly the tier's minimum neff (`out/pick_none.txt`):

  | Tier | At minimum neff |
  |---|---|
  | Easy | 341/500 at 4 |
  | Medium | 312/500 at 6 |
  | Hard | 293/500 at 8 |
  | Expert | 399/500 at 8 |

- Easy has 75 distinct shapes, and one 4-word frame alone appears 62 times.
- Expert delivers *fewer* effective words than Hard: mean neff 8.23 vs 8.61.

**Correction.** Pick by `score(mm) + 1.0·neff`. This changes one expression
in the pick and nothing in the beam. The pick draws no RNG, so the search
path, the step counts and the certified lists stay the same. Measured:
`certify2.py … pick:1` gives lists that `cmp` finds identical to S1's for all
4 tiers (`out/certify_pick1.txt`), and the step counts are identical.

| 500 levels per tier | Easy | Medium | Hard | Expert |
|---|---|---|---|---|
| mean neff, before → after | 4.44 → 5.66 | 6.54 → 8.03 | 8.61 → 9.60 | 8.23 → 8.64 |
| levels at the floor | 341 → 134 | 312 → 45 | 293 → 75 | 399 → 242 |
| distinct shapes | 75 → 257 | 470 → 496 | 500 → 500 | 499 → 500 |
| distinct grids | 389 → 441 | 500 | 500 | 500 |
| mean loops | 1.00 → 1.00 | 1.26 → 1.25 | 2.48 → 2.49 | 2.69 → 2.69 |
| mean cpw | 2.00 → 2.00 | 2.08 → 2.06 | 2.80 → 2.73 | 2.95 → 2.92 |

- Delivery stays 500/500 with 0 oracle errors.
- λ = 0.5 / 1 / 2 give Easy 226 / 257 / 258 shapes. λ = 1 is the knee.
- **Cost.** `leaves4` rises (Easy 0.10 → 0.21, Medium 0.51 → 0.71): more long
  words cross the grid once, in the middle. Loops do not drop.
- Files: `out/pick_{none,1,2,0.5}.txt`.
- Follow-up, NOT RUN: the ramp can use the same line. Pick by
  `score − |neff − target(index)|`, which gives a sawtooth inside the tier
  range without a separate band mechanism.

### M2. Inflection expansion blocks real words (word policy)

**Evidence** (`out/words.txt`, `data/built/blocked.tsv`).

- **Lost answers.** `forms()` in `build.py` appends suffixes regardless of
  English morphology:
  - `peer` and `peers` (SCOWL 20, rank 4,717 / 5,308) come from `pee` + `r`;
  - `heroines` from `heroin` + `es`;
  - `crapes` and `craped` (crape is a fabric) from `crap`;
  - `heller(s)` from `hell`;
  - `titer(s)` from `tit`.
- **Words refused even as bonus.** These are classed as slurs:
  - `japes`, `japed`, `japer(s)`, `japing` from `jap` (`jape` itself is an
    answer, so the class is inconsistent);
  - `spicer(s)` from `spic`.
- FINAL §9's claim "Inflection expansion keeps real words only" is
  true for spelling only. The words it keeps are not inflections of the base.

**Correction.** Keep the mechanism and narrow it with two rules, plus a
build check:
1. Add `+es` only after `s x z ch sh o`.
2. One-syllable CVC bases take only the doubled forms (`japped`, not
   `japed`; `titter`, not `titer`). The derivational `+er`/`+y` stay, so
   `fucker`, `shitty` and `sexy` stay blocked.
3. The `lexicon` step fails when an expansion-only hit within the answer
   caps (rank ≤ 40k, SCOWL ≤ 50) has no `reviewed.tsv` entry. Today the hits
   go to a report that nobody has to read.

**Measured** (`words_rules.py`, `out/words_rules.txt`). This reruns S1's own
`build.py` into `review-s2/out/build_*`. The rerun reproduces S1's
`lexicon.tsv` byte for byte, and rules 1–2 change only `forms()`.
- Blocked words: 442 → 430.
- Unblocked: `heroines`, `japes`, `japed`, `japer(s)`, `japing`,
  `spicer(s)`, `titer(s)`, `crapes`, `craped`, `craping`, `crapy`,
  `anally`.
- Newly blocked: `bummers`, `crappers`, `cummers`.
- Answers regained: `crapes`, `japed`, `japes`, `japing`. The japes family
  and `spicer(s)` are bonus-valid again.

A variant that also dropped e-final `+r` freed `peer(s)` but also `raper(s)`
and `toker(s)`, so I rejected it. Under rule 3 these become explicit
`reviewed.tsv` lines:
- `allow`: `peer`, `peers`, `heller(s)`;
- `block`, if the owner wants it: `anally`;
- owner's call: `chink*` (= crack), `gypsy`.

### M3. The flags cannot express "accepted, not listed" (word policy, API)

**Evidence.**
- CONCEPT says filtered words "are not shown as bonus words". FINAL §9 says
  blocked words are "accepted but not listed", and §10's
  `classify → BONUS(listed)`.
- `build.py` gives each of the 328 block-class words the flag string `B`, the
  same as 46,351 ordinary bonus words (`out/words.txt` §4). The engine cannot
  tell them apart, so profanity would appear in the bonus list.
- The asset also ships 93 rows flagged `S` that no code reads: `gen.py` reads
  only `A` and `B`, and a slur is rejected simply by not being `B`.

**Correction.**
- Flags become `ANSWER, BONUS, HIDDEN, GROWABLE`, where `HIDDEN` means
  accepted, scored as a bonus, never listed.
- Slur rows are omitted from the asset.
- The flag width is unchanged, the asset loses 93 rows, and one flag
  meaning disappears.

### M4. Bloom's 9×7 invariant ignores orientation (Bloom, box)

**Evidence.**
- `gen.check` (`gen.py:211`) and `bloom.check_stage` test `max(side) ≤ 9 and
  min(side) ≤ 7`. That is right for levels, which are transposed at
  assembly (`gen.py:493`). Bloom's frozen cells are never transposed.
- `bloom2.py 200 12 none`: **555 of 2,400 stages, in 130 of 200 runs, are 8
  or 9 rows tall.** They break FINAL §0's binding "9 columns × 7 rows for
  every tier, Custom Grid and Bloom".
- **96 of the 200 runs fit neither orientation.** They are taller than 7
  rows at one stage and wider than 7 columns at another, so rendering the
  whole run transposed does not fix it.
- `check_stage` also says "connected" but does not test it. I tested it:
  0 disconnected stages.

**Correction.** In Bloom mode, `check()` tests `rows ≤ 7 and cols ≤ 9`, and
the stage invariant does the same. Measured (`out/bloom.txt`, 200×12):

| Bloom variant | Growth-rule breaks | Runs with a break | Early dissolves (runs) | Rows > box |
|---|---|---|---|---|
| FINAL (orientation-blind 9×7) | 96/800 (12.0%) | 80 | 40 | 555 stages |
| fixed 9 cols × 7 rows | **111/801 (13.9%)** | 90 | 43 | 0 |
| fixed 10 cols × 8 rows | 45/800 (5.6%) | 37 | 16 | 0 |
| fixed 11 cols × 8 rows | 39/800 (4.9%) | 33 | 14 | 0 |
| 9×7 blind, `BLOOM_GROW` 3 / 4 | 12.3% / 11.1% | 80 / 72 | 38 / 26 | 526 / 529 stages |

- With the correct 9×7 box, the true break rate is 13.9%, not 12%. Question
  (b) should be put to the owner with this number.
- Raising the growth penalty barely helps.
- 10×8 with 50×60 stages: 17/200 growth breaks (8.5%), 0 errors.
- Oriented variants: `check_stage` (runs, hang, spellable) 0 errors,
  frozen-word violations 0, disconnected 0, for 9×7, 10×8 and 11×8.
- None of the 54 bridges in FINAL's run re-adds the dropped letter (0 that
  are plain old + 1).
- Oriented 9×7 also produces one `6->6 swap`, a stage below 8 letters that
  does not grow at all.
- `BLOOM_GROW` 3 and 4 each cause terminal resets: 1 and 2 per 200 runs.

## 2. Minors

- **m1. Determinism label.**
  - `-I` implies `-E`, so `PYTHONHASHSEED=99 python3 -I …` ignores the
    variable: `PYTHONHASHSEED=0 python3 -I -c 'print(hash("abc"))'` prints a
    different value on each run.
  - The evidence still holds, because each worker process gets a random hash
    seed.
  - Correction: describe it as "random hash seed per process (`-I`)", or
    drop `-I` for that one run.
- **m2. D separation comes from the constants.**
  - Without the tier constants (`wheel−4`, `[dense]`, `[minLen=4]`,
    `0.03·reveal`), the content part of D overlaps between adjacent tiers.
  - p10–p90: Medium 2.05–3.09, Hard 2.86–3.85, Expert 3.28–4.16.
  - Correction: drop "tiers do not overlap" as evidence. Calibration stays
    NOT RUN.
- **m3. One near-duplicate cap instead of two.**
  - Every plural pair is also a `near_dup` pair, and `plural` binds only in
    Expert.
  - Expert with `ndup 0, plural off`: 1,544 roots certified (−77, −4.8%),
    500/500 delivered, mean neff 8.56 (vs 8.64), loops 2.58 (vs 2.69).
  - That removes `plural_pair`, the `pl` counter, the metric, the gate and
    the oracle line (`out/ndup0.txt`).
  - Recommend adopting it. Expert becomes stricter, which matches CONCEPT's
    "plural pairs limited".
- **m4. Archaic glue.**
  - Rule: 3-letter grid words in Endless and Daily levels need SCOWL ≤ 35.
    It is one condition in `ok()` and binds only Hard and Expert.
  - **Scope it to tier levels, not Custom.** Applied to Custom, `block 3x3`
    falls from 20/20 to 0/20, because a 4-letter wheel has too few SCOWL ≤ 35
    three-letter words (`out/custom_glue35.txt`). All other shapes are
    unchanged.
  - Bloom has its own `ok()` (`bloom.py:17`, SCOWL 50) that my patch did not
    reach, so the effect on Bloom is NOT RUN.
  - Effect on Hard + Expert, 1,000 levels: `ere` 53 → **0**; hits from an
    archaic list (`ere eta lea rhea sere ides lire tor fer ens …`) 155 → 47.
  - Certified roots: Hard 1,263 → 1,129, Expert 1,621 → 1,465.
  - Delivery 500/500, 0 errors (`out/glue35.txt`, `out/archaic.txt`; the file
    names in `archaic.txt` predate a rename, and `pick_pick:1` is
    `pick_1`).
  - Recommend adopting it, instead of an archaic list in `reviewed.tsv`.
- **m5. Bloom duplicates the search core.**
  - `bloom.attach` repeats the move enumeration of `search` (`bloom.py:72-96`
    vs `gen.py:371-408`) and its own strip loop (`bloom.py:108-113` vs
    `strip_hangs`).
  - Correction: `search` takes a start state and a must-contain letter for
    the first move. Bloom calls it at beam 1, then `strip_hangs`.
  - Estimated −40 to −60 Kotlin lines. NOT RUN.
- **m6. The device safety net is dead code.**
  - JVM and ART run the same integer code and StrictMath. The `:tools` test
    is the guarantee. Unverified: this is an argument, not a run.
  - Delete the "next certified root" loop and throw instead. That also
    removes a device-only path that is never tested.
- **m7. Bloom state.**
  - `bloomNext(prev)` also needs the tabu history, the last 6 wheels
    (`bloom.py:206, 216`).
  - `BloomStage` must carry it, and it must survive an app restart.
- **m8. The op-count spec is incomplete.**
  - §2.2 omits the `+1` per candidate word (`gen.py:382`) and the
    `2·|words|` per child (`gen.py:430`). Budgets cut the search, so the op
    rules decide the output.
  - Correction: list every op increment, or say "the Kotlin source defines
    them" and re-pin from Kotlin, as §1 already says for digests.
- **m9. Daily ramp inside a weekday pair.**
  - Mon=Tue, Wed=Thu and Fri=Sat share a tier, so "rises through the week"
    needs the second day of each pair to take a higher D band.
  - NOT RUN, like the ramp.
- **m10. Easy variety (director's observation, partly confirmed).**
  - The loop gate is what limits Easy: 214 of the 241 failing roots fail
    `loops` in every candidate (`out/easy_roots.txt`).
  - `root_rank 12k` with the M1 pick gives 292 roots and 453/500 grids.
  - Dropping the Easy loop gate gives 476 roots and 497 grids, but 337/500
    levels have no loop and cpw falls from 2.00 to 1.77. That conflicts with
    CONCEPT's "open crossword with loops".
  - Recommend: keep the gate, add M1, and set `root_rank 12k`.
  - `root_rank 12k` widens FINAL's declared deviation from CONCEPT's rarity
    axis (~5k): the Easy root cap goes from 8k to 12k, equal to the grid
    cap.
  - Ten years of dailies need about 1,040 Easy days, so each Easy root
    recurs about 4 times (292 roots: about 3.6). Acceptable once the pick
    spreads the grids.
- **m11. The 4-letter Easy wheel is impossible, not merely uncertified.**
  - With `wheel (4,5)`, no 4-letter root passes: a 4-letter multiset has at
    most 5 sub-keys of length ≥ 3, and `minc` is 6.
  - A 4-word ring with family 1 is also near-impossible.
  - FINAL §4.1's reason ("would need its own certified list") should say
    "conflicts with the Easy gates".
- **m12. Small reuse items.**
  - Custom `CAP` copies the Hard caps; reference `TIERS["hard"]` instead.
  - The oracle imports `gen.near_dup` and `gen.plural_pair`, so the variety
    recount is not independent. Say so in §12.
  - The share code's 4-bit generator version wraps after 15 versions.

## 3. Director's observations

| Observation | Status | Evidence |
|---|---|---|
| Easy has 4 words and 0 fully crossed words, and may look dull | **4 words: confirmed** (341/500). **"0 fully crossed": PREMISE WRONG as a dullness signal.** `fullx ≤ 0` is an Easy gate, and a fully crossed word is auto-found, so it would add nothing to trace. The real signal is loops = 1 in 500/500, and 75 shapes with one used 62 times. | M1, m10 |
| Only 241 Easy roots, 389 grids in 500 | confirmed | reproduced; after the fixes: 292 roots, 453 grids |
| `ere` 53 times in 2,000 levels | confirmed (29 Hard + 24 Expert) | m4 brings it to 0 |
| Easy rank cap 12k vs CONCEPT ~5k | confirmed, and justified | at 5k, 5-letter roots have a median of 4 candidate classes (reproduced) |
| Bloom breaks its rule in 12% of growth stages | confirmed (96/800), and **understated**: 13.9% once the box is oriented | M4 |
| Expert reaches 10+ words in 9×7 on 5% of roots | confirmed for roots (box table floor 10: 10/200). Delivered levels with neff ≥ 10: 15/500 (3%), or 60/500 (12%) with M1 | `out/pick_none.txt`, `out/pick_1.txt` |

## 4. Minimality and the Kotlin estimate

**Removable, all measured or trivial:**
- the `plural` cap (m3);
- the `S` rows (M3);
- the device safety net (m6);
- Bloom's own placement loop and strip loop (m5, NOT RUN).

**Keep.**
- The derived retry seeds. Without them the probe seed's fixed level would
  serve 80/154/186 of the Easy/Hard/Expert levels instead of 27/46/67. It is
  one list.
- The root-only `hang` gate. It is one line that enforces a binding rule.

**Not removable:** Custom's CSP. A fixed shape and a free layout are
different problems.

**Size.** The prototype has, in non-blank, non-comment lines before
`__main__`: `gen` 452, `custom` 214 (including the test-shape table),
`bloom` 242 (including `check_stage`).

FINAL's 1,100–1,150 omits parts the prototype does not have:
- the binary lexicon codec (front coding, bit packing);
- the `dailies.bin` codec;
- `classify`;
- Level and Bloom-stage serialisation for save and resume;
- the ramp.

My estimate, unverified: **1,200–1,350** as specified, and **1,150–1,250**
after m3, m5, m6 and M3. `:tools` at about 430 is plausible; M2 adds about 5.

## 5. Owner questions: my recommendations

**(a) Expert box: 10×8 with 10–14 words.**

Measured through the full chain. The first pair has M1 only
(`out/pick_1.txt`, `out/expert108.txt`). The second pair has all corrected
deltas: M1, m3 and m4 (`out/joint.txt`, `out/joint108.txt`).

| Expert | 9×7, 8–12 | 10×8, 10–14 | 9×7 joint | 10×8 joint |
|---|---|---|---|---|
| certified roots | 1,621/4,227 | **2,145** | 1,401 | **1,924** |
| delivered / oracle errors | 500/0 | 500/0 | 500/0 | 500/0 |
| mean neff | 8.64 | **10.80** | 8.53 | **10.79** (10: 228, 11: 175, 12: 75, 13: 16, 14: 6) |
| mean loops | 2.69 | 3.15 | 2.57 | 3.15 |
| cell size at 360×640 (FINAL formula) | 29.6 dp | 25.9 dp | 29.6 dp | 25.9 dp |

In 9×7 Expert has fewer words than Hard (8.64 vs 9.60 with M1), which
inverts CONCEPT's word-count axis. 10×8 restores it, conforms to "10–14",
certifies more roots and needs only one per-tier box constant. Cells are not
touch targets (tracing is on the wheel), so 26 dp affects only legibility.
Op budgets are unchanged; ms in 10×8 is NOT RUN.

**(b) Bloom last resorts: accept the bridge and early dissolve, after the
M4 fix.**

- Even an oriented 11×8 box still breaks the rule in 4.9% of growth
  stages, so no box removes the need.
- Qualification: the chain's third step (`swap`, below 8) does not grow at
  all. It fired once in 200 runs at oriented 9×7, and 0 times at 10×8.
- "Stage skipped" would add a third stage kind and still has to give the
  player something to find while HP drains.
- The bridge keeps the "+1 length" the player sees.
- If the owner allows it, an oriented **10×8 Bloom box** cuts breaks from
  13.9% to 5.6% and early-dissolve runs from 43 to 16 per 200. CONCEPT's
  "camera eases out to fit the larger grid" already allows a larger grid.

## 6. Corrected design deltas (against FINAL v2)

| § | Change |
|---|---|
| 2.3 | The best gated candidate is ranked by `score + neff` (M1); the beam key is unchanged. |
| 2.2 | Bloom mode checks `rows ≤ BOX_H, cols ≤ BOX_W` without transposition (M4). List every op increment, or defer to Kotlin (m8). |
| 3.1, 3.4, 4.1 | Delete `plural`; Expert `ndup 0` (m3). |
| 4.1 | Easy `root_rank 12k` (m10). New row: 3-letter grid words in tier levels need SCOWL ≤ 35, not in Custom (m4). Fix the 4-letter-wheel reason (m11). **Joint run of all deltas** (`out/joint.txt`): certified Easy 292/606, Medium 734/855, Hard 1,129/2,716, Expert 1,401/4,227 (9×7) or 1,924/4,227 (10×8, 10–14). 500/500 delivered per tier, 0 oracle errors. Mean neff 5.62 / 8.03 / 9.62 / 8.53 (10×8: 10.79). Distinct Easy grids 453/500. |
| 1, 9 | Flags `ANSWER, BONUS, HIDDEN, GROWABLE`; no slur rows (M3). |
| 9 | Inflection rules 1–2 (M2, measured 442 → 430 blocked); the build fails on unreviewed expansion hits; add `allow` for `peer(s)` and `heller(s)`. |
| 1 | Delete the device safety net (m6). |
| 8.2 | `BloomStage` carries the tabu list (m7). Break rate 13.9% at oriented 9×7 (M4). Bloom reuses `search` + `strip_hangs` (m5). |
| 5, 7 | D separation is by construction (m2). The determinism run used random per-process hash seeds (m1). |
| 11 | Size 1,200–1,350 as written, 1,150–1,250 after the deltas (unverified). |
| 13 | Q1 and Q2 with the numbers in §5. |

## 7. Not run / unverified

- Kotlin, JVM and ART timings, and Kotlin line counts.
- The ramp and sawtooth, `dailies.bin`, and D calibration.
- Gate ablation (`ablate.py`) was not rerun. FINAL §6's table is S1's.
- m4 for Bloom (Bloom has its own `ok()`).
- Expert 10×8 ms per level.
- The m5 Bloom refactor.
- The M2 build check (rule 3) is specified only; rules 1–2 were run.

## 8. Reproduce

```
cd design/generator/review-s2
python3 -I -B bench2.py 500 easy,medium,hard,expert none     # baseline = S1
python3 -I -B bench2.py 500 easy,medium,hard,expert pick:1   # M1
python3 -I -B words.py ../final-proto/out/bench500.json      # M2 audit, M3, glue SCOWL
python3 -I -B words_rules.py                                 # M2 narrowed rules via S1's build.py
sh run_queue.sh      # glue35, ndup0, Bloom variants (M4), Expert 10x8
sh run_queue2.sh     # Custom under m4, certify cmp for M1, joint run, Bloom recheck, S1 reruns
python3 -I -B certify2.py out/v_easy_rr12 easy none --tier-json '{"easy":{"root_rank":12000}}'
```

---

# Round 2: verification of FINAL v2 (S1's post-review version)

**Verdict: SIGN.** All 16 items are fixed. I reproduced each fix rather
than relying on the changelog. Every headline number reproduces
byte-for-byte on the final code. The m5 refactor changes no tier output and
introduces no Bloom invariant violation. I found no new major. Six minors and
three nits are listed in R3; none blocks signing. S1's files are untouched:
`find ../final-proto -newer v2/run_v2.sh -type f` prints nothing. Nothing
is committed.

Scripts are in `v2/`; outputs are in `out/v2_*`. Runs that write files
(`certify.py`, `bloom.py`) ran in a scratch copy of `final-proto/`.

## R1. Headline reruns (final code, 15:02 `gen.py`)

| Check | Result | File |
|---|---|---|
| Build `build.py` into scratch | `lexicon.tsv`, `blocked.tsv`, `build_report.txt` byte-identical to S1's | (scratch) |
| Build rule "unreviewed hit fails" | removing `peer` → `build failed: … peer<pee`; removing `asses` → fails; with no `heroines` line the build passes (it is no longer an expansion hit) | (scratch) |
| `selftest.py` | ALL OK, `classify` → HIDDEN/BONUS/NONE/GRID/NONE | `out/v2_selftest.txt` |
| bench 500 × 4 (`-I`) | 500/500, 0 empty, 0 oracle errors per tier; digests `f5ffc11e / 6ff7330d / 58b07932 / c7edef90` = S1's | `out/v2_bench.txt` |
| bench, `PYTHONHASHSEED=4242`, no `-I`, reversed order | same four digests | `out/v2_bench_h4242_rev.txt` |
| certify (scratch) | 293/607, 735/855, 1,134/2,718, 1,933/4,228; all four lists `cmp`-identical to S1's | `out/v2_certify.txt` |
| `custom.py 20` | identical to S1's `out/custom.txt` except the ms column | `out/v2_custom.txt` |
| `audit.py` on my bench JSON | identical to S1's `out/audit.txt` | `out/v2_audit.txt` |
| `ablate.py 200` (NOT RUN in round 1) | identical to S1's `out/ablation.txt` | `out/v2_ablation.txt` |
| `bloom.py 200 12` (scratch) | digest `13250bb16fd7`, 0 invariant errors, resume 20/20 = S1's | `out/v2_bloom_s1.txt` |
| Bloom 9×7 / 50×60 / `PYTHONHASHSEED=777` | digests `f3c147bd9377` / `742e61c77dca` / `13250bb16fd7` = S1's | `out/v2_bloomcheck.txt` |
| S1's old attach (`out/m5/bloom_attach.py`), 10×8, SCOWL3 35 | digest `c88386911afe` = S1's | `out/v2_bloomcheck_oldattach.txt` |

S1's N=500 outputs (`bench500.*`, `audit.txt`, `ablation.txt`, `custom.txt`)
are dated 14:51–14:56, before the final `gen.py` (15:02). My reruns on the
final code reproduce all of them exactly, so they are valid.

## R2. The 16 items

| Item | Status | My evidence |
|---|---|---|
| M1 pick | **fixed** | `gen.py:457` `score(mm) + mm["neff"]`. At the floor: 138/41/87/225 (was 341/312/293/399); means 5.65/8.04/9.55/10.78. **Regression test:** S1's v2 `gen.py`, unmodified, on the v1 lexicon (`data/built/v1/lexicon.tsv`, `cmp`-identical to my round-1 copy) with my round-1 joint certified lists gives digests `c48f6025f765 / 4f45bd1b8d55 / 82333441e6dd / 575fcaaf7fb3`. These are exactly my round-1 joint digests (`out/joint.txt`, `joint108.txt`). So the v2 tier generator equals v1 plus my deltas, byte for byte (`out/v2_regress.txt`). |
| M2 inflection | **fixed** | Narrowed `forms()`. peer/peers are A; japes A; spicer(s) and titer(s) B; heroines B (SCOWL 55, so not an answer, but no longer blocked). The build-fail rule works (R1). Compared with my narrowed build: S1 adds more allows (bloodied, breasted, craps, sucked, sucking) plus the director's calls (`out/v2_words.txt`). |
| M3 flags | **fixed** | Flag combos are only AB, ABG, B and H. H never co-occurs with B or A. 0 blocked words carry B. 0 slur-class words are in the lexicon. Every block-class ENABLE word is H. The listed bonus set is built from `bonusKey` (B only), so a hidden word cannot be listed, by construction. |
| M4 Bloom orientation | **fixed** | My checker tests raw rows ≤ 8 and columns ≤ 10, without transposing, using its own run and connectivity code (not `oracle.py` or `check_stage`). Result: 0 box, run, connectivity, hanging, frozen or cap violations across 200×12, 1000×12, 50×60 and 9×7 (box 9×7 checked as such). The strict frozen assertions (every added word in the grid; every dissolved word that was not re-added absent) also ran on all four (`out/v2_bloomcheck_strict*.txt`). |
| m1 determinism label | fixed | §7 reruns without `-I`; my hash-seed-4242 reversed run matches. |
| m2 D | fixed (doc) | §5 says that separation is by construction. |
| m3 one near-dup cap | fixed | `plural` deleted from code, gates and oracle; Expert `ndup 0`. Covered by the regression digests above. |
| m4 glue SCOWL | fixed | `scowl3 = 35` in all four tiers and in Bloom. `ere` = 0 in 2,000 levels. Custom has no `scowl3`; `block 3x3` is still 20/20. |
| m5 Bloom reuse | **fixed, no regression** | Tiers: regression digests above, all four certified lists identical. Bloom: no invariant violation in my checker. 1000×12, both at SCOWL3 35: shared search 293/4,002 breaks (7.3%; 232 bridge, 59 early dissolve) vs old attach 280/4,003 (7.0%; 162 bridge, 117 early dissolve, 1 reset) (`out/v2_bloom1000.txt`). The 200-run gap of 65 vs 61 is noise, as S1 said. The shared search halves early dissolves, the break that destroys solved words. The director's alternative (old attach without the 3-letter rule, SCOWL3 50, "5.8%" at 200 runs) gives 262/4,006 (6.5%) at 1000×12, but with 116 early dissolves and archaic 3-letter words. The old attach also adds up to 3 new words in 1,490 of 11,000 stages (mean 1.83 vs 1.75), where the shared search keeps the 2-word cap (`out/v2_added.txt`). So the comparison is not at equal word counts. **The director's single-loop decision is supported, not contradicted.** |
| Wheel-word fix | **fixed** | `cands … w != first` (`gen.py:372`). 51 growable keys are answer words (I recount 51). In 1000×12, 15 stages have a wheel key that is itself a word, and that literal word is attached in 5 of them (e.g. seed 844, stage 2: `allow`). Before the fix this was impossible by construction (`out/v2_added.txt`). For tiers `first == root`, so behaviour is unchanged (regression digests). |
| m6 safety net | fixed | No device path in `endless()`; the §1 text says so. |
| m7 Bloom state | fixed | Resume from a record holding only `{stage, wheel, words, tabu}`: 200/200 equal to the uninterrupted run (`out/v2_tabu.txt`). All 39 tabu reuses (200×12) are the documented exception (every candidate of that mode was tabu); 0 others. |
| m8 op spec | fixed | §2.2's five increments match `gen.py` lines 215, 256, 395, 401 and 449, and there are no others. |
| m9 daily ramp | fixed (doc) | §2.5, labelled NOT RUN. The certification argument for `score − |neff − target|` holds, because the pick draws no RNG. |
| m10 Easy variety | fixed | `root_rank` 12k; 293 certified; 455 distinct grids, 237 flip-normalised shapes in 500. Director keeps 12k. |
| m11 4-letter wheel | fixed (doc) | §4.1. |
| m12 reuse items | fixed | `custom.py` reads `TIERS["hard"]`; §12.7 states that the oracle is not independent; §8.1 documents the version wrap. |

## R3. Remaining findings (all minor or nit; none blocks)

**n1. Bloom "bridge" sometimes is a plain grow, with the wrong `must`
letter (minor, Bloom).**
- `next_wheels("bridge")` drops a letter and adds a pair. When the pair
  contains the dropped letter, the result is just old + 1. `must = ch[-1]`
  can then be the re-added old letter instead of the new one.
- 1000×12: 9 stages are labelled bridge but are old + 1. This overstates
  breaks by 9/293. In one stage (seed 241: `eefilrs` → `beefilrs`, added
  `fee`) the new letter `b` is in no new word.
- Fix: set `must` to the letter of `key(x)` minus the old wheel (a
  multiset difference), and label the stage from the net change. No new
  mechanism.

**n2. A word dissolved in a stage can come back in the same stage (minor,
Bloom).**
- 1000×12: 201 of 12,000 stages (1.7%). In 143 of them the word returns at
  the same cells, so the player sees a solved word fade and reappear
  unsolved.
- Not an m5 regression: S1's old attach does it 267 times (162 at the same
  cells).
- Fix (measured): pass the dissolved words to `attach` and filter them from
  `cands` in `search`. That is one condition in `search` and one parameter.
  Result: re-adds 201 → 0, breaks 293 → 293 (`out/v2_bloom_fixes1000.txt`,
  variant `b_ban`).

**n3. `must` with a duplicated letter does not force the new copy
(minor, spec wording).**
- `must not in w` passes when the new letter was already in the wheel. In
  1,297 of 12,000 stages (10.8%), every new word is spellable from the
  previous wheel. Old attach: 1,409.
- Tightening it to `w.count(must) == root.count(must)` (two tokens) gives
  2 such stages, but breaks rise from 7.3% to 8.7% (variant `b_must`).
- Recommend: keep the behaviour and reword §8.2 to "contains the new
  letter (a duplicate letter may be served by its old copy)". The owner
  may prefer the strict rule.

**n4. S1's Bloom frozen check skips most stages (minor, test gap).**
- `bloom.py:313` exempts `swap8`, `dissolve` and `reset`, which are 1,414
  of 2,400 stages (1,400 `swap8` and 14 `dissolve`).
- My checker covers them: every kept word keeps its letters and cells, and
  every dissolved word that was not re-added is absent. 0 violations.
- Fix: assert `old − dissolved ⊆ new` on every stage. §12.15 should say so.

**n5. Slur-class inflection hits outside the answer caps are not reviewed
(minor, word policy; same class as `spicer` in round 1).**
- The build-fail rule covers only hits inside the answer caps. 32 slur-class
  `+infl` rows are dropped from the lexicon unreviewed, so they are refused
  even as bonus words.
- Some are ordinary words in another sense: `chinked` (filled gaps),
  `dyked`/`dyking` (dikes), `fagging` (toiling), `fagoting`/`fagoted`/
  `fagoter(s)` (embroidery, bundling), `retarder` (a set retarder).
- Split of the 32: 20 are expansion-only (19 in ENABLE). The other 12
  (`chinks`, `coons`, `krauts`, `gooks`, `spics`, `wogs`, …) are direct
  matches of the lists' own patterns, so they are a list-policy call for
  the owner, not an expansion defect. The bases (`chink`, `dyke`, `fag`) are
  policy calls too.
- Fix: extend the review rule to slur-class expansion hits in ENABLE, at
  any rank. A slur hit drops the word from the asset entirely, so the
  answer caps are the wrong scope for it.

**n6. FINAL §13 is stale (minor, doc).**
- Questions 1–3 (Easy cap, the Bloom loop choice, the word calls) are now
  director decisions.
- §13 should also list the CONCEPT edits these decisions need:
  - Bloom: "the new wheel … contains the previous ones" now has
    owner-accepted bridge and early-dissolve exceptions (≈ 7–8% of growth
    stages);
  - the Easy rarity cap (~5k → 12k).

**Nits.**
- `gen.py:374` `pool[root] = 1` is dead. In tiers the root is always in
  `used`, which `check` tests first. Bloom is open mode and never reads
  `pool`. Delete it.
- `bloom.rebuild` counts `n3` twice when the first word has 3 letters
  (`new_state` puts the root, then the loop puts it again). This is
  harmless because Bloom's `s3` is 99. Reset `n3`, or build from an empty
  state.
- `out/run_all.log` does not match `run_all.sh` (for example
  `BLOOM_SCOWL3=35` vs `=50`). The log is from an earlier run; the outputs
  match the script. §1 says "a failed probe throws", but the prototype's
  `endless()` returns None, which the bench reports as EMPTY.

**Observation (not a defect).** Expert in 10×8 puts 225/500 levels at
neff 10, and only 22 levels reach 13–14. In practice the 10–14 range is
10–12. Raising it would need the box, not the pick.

## R4. Not run / unverified (round 2)

- Kotlin, JVM and ART: speed, line counts, StrictMath on ART. The §11
  estimate (≈ 1,200–1,300 + 445) is plausible against my round-1 range plus
  the codecs; I did not check the prototype line counts in §11, because my
  counting rule differs.
- Ramp, `dailies.bin`, D calibration.
- n1 fix: not measured. n2 and n3 fixes: measured only in scratch variants,
  not proposed as code in S1's files.
- The round-1 scripts (`patched.py`, `bench2.py`, …) patch S1's `gen.py`
  text, which v2 changed. They reproduce round 1 only against a v1 copy.

## R5. Reproduce (round 2)

```
cd design/generator/review-s2
sh v2/run_v2.sh                                   # R1 reruns, regression, Bloom checks, ablation
python3 -I -B v2/words_v2.py                      # M2/M3 lexicon audit
python3 -I -B v2/tabu_v2.py 200 12                # tabu legitimacy, minimal-record resume
python3 -I -B v2/added_v2.py 1000 12 [PROTO]      # new words per stage, literal wheel-word attachments
python3 -I -B v2/bloomcheck_v2.py 1000 12 [PROTO] # Bloom checks; PROTO = old-attach or patched copy
```

---

# Round 3: verification of FINAL v4 (commit 07d9d89)

**Verdict: SIGN.** Every v4 claim I could test reproduces. The no-repeat
rule holds under an independent grid-only checker over 112,320 distinct
stages (56,160 per swap floor; prefix overlaps removed), including
save/resume and 12 distinct resets. The golden files regenerate
byte-identical from a fresh build. An oracle written from FINAL's text,
not from S1's functions, finds 0 failures in them. The hazard probe finds
no sort-key tie, signed zero, NaN or float `sum()`. **No finding requires
a change to a golden output; the proposed golden additions only add
entries.** Conditional: if S1 or the director acts on v4-3 or on the
6-key swap cluster (V2-B) by changing the growable set, the G flags change,
and with them `lexicon.json` (tsv sha, growable counts) and possibly
`bloom.json`. All findings are minor: spec text that lags the code
(golden catches every case), gaps in golden coverage, and long-run resets
past stage 250.

Method: S1's files are read only. Reruns use a scratch copy of
`final-proto/` built from scratch:
`build.py` → `certify.py` → `golden.py` (`v4/run_v4a.sh`). Outputs are in
`out/v4/`.

## V1. Headline reruns

| Claim | Mine | Evidence |
|---|---|---|
| build output | `lexicon.tsv`, `blocked.tsv`, `build_report.txt` byte-identical (random hash seed) | `out/v4/queueA.log` |
| certified 283 / 732 / 1,133 / 1,864 | all 4 `viable_*.txt` byte-identical | `out/v4/queueA.log` |
| bench digests `7b9cb1bc…`, `4b3c35fc…`, `44e130a2…`, `8d95c03d…`; 500/500, 0 oracle errors | identical; also under `PYTHONHASHSEED=4242 --rev` | `out/v4/bench500*.txt` |
| selftest | ALL OK | `out/v4/selftest.txt` |
| Custom 15 shapes 20/20, lattice 0/20 | identical table except the wall-clock ms column | `out/v4/custom.txt` |
| Bloom 200 × 12 digest `179ff3ff` | `179ff3ffdcb1` from my checker's own run loop | `out/v4/bc_200x12_s3.txt` |

`queueA.log` and `queueB.log` are from the clean rerun (17:21). The first
run's golden comparison loop broke on the space in the path, and its
`bc rc=2` lines are superseded by `run_v4c.sh` / `queueC.log`.
| golden byte-identical | 7/7 files identical under `PYTHONHASHSEED=12345` and under `-I` (random hash seed) | `out/v4/queueA.log`, `out/v4/golden_cmp_I.txt` |

## V2. The five v4 items

**A. No word repeats in a run: holds.** `v4/bloomcheck_v4.py` derives the
history from the grids alone; it does not read `used`. A word visible at
stage k that was visible earlier, and is not the same placement kept from
stage k−1, counts as a repeat. It also checks two copies of one word in a
grid, grid runs = word list, and `used` against the grid's
first-appearance order and append-only growth.

| Runs × stages (swap floor) | Repeats | Resets crossed | Resume from minimal record `{stage, wheel, words, tabu, used}` | Control: `used` emptied at resume |
|---|---|---|---|---|
| 1000 × 12 (3) | 0 | 0 | 1000/1000 equal | 250/250 diverge, 38 repeat |
| 1000 × 12 (1) | 0 | 0 | 1000/1000 | 250/250 diverge, 29 repeat |
| 200 × 60 (3) | 0 | 0 | 200/200 | 50/50 diverge, 23 repeat |
| 200 × 60 (1) | 0 | 3 | 200/200 | 50/50 diverge, 28 repeat |
| 32 × 300 (3) | 0 | 1 | 32/32 | 8/8 diverge, 8 repeat |
| 64 × 600 (3) | 0 | 2 | 64/64 | 16/16 diverge, 16 repeat |
| 64 × 600 (1) | 0 | 7 | 64/64 | 16/16 diverge, 16 repeat |

- The resume point is pseudo-random per run, stage 2 to the end. The
  record is JSON round-tripped and stripped of `kind`, `added`,
  `dissolved`, `ops` and `tried`.
- The control shows that `used` is load-bearing and that carrying it, not
  deriving it, is necessary.
- `used` matches the grid history exactly: 0 duplicates, 0 order
  mismatches, 0 words that were never visible.
- My v2 strict checker (`v2/bloomcheck_v2.py`) on v4 code, 1000 × 12 and
  200 × 60: 0 box, connectivity, hanging, caps, frozen, re-add or
  missing-word errors. So the v3 fixes n1, n2 and n4 hold under my code,
  not only under S1's counters (`out/v4/bc2_*.txt`).
- The 6 + 26 tabu reuses are all legal (every candidate was tabu;
  `out/v4/kinds_*.txt`).

**B. Restarts: gone up to 60 stages, rare beyond.**
- **Reproduced:** 0 resets at 1000 × 12 and at 200 × 60
  (`out/v4/bc_1000x12_s3.txt`, `bc_200x60_s3.txt`).
- **Long runs:** 1 reset in 32 × 300 and 2 in 64 × 600. They are seed 4 at
  stage 268 (wheel `aginntuv`) and seed 56 at stage 462 (`cgiiinnt`), with
  411 and 732 used words. Floor 1 gives 7 resets in 64 × 600, at stages
  315–504 (`out/v4/bc_64x600_s*.txt`, `trap.txt`).
- **Cause, measured** (`v4/resetcause_v4.py`, `out/v4/resetcause.txt`):
  - `aginntuv` has 4 swap neighbours, 3 after tabu; `cgiiinnt` has 5,
    1 after tabu.
  - Recomputing each reset stage from its saved previous record with
    `used` emptied gives a normal `swap8` (tried 2 and 1).
  - So the no-repeat ban, after 411 and 732 used words, blocks every
    candidate at a low-degree wheel.
- FINAL says "reduced, not proven impossible", which is accurate. It
  measured no run longer than 60 stages: see minor v4-3.

**Swap floor and variety (state numbers, `out/v4/graph.txt`).**

| | Floor 1 (v3) | Floor 3 (v4) |
|---|---|---|
| keys 4…8 | 483 / 718 / 1,382 / 3,034 / 6,553 | 467 / 672 / 1,218 / 2,405 / 4,299 |
| 8-keys reachable by grow from the 211–219 start keys | 2,142 | 1,950 (−9%) |
| 8-key swap graph: components (largest) | 134 (6,182) | 3 (4,289) |
| closed clusters < 10 keys | 132 clusters, 353 keys | 2 clusters, 10 keys |
| swap degree p10 / p50 / p90 | 1 / 5 / 13 | 3 / 7 / 16 |

| Measured (`out/v4/bc_*`) | Floor 1 | Floor 3 |
|---|---|---|
| 1000 × 12: growth breaks | 340/4,001 (8.5%) | 279/4,002 (7.0%) |
| 1000 × 12: distinct wheels · 8-wheels · placed words | 4,840 · 3,447 · 6,702 | 4,171 · 2,872 · 6,424 |
| 200 × 60: per-run distinct wheels (of 60) · revisits · tabu fallbacks | 56.66 · 668 · 440 | 59.01 · 198 · 26 |
| 200 × 60: distinct 8-wheels · placed words (all runs) | 4,204 · 7,100 | 3,598 · 6,902 |

Verdict: the cut does not hurt what a player sees. Within a run, floor 3
gives more distinct wheels, a third of the revisits and a seventeenth of
the tabu fallbacks. Across runs the pool shrinks: distinct 8-wheels fall
14–17% and placed words 3–4%. That is a fair price for removing 132 trap
clusters. One reachable closed cluster survives:
`{cdeffisu, ceffissu, ddeffisu, deffissu, deffisux, effissux}`, reached
from 7-keys `ceffisu` and `deffisu`. By construction a run that enters
it can leave only through a reset: swap8 candidates are swap neighbours in
G[8]. How soon it resets is not measured. No run entered it in 1000 × 12 or 64 × 600
(`out/v4/trap.txt`). The other small cluster (`…guzz…`) has no grow parent.

**C. logRank: exact where used.**
- `LOG_TH` is recomputed with my own exact integer search and equals the
  golden table.
- `logRank(r)` = exact floor(20·log10 r) for every r ≤ 99,999. The check
  takes a float guess and corrects it by integer powers. The float formula
  itself never differs in that range either.
- The largest lexicon rank is 80,775, below saturation at 89,126.
- logRank is not equivalent to v3's float `log10` (it is quantised). The
  digests changed by design, as §17 says.

**D. Golden.** See V4.

**E. API.**
- `classify(level, traced, found)` and `autoFound` match `Api.kt`.
- The §10 paragraph "One difference with `Api.kt`" is stale: commit
  07d9d89 already changed the `Api.kt` comment (nit v4-n1).

## V3. Kotlin port hazards (beyond S1's grep)

Probe (`v4/hz.py`, `v4/hz_run.py`): a scratch copy replaces `sorted`,
`min`, `max` and every `.sort` in `gen.py`, `bloom.py` and `custom.py`
with drop-ins. They compute each key once, in list order, stable, exactly
as the builtins do. They record per call site:
- ties between distinct elements,
- float zeros of either sign,
- NaN.

Coverage: 240 Endless levels (4 tiers × 60, including indices n, n+1 and
2n+5 past the end of the list), 1,280 Bloom stages (40 × 20 + 4 × 120),
and 32 Custom fills.
- **Digests are identical with and without the probe.**
- **0 ties, 0 zeros, 0 NaN at every probed call site.** Every key tuple
  is unique, so not even sort stability is needed.
- **Float sum: 0.** The drop-in `sum` flagged no float operand in about
  6.2 million calls (`gen.py` 9 sites, `custom.py` 3), with digests
  unchanged (`out/v4/hz_probe_*.txt`). Python 3.12+ compensates float
  sums and Kotlin would not, but there are none.
- **Set and dict order (by reading the code, not by a run).** Hash-seed
  runs cannot detect the iteration order of sets of int tuples, because
  those hashes do not depend on the seed. So this verdict rests on reading
  every set in the generation code:
  - `gen.py` iterates no set (`cells`, `pool`, `pref` and `seen` are
    dicts; `ban` is membership only);
  - `bloom.py` uses `ban` for membership only;
  - `custom.py` iterates the `cells` set only inside `sorted()` (`:30`,
    `:43`, `:122`) or order-free reductions (`min`/`max` at `:44`, `:65–66`,
    `:100`, `:212–213`).

  Dicts are iterated in insertion order (for example `next(iter(cells))`
  in `bloom.dissolve`, whose result is order-free anyway). Kotlin needs
  `LinkedHashMap`, as §1 says. The `−0.0` vs `Double.compareTo`
  trap does not arise in practice. Kotlin should still compare doubles by
  value, not with `compareTo`.

Hazards the code has but FINAL §1 does not list. Golden would catch each
(`out/v4/golden_oracle.txt`; counts from the golden files):

| Hazard | Where | Golden cases that expose it |
|---|---|---|
| Python `/` on ints is true division | `score`: `2 * min(loops, 4) / 4`; `elbow`, `fill`, `cpw`, `mean_len`, `lrank` | 126/200 levels have odd `min(loops, 4)`; all 200 have fractional metrics |
| `(-n) % 5` is non-negative in Python | share-code padding, `custom.encode` | 19/20 codes have pad > 0 (Kotlin needs `Math.floorMod`) |
| `Σ ord(ch) << 5i` needs 64-bit | `generate` stream seed | up to 42 bits over certified roots (Int would wrap) |
| `mix(i, k) & 0x7FFFFFFF` | Endless fallback seeds | 36 golden levels at steps 1–2 |
| share-code value wider than 64 bits | `custom.encode`/`decode`, `crc8` | up to 15 + 63 + 24 + 8 = 110 bits; a `Long` would truncate silently; golden `crc8` has a 71-bit vector and 18/20 golden codes exceed 64 bits (12–21 characters) |

Integer division of negatives: every `//` and `%` in the three files
works on non-negative values, except `(-n) % 5` above. `round()`
appears only in report prints. `build.py` has no floats. Its rank ties
break on the word, and it rebuilds byte-identically under a random hash
seed.

## V4. Golden files as Kotlin oracles

- **Reproducible:** byte-identical from a fresh build and certify, twice,
  under two hash-seed settings (V1).
- **Self-consistent: 0 failures** (`v4/golden_oracle_v4.py`,
  `out/v4/golden_oracle.txt`). My own code, written from FINAL's text,
  recomputes:
  - SplitMix64 `next`, `below`, `unit`, `mix`; the Feistel `perm_index`,
    including a bijection check; `LOG_TH`, `log_rank`, sub-multisets and
    CRC-8;
  - lexicon counts and both sha256 values;
  - certified lists;
  - for each Endless level: the root (`perm`/`mix`), the seed of its step,
    normalisation, grid = words = runs, the tier box, spellability, answer
    and caps, every §3.1 metric (exact `Fraction` quotients), `score`, D by
    the §5 text (`−0.4·cpw`, bit-equal to the code's `0.8·(cpw/2)`), the
    reveal count and that reveals are distinct crossing cells, `autoFound`,
    and all gates and caps;
  - Custom: slots cover the shape, letters agree, words are spellable, and
    the code round-trips;
  - Bloom: every golden stage equals `next_stage(seed, minimal previous
    record)`, plus `used`, tabu, box, runs and no-repeat.

  Honest scope: the Bloom and Custom outputs are replayed and
  validity-checked with S1's functions, not re-derived by independent
  code. Wheel order and the choice of reveal cells (RNG draws) are pinned
  only by the byte regeneration.
- **Coverage gaps** (`v4/cov_v4.py`, `out/v4/golden_coverage.txt`: lines
  the golden cases never execute; see minor v4-1):
  - Bloom: the `reset` path (`bloom.py:234–235`), dissolve exhausted
    (`:132`, `:147`, `:223`), a swap below 8, and the dissolve-via-bridge
    retry (fix B). 1000 × 12 has 2 such retries (seed 264 stage 3, seed 716
    stage 3) and 2 swaps below 8 (`out/v4/kinds_1000x12.txt`).
  - Endless: index ≥ n never occurs (max index 49 < 283), so the `i div n`
    wrap of the salt is untested.
  - `classify` (`gen.py:117–123`) has no vectors. `shapeErrors` has none
    (`custom.py:26–46`, `:105`).
  - The build-time root list (`gen.py:493–506`) is pinned only indirectly,
    through `certified.json`.

## V5. Findings (all minor; none changes a golden output)

**v4-1 Golden coverage gaps (minor).** The gaps are listed in V4. Since
`(seed, BloomStage)` is the whole save state, single-step cases close the
Bloom gaps cheaply: a `bloom_next.json` of (seed, prev record) → next
record. Candidates:
- seed 4 stage 267 → 268: reset;
- seed 264 stage 2 → 3: dissolve via bridge;
- a swap-below-8 stage from 1000 × 12.

Also add Endless indices n, n+1 and 2n+5 per tier (the probe driver
already runs them; `v4/hz_run.py`), `classify` vectors (GRID, BONUS,
HIDDEN, FOUND, NONE, unspellable, a found word that is also an unsolved
grid word) and a few `shapeErrors` cases. The FOUND cases need prototype
work first: the prototype's `classify(w, grid, wheel)` has no `found`
argument (Api.kt has one). These add golden entries and
change none.

**v4-2 Spec text lags the code (minor; golden catches every case).**
- §2.5 gives the fallback seeds as `mix(i,1)`, `mix(i,2)`; the code masks
  them with `& 0x7FFFFFFF`.
- FINAL does not state the `generate` stream seed
  `mix(GEN_VERSION, tierId, seed, Σ ord(ch) << 5i)` (42 bits).
- The §1 hazard list lacks Python true division, `(-n) % 5` and the
  64-bit shift (V3 table).
- §18 calls the Endless field `score`, but it is the pick key
  `score(m) + neff`.

The Kotlin porter reads `gen.py`, so none of this blocks, but §1 calls the
prototype the reference *and* lists hazards: the list should be complete.

**v4-3 Long-run resets unmeasured in FINAL (minor).**
- Measured: 0 resets at ≤ 60 stages, 1 in 32 × 300, 2 in 64 × 600 (first
  at stage 268).
- §8.2 should say that the 21,600 stages are all at ≤ 60 stages, and give
  the 600-stage figure.
- The cause is measured (V2-B): the no-repeat ban empties every candidate
  at a wheel with 4–5 swap neighbours. The reset is a fresh board with no repeat, so CONCEPT's
  "never runs out" still holds.
- §8.2's "no compound bridge + early dissolve observed" holds at 200 runs;
  1000 × 12 has 2.

**Nits.**
- v4-n1: the §10 "one difference with `Api.kt`" paragraph is stale (the
  comment is already fixed).
- v4-n2: §1 says `used` is "about 230 bytes after 100 stages" at 17-bit
  ids. Measured growth is about 1.6 words a stage (p50 99 at stage 60, 476
  at 300, 947 at 600). That is about 165 ids, or about 350 bytes; even
  §1's own 1.8 words a stage gives about 380.
- v4-n3: §1's `BloomStage` has no `ops` and `tried`, but golden
  `bloom.json` carries them. Say whether tests compare them. `ops` must
  match anyway, because budgets cut the search.

## V6. Not run / unverified (round 3)

- Kotlin, JVM and ART: no Kotlin was written or run. The Gson parsing of
  64-bit golden values is unchecked: they must be read as
  `BigInteger`/`String` → `ULong`, not through the default `Double`.
- Bloom and Custom golden re-derivation by independent code (V4): only
  replayed with S1's functions.
- Daily, `dailies.bin`, ramp and D calibration (not built in the
  prototype).
- Whether any run enters the `…deffissu…` cluster beyond 64 × 600.

## V7. Reproduce (round 3)

```
cd design/generator/review-s2/v4
# W = scratch copy of final-proto with ../S1 symlink and data/{reviewed.tsv,dl_*}
sh run_v4a.sh W; sh run_v4b.sh W; sh run_v4c.sh W  # rebuild, certify, golden cmp; reruns; Bloom checks
python3 -I -B golden_oracle_v4.py                  # independent golden oracle
python3 -I -B cov_v4.py W                          # golden line coverage
python3 -I -B hz_run.py HZ endless|bloom|custom    # compare digests with: hz_run.py W PART
# HZ = copy of W plus hz.py, wired in with:
#   sed -i -E 's/\b([A-Za-z_][A-Za-z_0-9]*)\.sort\(\)/\1[:] = sorted(\1)/; s/\b([A-Za-z_][A-Za-z_0-9]*)\.sort\(/\1[:] = sorted(\1, /' gen.py bloom.py custom.py
#   and the line "from hz import sorted, min, max, sum" after "import gen" (bloom, custom) / "import bisect, os, sys" (gen)
python3 -I -B resetcause_v4.py                     # long-run reset cause
python3 -I -B kinds_v4.py 1000 12 W; python3 -I -B graph_v4.py W; python3 -I -B trap_v4.py W
python3 -I -B ../v2/bloomcheck_v2.py 1000 12 W     # v2 strict checks on v4
```
