# Level generator — S2 design

Prototype `s2-proto-3`, Python 3.13 stdlib. Kotlin NOT RUN. Evidence: `proto/out/`.

## Core idea

Build interlock instead of hoping for it. Easy first closes a 4-cycle
("rectangle seed"). Then the grid grows greedily, strongly preferring placements
that cross 2+ placed words (single crossings allowed). Hard gates reject tails,
staircase elbows, anagram families, near-duplicates and filler plurals; the best
score among survivors wins. Every loop has a fixed bound; no wall-clock cutoff, so
a seed gives the same level on every device.

## Data (verified)

- **SCOWL v1 2020.12.07** (SourceForge): `final/english-words.N` and
  `american-words.N` exist for N = 10 20 35 40 50 55 60 70 (+80, 95). Files are
  **incremental** (a word sits in its lowest size), so cap N = union of sizes ≤ N.
  Inflections included: `notes`, `stones` at 10; `tones` 20; `stoned`, `toning` 35.
  Licence: "use, copy, modify, distribute and sell … for any purpose" with notice.
  Unverified reading: en-wl `v2` (ESDB) README says "the minimum ESDB size is now
  35", so sizes 10/20 may exist only in v1. Pin v1.
- **ENABLE** (public domain) for bonus words. **LDNOOBW en** (CC BY 4.0): single
  tokens + `-s/-es/-ed/-ing`, 6-word false-positive allowlist. **Gap found:** `turds`
  passes the filter and appears in gallery Expert seed 2. An in-repo review list
  is required (CONCEPT already plans one).
- Answer pool = SCOWL ≤ 70 ∩ ENABLE − blocked, 3–8 letters: 51,830 (cap 20: 7,542;
  35: 24,194; 50: 33,614). Bonus pool 80,078. `data/stats.txt`, `data/LICENSES.md`.

## Algorithm

1. **Wheel.** Root word of wheel length ≤ `root_cap`, drawn from a build-time
   **viable-root list** (`proto/viable.py`: keep a root if one probe seed yields a
   gated level; one flag bit per word on device). Plural roots and roots with two
   S are excluded. Root letters = wheel; root is always a grid word.
2. **Candidates.** Enumerate distinct sub-multisets of the wheel (≤ 255) and look
   up a sorted-letters → words index. No dictionary scan.
3. **Layout.** ≤ 6 roots × 16 restarts. Root horizontal. Easy: bounded rectangle
   seed over the 14 preferred words. Then greedy over every legal placement through
   an existing letter (letter→cells index; classic rules: letters match, ends free,
   no side contact, no same-direction overlap, bbox ≤ cap). Placement score
   `10(x−1) + len + pref − 0.6·bbox_growth − 2·elbows − 3·[dangling] − 0.3·tail`;
   `pref` = rarity preference + U(0,1.5) − 2 if inflected filler. Pick rank 1/2/3
   with p .6/.25/.15. Variety caps enforced during search. Then prune dangling
   leaves while over the tier's dangling cap (never below min count); transpose to W ≥ H.
4. **Bonus** = ENABLE words spellable from the wheel − blocked − grid words.

## Metrics (n words, X crossing cells)

- `cpw` = 2X/n. `multi` = share of words with ≥ 2 crossings.
- `loops` = X − n + 1 (cycles; a tree has 0). `fill` = letter cells / (W·H).
- `tail` = longest uncrossed end run; `dangling` iff tail ≥ 2 and 2·tail > len.
- `elbow share` = crossings that are an end letter of both words (staircase look).
- `share3`, `mean_len`; `dup_pairs` = inflection pairs or shared prefix ≥ max(4, shorter−1);
  `plural_pairs`; `max_family` = largest anagram group; `infl_share` = plural/past forms of another answer.
- **score** = 100·(.25·clamp(cpw−1.5) + .20·multi + .15·clamp(loops/(n/3)) +
  .15·clamp((fill−.30)/.25) + .15·clamp((mean_len−3.5)/2) + .10·[W/H ≤ 1.5])
  − 30·dangling/n − 20·elbow_share − 15·dup_pairs/n.

## Tiers

| | Easy | Medium | Hard | Expert |
|---|---|---|---|---|
| Wheel | 5 (4 = onboarding) | 6 | 6–7 | 7–8 |
| SCOWL cap grid / root | 35 (prefers ≤20) / 20 | 35 / 35 | 40 / 35 | 50 / 50 |
| Min length · target words | 3 · 4–7 | 3 · 6–9 | 3 · 8–12 | 4 · 10–14 |
| Max grid W×H | 7×7 | 8×8 | 9×9 | 10×10 |
| loops ≥ · cpw ≥ · multi ≥ | 1 · 1.5 · .25 | 1 · 1.7 · .40 | 1 · 1.8 · .45 | 2 · 1.8 · .45 |
| dangling ≤ · share3 ≤ · elbow ≤ | 2 · .5 · .5 | 1 · .34 · .5 | 1 · .25 · .5 | 1 · 0 · .5 |
| family · dup · plural ≤ · infl ≤ | 1 · 2 · 2 · .5 | 1 · 1 · 1 · .34 | 1 · 1 · 1 · .34 | 1 · 0 · 0 · .30 |
| score ≥ · rarity pref | 50 · −1 | 42 · −.5 | 45 · 0 | 50 · +.25 |

4-letter wheels: n 3–5, no loop/score floor, family ≤ 2.
**Deviations from CONCEPT:** every tier keeps an interlock floor (CONCEPT: fewer
crossings when harder) because the owner rejected sparse grids; difficulty comes
from wheel size, word count, length, rarity, reveals. Medium is 6 letters only
(5-letter wheels: 37–41 of 961 roots viable under medium gates). Easy cap 35 > "top ~5k".

**Phone fit (arithmetic, unverified).** 360×800 dp portrait: grid area 328 dp wide
× (800 − 24 − 56 − 56 − ~300 wheel − 24) ≈ 340 dp tall → 10×10 at ≈ 31 dp/cell
incl. 3 dp gap. 360×640: ≈ 180 dp tall → 20 dp cells for 9 rows. Grids are
transposed W ≥ H since height is scarce. **Max grid 10×10; ≤ 9 rows below 700 dp.**

## Measured, 500 seeds per tier

| | Easy (5) | Medium | Hard | Expert | Easy-4 |
|---|---|---|---|---|---|
| Success, with viable list / without | 100 / 99.6% | 100 / 99.6% | 100 / 98.2% | 100 / 99.6% | 100 / 49.2% |
| Viable roots / all roots | 564/934 | 2347/3788 | 5772/8433 | 8955/13127 | 74/796 |
| Python ms p50/p90/max, 1 process, 100 seeds | 15/31/50 | 37/81/95 | 84/163/280 | 120/297/577 | 5/7/10 |
| Placement checks p50 / max (500 seeds) | 20k / 108k | 10k / 56k | 23k / 174k | 49k / 346k | 1.7k / 7.7k |
| Words p50 (p90) | 4 (4) | 7 (8) | 8 (10) | 11 (13) | 4 |
| loops mean · cpw mean · multi p50 | 1.02 · 2.01 · 1.0 | 1.25 · 2.07 · .83 | 1.87 · 2.19 · .80 | 2.90 · 2.35 · .83 | .66 · 1.83 · — |
| fill p50 · elbow p50 · dangling mean | .60 · .25 · 0 | .52 · .29 · .23 | .50 · .22 · .23 | .47 · .20 · .25 | .62 · — · — |
| mean length p50 · bonus p50 | 4.0 · 16 | 4.25 · 32 | 4.38 · 46 | 4.91 · 83 | — · 6 |
| score p10 / p50 / p90 | 59 / 64 / 69 | 49 / 58 / 73 | 51 / 65 / 81 | 64 / 75 / 90 | 21 / 59 / 59 |
| Distinct roots in 500 levels | 332 | 438 | 480 | 486 | 74 |

Files: `batch500.txt`, `batch500_noviable.txt`, `timing_1proc.txt`, `viable.txt`.
- Independent validator (from rendered rows: runs == grid words, connected,
  spellable, ENABLE, cap, bbox): **0 errors in 2,500 levels**.
- **Determinism:** identical digest `0381c28f…` in two separate processes
  (`batch500_run2.txt`); Python string-hash randomization left on.
- **Rejected mockup** (`score_mockup.py`): score 39.8, below every tier's p10;
  fails family, elbow (.67) and score gates in every tier from Easy up.
- Timing: Python ≈ 2.5 µs per check single-process. Kotlin with an array grid
  should be well under 200 ms but is NOT RUN; the check count is the portable budget.
- Gallery (`gallery.html`): seeds 0–2 per tier, wheels 5/6/7/8, not hand-picked;
  generated and parsed, **not visually checked** (no browser available).

## Known weaknesses

- Easy is nearly always one 4-word rectangle: compact, but shapes repeat.
- Word counts sit near tier minimums for Easy/Hard (p50 4, 8); a count term in
  the score only inflated scores, so it is off.
- Viability uses one probe seed; misses fall through to the next root.
- Rarity uses SCOWL size only; obscure words (`genii`, `redid`) slip in. Needs a
  frequency rank (Ngram, per CONCEPT). Profanity filter has gaps (`turds`).
- Gates are calibrated on these same runs, not on owner ratings.
