# Wordwisp gameplay quality: difficulty, word pool, letters

S3, 2026-11-30. Proposal for the owner and the generator Worker. Scope:
level fairness, difficulty, word pool and wheels, Bloom, Russian,
validation. Nothing here changes code; every item is a recommendation.

**How the numbers were made.** The Worker is changing the generator in the
working tree (common-word coverage). All runs used frozen copies of that
tree in `design/gameplay/scratch/pin/`: `gen.py`, `oracle.py`, `bloom.py`,
`lexicon.tsv`, `viable_*.txt` and HEAD's `bench500.json`. Hashes are in
`pin/SHA256.txt`, the commit in `pin/HEAD.txt`. `genv.py` is `gen.py` plus
counters and variant knobs; with no knobs set it gives the same output.
The harness reproduces the Worker's pools, 217/396/231/292 roots, which the
multiple-of-5 trim makes 215/395/230/290. `endtest.py` rebuilds the shipped
`viable_*.txt` order exactly. Commands run from `scratch/pin/` with
`python3 -I`. A full four-tier certification took about 12 minutes of wall
time on 16 processes, on a host under other load.

"HEAD" means the committed generator, before coverage (`pin/bench500.json`,
500 Endless levels per tier). HEAD levels are scored against the current
lexicon, which differs from the HEAD lexicon only in a few rejected
clippings such as THO.

## 0. Ranked recommendations

Ordered by player impact for the implementation cost. M = measured (the
command is in the section), U = unmeasured. Pools are certified roots after
the multiple-of-5 trim. Current pools: 215 / 395 / 230 / 290.

| # | Recommendation | Effect | Cost | Status |
|---|---|---|---|---|
| R0 | Classify ABO and ABOS (an ethnic slur) as slurs. BRO and BROS are listed bonus words despite the clipping rule. | correctness | data lines | M §3.6 |
| R1 | **Player-centric "obvious" set**: answer-eligible words of rank ≤ 12k (5+ letters) or ≤ 5k (3–4 letters), the same in every tier, replacing each tier's root cap. Keep the rules "every obvious 5+ word" and "2/3 of obvious words". | pools **270 / 495 / 465 / 795**; P@n and b50 unchanged | 2 constants | M (full run) |
| R2 | **Easy: drop the loop gate** (loops ≥ 0; elbow, hang and fullx gates stay). In Easy the loop gate blocks 63 of 69 sampled failing roots. Declared deviation from CONCEPT ("open crossword with loops") and from FINAL's Easy gate loops ≥ 1. | Easy pool **880** with R1; fairness slightly better | 1 constant | M (full run); look U |
| R3 | **Effort score E** (§2.1) is the ramp key: the build sorts each certified list by probe E, not probe neff. | delivered Endless: P(phase 3 harder than phase 1) .58/.55/.59 → **.80/.87/.89** (Medium/Hard/Expert) | sort key + ~15-line metric | M |
| R4 | **Daily pair rule**: draw each weekday pair as today, then put the higher-E level on day 2. | day 2 never easier (now 752 pairs are); strictly harder in 88–92% of pairs; no pool cost | ~3 lines | M |
| R5 | **Bloom: commonness weight 0.1** (now 0.015) in the attach preference only. | depth to the new word at 8 letters: median 37 → 18; resets 0 in 200×60 | 1 constant | M |
| R6 | **Onboarding**: Endless levels 1–10 use phase `min(i / 2, 2)` (no peak), and level 1 uses the lowest-E root. | levels 1–10 have E ≤ 8 | 2 lines | M on probes |
| R7 | **Extra-letter wheels in Medium**: a 5-letter root plus one letter, with no 6-letter word, used only after the full-word pool is exhausted. | Medium +~4,200 wheels (sample) | certified format + start word (the Bloom path) | M sample; feel U |
| R8 | **E bands per tier** as a `:tools` stats check (§2.3). | keeps the tiers apart | test only | M |
| R9 | **Russian**: same engine, a per-language tier table (wheels one letter longer), noun-lemma answers, OpenCorpora tags as filters, Google Books RU ranks. | new mode | data pipeline | U |

Rejected after measurement:
- **×2 op budget:** +2–18% pool. Budget is not the limit.
- **3-letter words out of coverage while 3-letter slots exist:** pool ×2,
  but Medium P@n 0.72 → 0.55 and b50 1 → 3, which is the THROWN symptom
  again.
- **Minimum length 4 in Medium:** +12% pool, and a third of the obvious
  4-letter words is missed.
- **One 5k cap for every length:** leaves GLAND, STOVE, ROSES, ARENA,
  PATCH and SIEGE as bonus words.

## 1. What makes a level fair

### 1.1 The contract and its metrics

The player's model is "find the words that fit the grid". It holds only if
the words a player thinks of first are grid words, and the bonus words are
the rarer extras (owner, 2026-11-30). The **model player** traces every
valid listed word in frequency order and skips lengths the tier never uses
as a slot (3 letters in Expert). This order is not measured on people; it
is a proxy.

Metrics (`metric.py`):
- **b50**: bonus words met before half the grid is found. The owner met 9
  on THROWN.
- **P@n**: the share of the n most common valid words that are grid words
  (n = grid size).
- **miss5k**: answer-eligible words of 4+ letters with rank ≤ 5k that are
  not in the grid.

| Tier | HEAD: P@n · b50 med/p90 · miss5k | Current: P@n · b50 · miss5k | R1 (+R2 Easy): P@n · b50 · miss5k |
|---|---|---|---|
| Easy | .47 · 2/7 · 1.26 | .69 · 1/2 · 0.35 | .75 · 0/2 · 0.22 |
| Medium | .42 · 5/13 · 2.65 | .71 · 1/3 · 0.46 | .71 · 1/3 · 0.50 |
| Hard | .28 · 14/37 · 8.09 | .65 · 3/5 · 0.77 | .64 · 2/5 · 1.01 |
| Expert | .25 · 16.5/41 · 13.29 | .71 · 2/4 · 1.47 | .68 · 2/4 · 1.60 |

`ML=3 python3 -I pm.py TIER out/cert_VAR_TIER_s1.jsonl` (`ML=4` for
Expert); VAR = `base`, `u12` (R1) or `u12l0` (R1 + R2). HEAD:
`pm.py TIER bench500.json`.

Coverage fixes fairness; its cost is the pool and the difficulty (§2.2,
§3.1). THROWN is excluded, not repaired. It has 20 obvious words under the
current Medium rule, 12 of them 3-letter words. A Medium grid holds at most
9 words, with at most 3 chosen 3-letter words.

### 1.2 Size, length and crossings (delivered Endless, 200 levels per tier)

`python3 -I endtest.py TIER 200 ML` for current; HEAD from `bench500.json`.

| | n (HEAD → now) | neff | mean length | 3-letter share | crossings per word |
|---|---|---|---|---|---|
| Easy | 5.5 → 5.5 | 5.5 | 3.87 → 3.79 | 32% → 40% | 2.00 → 2.00 |
| Medium | 8.0 → 7.5 | 8.0 → 7.5 | 4.19 → 4.04 | 24% → 34% | 2.06 → 2.04 |
| Hard | 11.0 → 10.8 | 9.7 → 9.5 | 4.47 → 4.11 | 27% → 32% | 2.73 → 2.58 |
| Expert | 12.2 → 12.5 | 10.9 → 11.2 | 4.97 → 4.49 | 10% → 9% | 2.82 → 2.57 |

Coverage made grids shorter-worded. Obvious words are short, so the grid
fills with them. Size stays inside the tier ranges. Targets: keep neff in
the current ranges. Keep the 3-letter share at or below 40% in Easy and
35% in Medium and Hard (s3 caps already enforce it), and 0% chosen in
Expert.

### 1.3 Rules for word classes

- **Obvious words (R1).** "Obvious" describes the player, not the tier, so
  use one definition for all tiers: rank ≤ 12k for 5+ letters and ≤ 5k for
  3–4 letters, answer-eligible, at least the tier's minimum length. The
  current definition uses each tier's root cap (12k/8k/12k/20k). That is
  too strict for 3–4 letters, which dominate the count, and too loose in
  Expert, where rank 20k is not obvious. Easy and Hard keep exactly
  today's 5+ rule (12k), Medium gets stricter for 5+ (8k → 12k), and every
  tier gets looser for 3–4 letters. Under R1, Expert leaves a 5+ word of
  rank 12k–20k off the grid in 506 of 796 levels, for example EXPEL,
  GAUNT, CACTUS, SPOUT, GRAIL, GENIE, WOKEN, BARRACK. Most read as rarer
  extras; CACTUS and GENIE are arguable.
  - The Expert 5+ cap is the owner's trade: on the Expert sample (300
    roots) it certifies 40 roots at 10k, 34 at 12k, 28 at 15k and 15 at
    20k (today). At 10k, Hard drops GRIND, CIDER, GROAN and TEMPT, and
    Expert drops SWEETS, SALTY, SNIFF and CROUCH, so 10k was rejected.
    At 15k, Expert would keep SALTY and CROUCH for about a fifth fewer
    roots than at 12k (sample: 28 against 34).
- **3-letter words.** In tiers with 3-letter slots (Easy, Medium, Hard),
  3-letter words of rank ≤ 5k stay in coverage. In Expert, 3-letter words
  appear only as fully crossed glue, found automatically, so the grid
  shows no 3-letter slot. A 3-letter word there is always a bonus word,
  and the player can learn that rule.
- **How many obvious words may be missing.** Hard rule: 0 obvious 5+ words
  (a gate). Soft targets: miss5k = 0 in at least 60% of Easy/Medium levels
  and at least 30% of Hard/Expert levels. Today Expert is at 25% and R1 at
  29%. The lever is a 3/4 cover fraction for 3–4-letter words, which costs
  pool (U). b50 median ≤ 1 in Easy/Medium and ≤ 2 in Hard/Expert.
- **Plurals and inflections (English).** Keep them as answers when common;
  TOWNS is a fine answer. Keep the near-duplicate caps (1 pair; 0 in
  Expert). U: an inflected form whose lemma is in the grid (TOWNS with
  TOWN placed) should not count as a missed obvious word, because the slot
  lengths tell the player which form fits. This would raise the pool a
  little; it is not measured.
- **Roots.** 27% of certified Easy roots are plurals (wheels like CARTS),
  since the plural-root ban was dropped. That is acceptable, because the
  whole-wheel word is still a real word.
- **Proper, archaic, informal and offensive words.** Keep the current
  policy: proper nouns and abbreviations are not in the lexicon; archaic
  words are listed bonus words; reviewed clippings are rejected. Gaps are
  in §3.6.
- **Bonus-to-grid ratio.** Do not target it. It fell with coverage (Easy
  3.3 → 2.0, Medium 4.3 → 2.6, Hard 5.9 → 2.1, Expert 6.0 → 1.5, 4+
  letters), because coverage picks poorer wheels. A rich wheel with every
  obvious word placed is better, so target b50 and P@n.
- **Reveals.** Keep Easy 15% and Medium 5%. U: 20% for onboarding levels
  1–3.

## 2. Difficulty

### 2.1 Effort score E

`E = Σ over the grid's word lengths L of (the position, in frequency order
among valid listed words of length L, of the rarest grid word of length
L)`.

E is the number of attempts made by a player who fills slots length by
length, from the most common word down. It folds several levers into one
number:
- rarer answers sit deeper;
- longer wheels have more competing words;
- anagram density adds competitors of the same length;
- more lengths add terms.

E counts only the words the player must trace: auto-found glue words
(fully crossed) are left out, as are lengths the tier never uses as a slot.
The Expert figures below use that rule (`ML=4`). The Hard figures from
`pm.py` still include glue, which adds about 2 (§2.2). Crossings and
reveals are not counted. E is an integer computed from the
lexicon (the app already spells the bonus set on load), so it is
deterministic. It replaces FINAL's provisional D, which separates the
tiers only through constants.

**Enjoyable levers** raise E and keep fairness: more grid words, longer
words, rarer but known answers (rank 5k–25k) once the obvious words are
placed, a longer wheel, fewer reveals.
**Frustrating levers** raise E through unfairness: missing obvious words
(b50 up), obscure answers (rank > 25k or SCOWL > 50), an anagram pair in
one grid (family 2 is allowed in the dense tiers), many 3-letter bonus
words beside few 3-letter slots, and hanging words without crossing help.

### 2.2 Coverage compressed the tiers (M)

E median (p10–p90), from `pm.py`, last column:

| | Easy | Medium | Hard | Expert |
|---|---|---|---|---|
| HEAD | 9.5 (6–16) | 16 (10–26) | 33 (21–57) | 37 (22–69) |
| Current | 8 (4–10) | 11 (7–14) | 17 (12–22) | 16 (13–21) |
| R1 (+R2 Easy), full run | 7 (4–10) | 11 (8–15) | 17.5 (13–26) | 19 (14–29) |

Hard without glue, delivered Endless (`python3 -I glue.py VAR 200`): 15
(11–20) now and 16 (11–24) under the 10k variant of R1. Hard's P@n without
glue is 0.57 and 0.59.

Current Expert is barely harder than Hard (16 against 15 without glue),
and current Hard is about HEAD Medium. Coverage keeps poor wheels: 89% of
certified Expert roots repeat a letter (70% of candidates), and 1% are
plurals. R1 restores the order (Expert 19 against Hard 16 without glue)
and widens the Hard and Expert spread.

### 2.3 Tier targets for E (R8)

| | Easy | Medium | Hard | Expert |
|---|---|---|---|---|
| E median target | 6–8 | 10–12 | 15–18 | 19–23 |
| E p90 cap | 12 | 18 | 28 | 35 |
| R1 status | 7 ✓ / 10 ✓ | 11 ✓ / 15 ✓ | about 16 without glue ✓ / 26 ✓ | 19 ✓ (edge) / 29 ✓ |

Expert median must exceed Hard median (without glue) by at least 2 (R1: 19 against about 16). Add
this as a `:tools` stats check, not a gate. Not calibrated against play
(U); §5.2 calibrates it. If Expert must move further from Hard, the cheap
lever is to certify Expert from roots whose probe E is at least 16 (about
70% of R1 Expert, U).

### 2.4 In-tier ramp and peaks (R3, M)

Keep the five-phase sawtooth (phase 4 is the peak), but order the
certified list by probe E instead of probe neff. That is one sort key in
the certify step. The neff target in the final pick stays. Measured on
delivered Endless levels, indices 0–199, the same roots in both orders
(`python3 -I endtest.py TIER 200 ML`):

| | E median by phase, neff order (shipped) | P(ph3 > ph1) | E median by phase, E order | P(ph3 > ph1) |
|---|---|---|---|---|
| Easy | 5 5 8 9 10 | .95 | 4 6 7 9 10 | .97 |
| Medium | 8 9 9.5 11 12 | .58 | 7 9 10 12 14 | .80 |
| Hard | 13 15.5 17 17 18.5 | .55 | 12 15 17 18 21 | .87 |
| Expert | 15 15 16 17 19 | .59 | 13 15 16 18 20 | .89 |

Peaks with E order sit 1.5–2.5× above phase 0. The rest of the remaining
spread comes from run-time seeds and the neff target.

### 2.5 Daily weekday ramp (R4, M)

Today the Daily draws each tier from a salted permutation of the whole
list, so 752 weekday pairs get easier on day 2 (notes). The rule: generate
both levels of a pair (Mon/Tue, Wed/Thu, Fri/Sat) as today, then swap them
if day 1 has the higher E. Day 2 is never easier. It is strictly harder
except when the two levels tie on E, which happens for 12% / 11% / 8% of
random Easy / Medium / Hard pairs (delivered levels, `out/end_*_E.json`).
The tier steps up Mon → Wed → Fri → Sun. This costs no pool, unlike
drawing each weekday from one phase, which would give Monday Easy only a
fifth of the pool (about 43 wheels for 52 Mondays a year). Pre-release, the
archive may still be regenerated (owner, 2026-11-30).

### 2.6 First session (R6)

- Endless level 1 (index 0) uses the lowest-E root of the tier. In Easy
  that is E 4: 5 letters, 4–5 words, all obvious.
- Levels 1–10 use phase `min(i / 2, 2)`: 0 0 1 1 2 2 2 2 2 2. Easy E by
  probe quintile is 4–5, 5–7 and 7–8, so every level stays at E ≤ 8, and
  the peak that index 4 brings today is avoided. From level 11 on, the
  usual `i % 5`.
- Targets for levels 1–10: E ≤ 8, miss5k = 0, a reveal on every level.
- Side effect: up to 10 roots may appear twice in the first cycle. That is
  acceptable, or index < 10 can use its own slots (U).
- The ghost-finger tutorial runs on level 1, so it traces an obvious word.

## 3. Word pool and letters

### 3.1 Why the pool shrank (M)

Coverage creates a band. Poor wheels cannot form a gated grid; rich wheels
fail the cover pre-check, because they have more obvious words than the
grid can hold. Medium by richness (answer classes), from
`python3 -I why.py base medium 1`:

| classes | 6–8 | 9–11 | 12–14 | 15–17 | 18–20 | 21+ |
|---|---|---|---|---|---|---|
| certified | 111 | 175 | 91 | 18 | 1 | 0 |
| too many obvious words (pre-check) | 13 | 63 | 154 | 174 | 149 | 113 |
| gated layouts, none covers enough | 10 | 54 | 47 | 17 | 0 | 0 |
| no gated layout | 134 | 48 | 10 | 1 | 0 | 0 |

Hard and Expert show the same band (`why.py base hard 1`,
`why.py base expert 1`). In Expert, all 2,437 wheels with 30+ classes fail
the pre-check (2,435) or coverage (2).

The op budget is not the limit: double budget gives Easy 45 → 47, Medium
102 → 103, Hard 17 → 20 and Expert 15 → 16 on the samples. In Easy, "no
gated layout" is the loop gate: in 69 sampled roots it is the last failing
gate 63 times (`python3 -I easygate.py`).

A repeated root also repeats its content. In a new cycle the grid has the
same word set in 35/40 Easy and 22/40 Medium samples (Jaccard mean 0.97 and
0.86; `python3 -I fresh.py TIER 40`). Coverage pins the words, so the
pool size is the number of distinct levels.

### 3.2 Variants (M)

Samples of about 300 roots per tier (stride 4/4/15/24 of `roots()`), then
full runs for the picks; `python3 -I cert.py VAR TIER STRIDE`.

| Variant | Easy | Medium | Hard | Expert | P@n E/M/H/X | b50 median |
|---|---|---|---|---|---|---|
| base (sample) | 45 | 102 | 17 | 15 | .66/.72/.67/.73 | 1/1/3/2 |
| budget ×2 | 47 | 103 | 20 | 16 | – | – |
| no 3-letter cover | 90 | 190 | 51 | 15 | .58/.55/.53/.73 | 1/3/4/2 |
| 5k cap, all lengths | 68 | 145 | 38 | 59 | .71/.73/.68/.68 | 1/1/2/1 |
| 10k variant `u3` (sample) | 62 | 125 | 35 | 40 | .71/.72/.67/.68 | 1/1/2/1.5 |
| R1 `u12` (sample) | 64 | 118 | 41 | 34 | .70/.72/.65/.68 | 1/1/2/2 |
| R2 Easy loops 0 | 178 | – | – | – | .73 | 1 |
| 10k variant + R2 `u3l0` | 222 | – | – | – | .75 | 0 |
| min length 4 | – | 114 | 23 | – | –/.79/.76/– | 1/1 |
| **Full: base** | **217** | **396** | **231** | **292** | .69/.71/.65/.71 | 1/1/3/2 |
| Full: 10k variant (Easy +R2) | 269 (888) | 516 | 472 | 878 | .73(.75)/.71/.66/.68 | 1(0)/1/2/2 |
| **Full: R1 `u12` (Easy +R2 `u12l0`)** | **271 (884)** | **495** | **466** | **796** | .72(.75)/.71/.64/.68 | 1(0)/1/2/2 |

The full R1 gain is ×1.25 / ×1.25 / ×2.02 / ×2.73. Samples are noisy at
this size: the 10k variant sample said ×1.38 for Easy and ×2.67 for Expert,
and the full runs gave ×1.24 and ×3.0. R1 with R2
takes Easy to ×4.1.

The Easy grids without a loop are trees with no hanging word. Examples
(`l0` variant, roots that fail today): ALIGN (ALIGN GAIN NAIL GAL NIL AIL
GIN), TWICE (TWICE CITE WET WIT ICE TIE), MINOR (MINOR IRON MORN RIM ION
NOR). Whether they look good enough is for the owner (U). The elbow gate
still blocks staircases.

### 3.3 Extra-letter wheels (R7, M on a sample)

A wheel does not need a whole-length word. Take a root of length L−1 and
add one letter, so that no L-letter answer exists. The search already
supports this: Bloom places a start word and spells from different wheel
letters. Sampled with base rules (`python3 -I xwheel.py TIER N`):

| | candidates | pass (sample) | P@n · b50 · E | Examples |
|---|---|---|---|---|
| Medium (6) | 24,268 | 52/300 (17%) | .72 · 1 · 10 | AEEKLN: ANKLE KNEEL KEEN LANE … · AMORRU: ARMOR RUMOR ROAM … |
| Easy (5) | 17,851 | 3/300 (1%) | – | too poor |
| Hard (6) | 32,189 | 3/200 (1.5%) | – | dense blocks rarely form |

At 17%, Medium gains about 4,200 wheels, with the same fairness. The
player loses the "find the whole-wheel word" moment (U). Use these wheels
in Medium only, and only after the full-word list is used up (cycle ≥ 2),
so a player sees every full-word wheel first. A certified entry becomes
(root id, extra letter), with an empty extra letter for normal roots.

"Several roots per wheel" adds nothing: `roots()` already keeps one root
per anagram class, so LISTEN/SILENT is one wheel. Hard and Expert share 13
certified wheels.

### 3.4 Letters (M)

All candidates vs certified (`python3 -I letters.py TIER`):

| | vowel share | repeated letter | has S | rare letter (JQXZKVWY) |
|---|---|---|---|---|
| Easy all / certified | .35 / .34 | 24% / 37% | 47% / 51% | 31% / 37% |
| Medium | .36 / .37 | 47% / 68% | 44% / 39% | 32% / 35% |
| Hard | .36 / .38 | 56% / 87% | 46% / 41% | 33% / 33% |
| Expert | .37 / .40 | 70% / 89% | 53% / 17% | 32% / 37% |

No letter heuristic is needed. Certification and coverage already pick
the letters, and a heuristic would be one more mechanism. The skew to
repeated letters is the coverage band at work (a repeated letter means
fewer distinct words), not a goal; R1 and R2 weaken it. Expert's has-S
share of 17% is the visible case: S wheels are rich in plurals and fail
the pre-check.

### 3.5 Pool targets

- Endless: at least 500 distinct levels per tier before a repeat (about 25
  days at 20 levels a day). R1+R2 give 880 / 495 / 465 / 795. Medium and
  Hard fall short; R7 makes Medium effectively unbounded.
- Daily: Easy uses 104 wheels a year, so 880 Easy wheels last about 8.5
  years; Expert uses 52 a year. Dailies and Endless share each pool, so a
  Daily can repeat a wheel met in Endless. That is acceptable.

### 3.6 Lexicon findings (M)

`grep -P "^(abo|abos|bro|bros)\t" data/built/lexicon.tsv` shows flag `B`
(listed bonus word) for ABO and ABOS, an ethnic slur in Australian English,
and for the clippings BRO and BROS. ABO and ABOS should be class `slur`;
BRO and BROS should be `reject` if the clipping rule covers them. These
turned up by chance in 20 review rows, so a slur and clipping sweep of the
3-letter listed bonus words is worth an hour.

## 4. Bloom and Russian

### 4.1 Bloom (R5, M)

Word supply is not the problem: the no-repeat rule first yields at stage
6,329 (FINAL). Findability is. Every new grid word contains the new
letter, yet at 8 letters the model player still meets a median of 37 more
common words with that letter before the new word
(`RANKW=w P=P python3 -I bfindv.py RUNS STAGES`):

| Attach rank weight | Runs | Depth med/p90 at 5 · 6 · 7 · 8 letters | New-word rank median (8) | Growth breaks · resets |
|---|---|---|---|---|
| 0.015 (now) | 64 × 20 | 5/10 · 11/20 · 19/46 · 37/94 | 7,447 | 21/256 (8.2%) · 0 |
| **0.1** | 64 × 20 | 4/9 · 7/17 · 16/44 · 19/65 | 2,445 | 17/256 (6.6%) · 0 |
| **0.1** | 200 × 60 | 4/9 · 6/17 · 13/36 · 18/65 | 3,150 | 58/800 (7.3%) · **0** |

FINAL v4 at 0.015 had 6.4% breaks at 200 × 12 and 0 resets at 200 × 60.
At 0.1 the depth holds over long runs: median 19 for stages 6–20, 17 for
21–40 and 17 for 41–60. Words still get rarer with the stage: the
new-word rank median is 2,725, 3,223 and 3,359 in those bands, a weaker
rise than now, mostly carried by the wheel length.

Recommendations:
- Weight 0.1 in Bloom's attach only. Tier levels keep 0.015; coverage
  handles them.
- U, UI: keep the newest letter marked on the wheel for the whole stage,
  so the rule "new words use the new letter" is visible.
- U, HP: drain grows ×1.08 per stage and a word restores 0.03 HP per
  letter. Just to hold the bar, a 5-letter grid word must come every 3.4 s
  at stage 10, 2.3 s at stage 15 and 1.6 s at stage 20 (arithmetic, not
  play). Runs will likely end by stage 15–20, not 40–60. Track the stage
  reached in the playtest. If runs are short, cap drain growth at stage 15
  (one constant).

### 4.2 Russian (R9, U)

Nothing here is measured: there is no Russian data in the repo.

- **Data.** OpenCorpora dictionary for lemmas and tags. Its licence
  (CC BY-SA 3.0 as far as I know) and the Google Books RU export licence
  (CC BY 3.0, as for English) were not verified in this session.
  For frequency the brief names wordfreq, but `docs/CONCEPT.md` rejects it
  until its data provenance is resolved (Google Books Syntactic Ngrams are
  CC BY-NC-SA; `docs/research/2026-11-29-word-sources-fdroid.md`). The
  owner must decide. Recommended: the Google Books Russian unigram export
  (CC BY 3.0), the same pipeline as English, with counts summed per lemma
  through OpenCorpora.
- **Answers.** Tags NOUN, nomn, sing. Exclude these tags (names to check
  against the dump):
  - proper nouns: Name, Surn, Patr, Geox, Orgn, Trad;
  - Abbr;
  - Arch and Litr: the archaic class, listed bonus words;
  - Infr, Slng, Erro and Dist: rejected.

  Pluralia tantum (Pltm, e.g. ножницы) have no nominative singular, so
  they are bonus words. Ё folds to Е in the asset and on the wheel.
- **Bonus words.** Every other lemma. Owner question: are inflected forms
  (дома, столы) accepted? If not, a real Russian word shakes as "not a
  word". Recommended: accept the forms of the top ~20k lemmas as hidden
  bonus words (scored, not listed), mirroring English HIDDEN. Asset size U.
- **Coverage.** Obvious words are noun answers only. A missing common verb
  is not a fairness miss, because the contract says the grid holds nouns.
  Teach that on level 1: all nouns, and the ghost finger traces a noun.
- **Wheels.** Nouns only lower the answer density of each wheel. Expect
  wheels one letter longer: Easy 6, Medium 7, Hard 7–8, Expert 8 (U).
  Exclude wheels with Ъ; allow at most one each of Ь, Ы and Й.
  Certification decides the rest. A per-language tier table is the only
  new mechanism.
- **Letter frequencies (U).** Not measured; no figures from memory. Measure
  letter shares and the vowel share over noun answers of rank ≤ 20k in
  `lexicon_ru.tsv`, and the same over certified wheels (the `letters.py`
  logic with the Russian vowel set аеиоуыэюя). Use them only to check that
  certification does not skew wheels (§3.4), not as a new heuristic.
- **Bloom RU.** The growable graph over noun keys will be sparser. Recheck
  SWAP_MIN = 3 against the count of 8-letter keys.
- **How to measure.** Build `lexicon_ru.tsv` in the English format (SCOWL
  column 0, flag A for noun answers, B for other lemmas, rank by lemma),
  point `LEX_PATH` at it, and run `cert.py VAR TIER 1` and `pm.py` with a
  Russian `TIERS` table. Accept when every pool is at least 500 and the §5.1
  targets hold.

## 5. Validation

### 5.1 Metrics and targets (prototype now; port to the `:tools` stats)

| Metric | Command | Target | R1 (+R2) status |
|---|---|---|---|
| Obvious 5+ missing (R1 definition) | gate in search | 0 | 0 by construction (`pm.py` missO5 uses the old root-cap definition) |
| P@n mean | `pm.py` | ≥ .65 Easy/Medium, ≥ .60 Hard/Expert | .75/.71/.64/.68 ✓ |
| b50 median / p90 | `pm.py` | ≤ 1/3 Easy/Medium, ≤ 2/5 Hard/Expert | 0/2, 1/3, 2/5, 2/4 ✓ |
| miss5k = 0 share | `pm.py` | ≥ 60% Easy/Medium, ≥ 30% Hard/Expert | 80%, 61%, 38%, 29% (Expert ✗ by 1 point) |
| E median per tier | `pm.py` | §2.3 bands; Expert ≥ Hard + 2 | ✓ (Expert at the edge) |
| Ramp | `endtest.py` | P(phase 3 > phase 1) ≥ .85 on delivered levels | .97/.80/.87/.89 with R3 on the current pool (Medium ✗); not rerun on R1 |
| Daily pairs | R4 rule | day 2 never easier | by construction |
| Pool | `cert.py VAR TIER 1` | ≥ 500 per tier | 880/495/465/795 (Medium, Hard ✗) |
| Repeat freshness | `fresh.py TIER 40` | report | same word set on repeat |
| Bloom depth at 8 letters | `bfindv.py 200 60` | median ≤ 20, p90 ≤ 65; breaks ≤ 8%; resets 0 | 18/65, 7.3%, 0 ✓ |

### 5.2 Owner playtest (about 45 minutes, two sittings)

1. **Word review, offline, 15 minutes.**
   `design/gameplay/scratch/review_base.tsv` has 80 rows, 20 per tier
   (`python3 -I review.py base 20`). Each row has the wheel, the grid words
   and the 10 most common bonus words. Mark:
   - any obvious word that should have been in the grid;
   - any answer that feels obscure;
   - a fairness score from 1 to 5.

   Pass: at most 1 missing-obvious flag per 10 levels, and at most 1
   obscure flag per 10 levels in Easy and Medium. Repeat on R1
   (`review.py u12 20`) and on loop-free Easy (`review.py u12l0 20`).
2. **Device session, 30 minutes, fresh install.** Play Endless Easy 1–10,
   Medium 1–10, Hard 1–5, Expert 1–3, today's Daily, and 2 Bloom runs. For
   each level, record in a TSV: tier, level, wheel, seconds, hints, bonus
   words before the first grid word, difficulty 1–5, fairness 1–5, and a
   note. For each Bloom run: the stage reached, and whether it ended
   because a word could not be found or because the player was too slow.
3. **Calibration.** Compute the Spearman correlation of difficulty ratings
   with E (target ≥ 0.5). Tier means must rise. Shift the §2.3 bands so
   the owner's mean difficulty lands near 1.5 Easy, 2.5 Medium, 3.5 Hard
   and 4.2 Expert. Log the wheel and words of every level rated fairness 2
   or lower, and fix it with a rule, not a word-list patch.

## 6. Open items

- Not run:
  - R7 on the full candidate list;
  - the Kotlin cost of E;
  - human tracing order (the model player is a proxy);
  - every Russian number;
  - the Bloom HP horizon;
  - R2 for Medium (Medium also has 219 roots with no gated layout).
- Owner decisions:
  - wordfreq vs Google Books RU;
  - whether Russian inflected forms count as bonus words;
  - whether extra-letter wheels (no whole-wheel word) are acceptable in
    Medium;
  - whether loop-free Easy grids look good enough.
- Files: scripts and every jsonl/json used above are in
  `design/gameplay/scratch/pin/` (`out/`); the review sheet is
  `design/gameplay/scratch/review_base.tsv`; the early pre-check script is
  `design/gameplay/scratch/pool.py`.
