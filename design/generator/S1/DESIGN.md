# S1 level generator design

S1, 2026-11-29. Prototype: `proto/` (Python 3.13, stdlib only). Data and
licences: `data/README.md`. Full measurements: `proto/out/STATS.md`. Gallery:
`gallery.html`. Kotlin and phone figures are **NOT RUN**.

## Core idea

Choose the words *while* laying out the grid. A beam search grows the grid from
the root word and picks each next word from the whole wheel pool. It prefers
placements that cross two or more placed letters. A placement is legal only if
every new letter run it creates is an unused pool word. That rule lets parallel
words touch when the touching makes real words, which gives word-square blocks
(gallery: Easy seed 1, Medium/6 seed 1). The level is the best-scoring complete
grid that passes the tier gates. The variety caps apply in the search and again
on the final word list.

## Data

**SCOWL 2020.12.07: premise holds.** The release has
`final/english-words.{10,20,35,40,50,55,60,70}` and `american-words.*`. The
files are incremental, so a tier pool is their union up to the cap. They
include inflections: `stones`, `notes` and `noted` are size 10, `tones` size 20.
The licence is MIT-like: "Permission to use, copy, modify, distribute and sell
… provided that the above copyright notice appears in all copies". The 2026
en-wl release ships no per-size lists.

Bonus words come from ENABLE (public domain). Answers are filtered by LDNOOBW
(CC BY 4.0) plus plurals. Answers are SCOWL words of 3–8 letters that are also
in ENABLE. Cumulative counts: size 20 has 7,542, size 35 has 24,205, size 50
has 33,629. There are 80,100 bonus words. SCOWL size is the only rarity
measure. Size 50 already contains `jabots`, and size 55 and above is too
obscure.

## Algorithm

1. **Wheel.** Roots are answer words of the wheel length at or under the root
   cap, one per anagram signature. Richness R = Σ over the anagram classes
   the wheel spells of (len − 2). Draw up to 8 roots and take the first with
   R ≥ the median R for that tier and length.
   - Taking the max of 8 draws gave 212 distinct wheels in 300 Medium seeds.
     Taking the first above the median gave 260.
   - Production should ship a build-time **root table** of roots that passed
     trial layouts (`root_table.py`, built for Easy/4 only). The endless ladder
     walks a seeded permutation of it.
2. **Pool.** All answers the wheel spells within the tier's length and rarity
   limits. Shortlist 60 by (len − 2) − 0.6·sizeIndex + jitter. The root is kept.
3. **Beam search.** Place the root across, then expand every state. For each
   unused word, each of its letters, and each placed cell with that letter
   that is free in the other direction, check the placement:
   - the letters agree, and both end-adjacent cells are empty;
   - it does not overlap a word in the same direction, and it fits the box;
   - every new perpendicular run of 2+ letters is an unused pool word, which
     joins the grid as an incidental word.

   Move heuristic: h = 8(k−1) + 1.5·len + pref − 0.25·Δarea + 2u, where k is
   the crossings made and u is uniform on [0, 1). Keep the top 6 moves per
   state and the 10 best distinct children. Run 2 restarts and up to 6 wheels.
   The budget is a count of steps, never wall-clock time.
4. **Fallback** (`generate_with_fallback`, the device entry point):
   - the same seed with a wheel one letter longer;
   - then 2 derived seeds;
   - then the best ungated grid.
5. **Output.** Transpose so width ≥ height, shuffle the wheel, and list as bonus
   words every ENABLE word the wheel spells that is not in the grid. Revealed
   cells come from crossings.

**Determinism.** SplitMix64 is seeded through a hash of the seed. Without the
hash, neighbouring seeds shared one stream; fixed. No set or hash order is
iterated. **Measured:** 40 delivered levels hashed identically under
PYTHONHASHSEED 1 and 987.

**Validator** (`validate.py`, independent of the placer). It rescans the letter
grid and checks:
- every run is a declared word, at its declared position;
- no word repeats;
- the grid is connected;
- the box fits;
- reveal cells hold letters;
- the wheel spells every word, and all words are in the dictionaries.

Result: **0 errors** on 2,000 delivered levels and the gallery.

## Metrics (n words, C crossing cells)

- **X** = 2C/n. **X2** = share of words with ≥ 2 crossings.
- **cyc** = C − n + 1: independent loops. A staircase scores 0.
- **F** = letter cells / bounding-box area.
- **leaves4**: words of ≥ 4 letters with one crossing.
- **hang**: one-crossing words crossed at an end letter.
- **tail** = Σ max(0, uncrossed end letters − 2).
- **s3**: share of 3-letter words. **L̄**: mean word length.
- **ndup**: pairs with a shared prefix ≥ max(3, shorter − 1) or the same
  letters (TONE/TONES, STONE/NOTES).
- **plural**: pairs like w / w+s.
- **anag_max**: the most words from one anagram class.
- **infl**: share of stem + s/es/ed/ing words.
- **Score** S = 10F + 4·X2 + 1.5X + 6·cyc/n − 1.5·leaves4 − 1.5·hang − tail −
  2·ndup − 8·max(0, s3 − s3max) − 6·max(0, infl − 0.25) + (L̄ − 3) +
  0.5(n − n_min). The weights are hand-set.
- **Difficulty** (provisional) D = (wheel − 4) + 0.3n + 0.8(L̄ − 3) + mean
  sizeIndex + [min_len = 4] − 0.8(X − 1) − 3·reveal.

The rejected mockup measures n 6, cyc 1, X2 0.83, F 0.43, hang 1 (TON), box
6×7, S 7.6. It fails the gates on hang, F and box. The gallery levels score
12.4–19.5. Its wheel STONE has R 19, above the 90th percentile for 5-letter
wheels. So the dullness came from the layout and the word lengths, not from
the letters. X alone would not catch it: it is 2.0.

## Tiers

| | Easy | Medium | Hard | Expert |
|---|---|---|---|---|
| Wheel | 5 (4 = tutorial) | 5–6 | 6–7 | 7–8 |
| Words n | 5–7 | 6–9 | 8–11 | 10–14 |
| Min length · rarity cap · root cap | 3 · 20 · 20 | 3 · 35 · 20 | 3 · 40 · 35 | 4 · 50 · 35 |
| Gates cyc ≥ · X2 ≥ · F ≥ | 1 · 0.50 · 0.45 | 2 · 0.60 · 0.45 | 3 · 0.60 · 0.42 | 4 · 0.60 · 0.40 |
| s3 ≤ · plural ≤ · ndup ≤ | 0.50 · 1 · 2 | 0.40 · 1 · 2 | 0.30 · 1 · 2 | 0 · 0 · 1 |
| Reveal | 15% | 5% | 0 | 0 |

All tiers also require hang 0, leaves4 ≤ 1, tail ≤ 1, anag_max ≤ 2 and
infl ≤ 0.40.

Deviations from CONCEPT:
- Interlock is a floor in every tier, not "few crossings" when harder.
  Difficulty moves to wheel size, word count, rarity, minimum length and
  reveals.
- Easy has 5–7 words, not 3–5.

**Max grid 9×9.** Box = wheel + 1 for wheels of 4–6 letters, 9 for 7–8. Cell
sizes come from the mockup layout code, computed, not rendered:

| Window | Cell at 9×9 |
|---|---|
| 390×844 phone | 34 dp |
| 344×882 fold cover | 31 dp |
| 360×640 phone | 22 dp |

**9×9 does not fit the 360×640 phone at a usable size.** 95% of Expert grids
are 8–9 rows tall even after the transpose. Small phones need a 7-row cap or a
smaller wheel, and I have not tested either.

## Measured (500 seeds per tier, delivered levels)

| | Easy | Medium | Hard | Expert |
|---|---|---|---|---|
| Pass: first wheel / within 6 / delivered | 33 / 91 / 100% | 53 / 92 / 100% | 68 / 98 / 100% | 38 / 89 / 100% |
| Fallback used | 46 | 41 | 12 | 54 |
| Checks p50 / p95 / max | 5k / 12k / 23k | 16k / 46k / 87k | 51k / 144k / 212k | 177k / 656k / 1.13M |
| Python ms p50 / p95 | 89 / 374 | 152 / 752 | 332 / 817 | 864 / 3601 |
| cyc · X2 · F (p50) | 1 · 0.83 · 0.56 | 3 · 1.00 · 0.57 | 4 · 1.00 · 0.55 | 4 · 1.00 · 0.53 |
| n · L̄ · bonus (p50) | 6 · 3.80 · 19 | 6 · 4.12 · 31 | 8 · 4.44 · 62 | 10 · 5.09 · 112 |

Weakest wheel sizes, passing within 6 wheels: Medium/5 201 of 242, Expert/7
196 of 236.

**Speed.** The figure that carries over to Kotlin is the number of placement
checks. It leaves out up to 48 scans of the 51,847 answers for wheel picks and
one scan of the 80,100 bonus words. A Kotlin rate of 0.2–0.5 µs per check is
an assumption, **NOT RUN**. At that rate Expert takes 35–90 ms at p50 and
130–330 ms at p95. **The Expert tail likely misses the 200 ms target.**
Proposed fixes, **NOT RUN**: a deterministic cap on checks, the root table (74
of 500 Expert seeds used all 6 wheels), and one restart.

**Memory.** The built word files are 552 KB (answers) and 621 KB (bonus) as
text. The prototype keeps every scored state, up to 1,139 per search. Kotlin
needs only about 70 states of at most 81 cells plus the best grid, so its heap
is small (estimate).

## Known weaknesses

- **4-letter wheels.** Only 8 of 818 roots reach a 5-word looped grid.
- **Easy feels thin.** cyc p50 is 1, and grids like HEELS/HEEL/ELSE/SEE/SHE
  pass.
- **Odd answers slip through** (`pis`, `haler`, `fer`). The fix is frequency
  ranks or a reviewed deny list.
- **Weights and gates** come from measured distributions and my reading of
  printed grids, not from owner ratings.
