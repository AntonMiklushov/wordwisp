# Concept

Name: **Wordwisp**, tagline **"the clean one"**. Application ID:
`com.miklushov.wordwisp`. Published under the owner's own name
(miklushov.com), with no studio for now. The name "Word Tracer" was dropped
because an F-Droid game of the same genre already uses it.

A free, open-source (GPL-3.0), offline word game for Android. The player
traces letters on a wheel to form words that fill a small crossword. Levels
are generated, not hand-made, so play never runs out. Each day brings a new shared crossword at every difficulty.

"Clean" has three meanings, and every decision below serves at least one:

1. **Clean look.** No textures, no bitmaps, no photos. Every pixel comes
   from code: shapes, strokes, a generated palette, synthesized sound.
2. **Clean deal.** No ads, no tracking, no accounts, no coins, no
   purchases. The app asks the user for no permissions and declares none
   of its own, not even `INTERNET`. The only manifest entry is the
   app-private signature permission that AndroidX adds for Compose's
   non-exported broadcast receivers; removing it breaks Compose.
3. **Clean solve.** Every Daily starts blank. The player can choose one
   letter to reveal. Results record whether the hint was used.

This is a game in an established genre (letter wheel plus crossword). It
copies no specific game's name, art, themes, level layouts, or progression.
In particular it has no landmark, travel, or scenery themes.

## Core loop

1. The screen shows a crossword grid (top) and a letter wheel (bottom).
2. The player drags across wheel letters. A line follows the finger and the
   current word shows above the wheel.
3. On release:
   - **Grid word:** its cells fill in. Crossing cells fill for both words.
   - **Bonus word:** a valid English word that is not in the grid. It counts
     toward the bonus total and the bonus list.
   - **Already found:** the matching cells pulse.
   - **Not a word:** the line shakes and fades.
4. The level ends when every grid word is found.

Controls besides tracing:

- **Shuffle** rearranges the wheel letters.
- **Hint** opens one letter of the player's choice. The button starts
  picking: empty cells are highlighted, and a tap on one opens its letter.
  Tapping the button again or starting a trace cancels. A cell smaller than
  48 dp also takes a tap within half a cell of it.
  Hints are free and unlimited in Endless and Custom grid. In Bloom each
  one costs HP (see Bloom). Each Daily, including an archive puzzle, has one
  hint per language and difficulty. A badge on the button shows 1 until a
  cell opens, then 0. Cancelling is free. Starting over and cold starts keep
  that letter open. There is no currency.
- **Tap mode** lets the player tap letters one by one instead of dragging,
  for accessibility.

## Modes

### Daily

- One puzzle per calendar day and difficulty (Easy, Medium, Hard, Expert).
  The difficulty slider picks which one Home and the archive show.
- The day uses the device's local date. Puzzle `#1` is the launch date,
  Monday 2026-11-30. There is no last day.
- A Daily is made on the device by the Endless generator with one fixed salt,
  the same on every phone, without the gentle Endless openings. Every fifth
  day peaks. Every grid starts empty.
- Within one difficulty and language the same wheel does not come back within
  60 days. The promise holds within one generator version: after an update
  that changes the generator, a puzzle opened before it and a new one may
  share a wheel sooner. Different difficulties are independent.
- Each of a day's four puzzles has its own progress and result. A puzzle is
  stored when it is first seen (the Home silhouette counts) and kept for good
  (see Stability contract). A cold start clears unfinished play except the chosen Daily letter.
- The archive lists past days at the chosen difficulty and marks days solved
  only at another one. Archive solves count in Played, Completed, and solve
  times.
- Home offers every day of the current week from Monday through today, also on
  a first launch. Today is the counted Daily; an earlier day is a replay: the
  same puzzle (the stored one, else generated), with its own hint and progress.
  It changes no count, time, calendar or archive state, and says so. Playing a
  finished replay starts it over; replays of other weeks are removed then.
- Results of 0.6.5 belong to the difficulty their weekday had then (Monday
  and Tuesday Easy, Wednesday and Thursday Medium, Friday and Saturday Hard,
  Sunday Expert) and open as finished.

### Endless

- The player picks a tier on the Home difficulty slider: Easy, Medium, Hard,
  or Expert. Medium is the default.
- Each install has its own unbounded ladder for each tier and language.
  A saved random seed varies root order and layouts and carries over with
  device transfer. The number counts games in that tier, starting at 1.
- Roots do not repeat until the tier's certified roots are used up. Each new
  cycle rotates the root order within each ramp phase. The install seed and
  ladder position determine the layout search seed.
- Within a tier, difficulty ramps with a sawtooth. Certified roots are
  grouped by estimated solving effort. The final pick rewards obvious-word
  coverage and proximity to the target effective word count. The first ten
  levels stay in the lower phases and place every obvious answer.
  Each install draws ten different roots from the forty lowest-effort roots
  certified to place every obvious answer, or from all such roots if fewer qualify.
  After onboarding, every fifth level peaks before the next drops back.

### Bloom (timed)

Working name. A survival mode where the grid grows.

- Starts with a 4-letter wheel and two or three grid words.
- When the grid is filled, one letter joins the wheel. The new wheel is a
  word one letter longer whose letters contain the previous ones. New
  words attach to the already filled grid and cross its letters. The
  stage can also drop one letter and add two, swap one at the same
  length, or dissolve part of the old grid. Growth stages try to add two
  or three words across those options. If they all fail, the stage
  retries with a minimum of one before starting a fresh board. A new
  letter that duplicates an old one may be used through either copy.
- At 8 letters the wheel stops growing: each stage swaps one letter (one
  leaves, one arrives), and the oldest part of the grid dissolves, so the
  grid always fits the screen. Bloom's grid is at most 10 columns × 8
  rows and never rotates. Swaps add two to four words through stage 15
  and three to four from stage 16. If none of the candidate boards meets
  the minimum, the swap retries with a minimum of one. If no next stage
  fits, the run continues on a fresh board of unused words.
- No word is placed twice in one run, even after it dissolves; the run
  keeps a list of used words. A bonus word scores once per run.
- HP starts at half a bar and drains continuously at
  `(1 + 2.5 × ln(stage)) / 300` bars per second. A grid word restores
  `min(1, 0.75 + 0.1 × (length − 3)) / (1 + 0.6 × ln(stage))` of the bar:
  almost a full bar at stage 1, about a third at stage 10. A bonus word
  that 0.6.5 could put on a grid (lexicon flag MAIN) restores 50% of the
  grid amount, also if it is bonus-only now. Other accepted bonus words,
  including crude ones, restore 30%.
  A word found earlier as a bonus restores grid HP when it later
  fills a slot and scores only once. A miss costs nothing. Shuffle is
  free.
- A hint costs `0.75 / (1 + 0.6 × ln(stage)) / 4` of the bar at every
  difficulty, taken after the drain up to that moment. The button is
  disabled while HP is not above the cost, so a hint never ends a run.
  Picking is cancelled then, and on a stage change, the run's end and the
  game menu. A hint made on an earlier stage, or one HP no longer covers,
  opens nothing, sounds like a miss and shakes the «?» button (a short
  fade with animations removed). The bar flows down and a `−N%` label
  shows the price. Hinted cells are saved with the run and end with
  their stage. A word the hints complete is solved with no points, HP,
  flow or word count; if it was the last one, the stage clears as usual,
  with the stage-clear points. A traced grid word with hinted cells counts
  as `length − hinted cells` for its points, HP and flow; below three
  letters it earns none of them. A hinted crossing cell counts for every
  word through it. A hint still waiting when the run ends opens nothing
  and sounds like a miss.
- Words get longer and rarer with each stage.
- There is no pause. Time keeps running while the app is in the
  background and while the game menu is open. On return, HP is recomputed
  from elapsed time. If HP reached zero, the run ended at that moment.
  Within one device boot, elapsed time is the monotonic-clock delta.
  Across a reboot it is `max(0, wall-clock delta)`. Closing the app
  drops a still-running Bloom run. Runs that have ended are recorded,
  including when the player chooses Start over.
- Score is the point of the mode: players come back to beat their best.
  The scoring rules are in Bloom scoring below.
- Score feedback: a floating `+points` rises from each found word into the
  score counter, which rolls up smoothly. The flow meter is a thin glow
  along the HP bar; its multiplier label pops when it rises.
- Run end: the board fades out with a low thud, then the score counts up
  beside the personal best (with a celebration when beaten), stage,
  words, longest word, best flow, and time, and the grid words left
  unfilled ("Not found", in grid reading order; a tap on one opens its
  definition card). The screen stays awake while
  a run is live. A local top-10 list keeps
  past runs with dates. Share text carries the score. All of it stays on
  the device.
- Motion: new cells grow in on springs as a wave along each word, and the
  camera eases out to fit the larger grid. The new letter flies into the
  wheel while the others slide apart along the circle. Dissolving cells
  fade and shrink. The HP bar flows smoothly; when it is low it pulses
  with a soft heartbeat haptic.

### Bloom scoring

Design goals: every word feels worth finding, long and rare words feel
special without dwarfing everything else, multipliers change smoothly
instead of jumping, and every number shown is a clean multiple of 5.

Points for a grid word:

`points = round5(base(length) × rarity × flow × stage)`

- **Base by length**, a gentle curve `10 × (length − 2)^1.25`, shown as
  a table: 3 → 10, 4 → 25, 5 → 40, 6 → 55, 7 → 75, 8 → 95. An 8-letter
  word is worth about 9 three-letter words, not 16.
- **Rarity**, continuous from the word's frequency rank:
  `1 + 0.6 × clamp((log10(rank) − 3) / 2, 0, 1)`. Top 1,000 words ×1.0,
  rank 10,000 ×1.3, rank 40,000 (the grid-word ceiling) about ×1.48.
  Words at ×1.3 or more get a small "rare" sparkle when found. Words
  without a rank count as ×1.0. Bonus words never get a rarity
  multiplier above ×1.0, so hunting obscure short bonus words is not a
  strategy.
- **Flow** replaces a hard combo counter. A flow meter between 0 and 1
  decays exponentially (time constant about 10 s) and each word that
  scores adds `0.035 × (length − 1)` to it, capped at 1 (a word scores once
  per run; with hinted cells, length is the reduced length). The word is scored with the
  flow it arrives into (before its own increment), so the multiplier
  `1 + flow` rewards the rhythm that led to it. Exponential decay makes
  the multiplier graded by pace instead of all-or-nothing: in simulation,
  steady 5-letter words give about ×1.6 at one word per 2 s, ×1.3 per 4 s,
  ×1.1 per 8 s, and ×1.0 when idle. A linear drain was rejected because
  it either saturates or sits at ×1.0.
- **Stage**: `1 + 0.1 × (stage − 1)`, so the score grows along with the
  pressure of the faster HP drain.
- **Hinted letters** do not count: a grid word with `k` of them earns
  points (with its own rarity), HP and flow as a word of `length − k`
  letters, and nothing if that is under 3.
- **Bonus words** score half, add half the flow, and score once per run. One that a
  later stage gives a grid slot stays listed until that slot is solved.
- **Stage clear**: `round5(20 × stage × HP share)`.

Examples: a common 4-letter word early on is about 25. A 5-letter word of
rank 5,000 at stage 4 with flow 0.4 is about 90. A rare 8-letter word at
stage 10 at a fast pace (flow 0.6) is about 460: a highlight, not a
jackpot. All
constants are starting values for playtesting and the feel lab.

Frequency ranks come from the build-time word pipeline (Google Books
unigrams, CC BY 3.0). The same ranks drive word rarity in level
generation.

### Custom grid

- The player draws a shape on an editor grid by tapping or dragging over
  cells.
- Shape rules: every horizontal or vertical run of two or more cells is
  3 to 8 cells long, every cell lies in at least one run, and the shape is
  connected. The editor highlights violations live.
- The game fills the shape. The wheel has one letter more than the
  longest run, at most 8 (a longest run of 8 gives an 8-letter wheel). A
  root word of the wheel length gives the letters, and every slot gets a
  distinct word spellable from them, respecting crossings. Several roots
  are tried. Decided 2026-11-29: with a wheel exactly as long as the
  longest run, every longest slot must be an anagram of the wheel and
  dense shapes almost never fill (0 of 20 in prototype tests, 17 of 20
  with one extra letter).
- If no fill exists, the game says so and highlights the most constrained
  region instead of failing silently.
- The puzzle is deterministic from (shape, seed, dictionary), so a shape can be shared
  as a short text code through the share sheet. A friend who enters the
  code gets the same puzzle. No network is involved. The shared message
  says what the code is, how to open it and where to get the game; Import
  accepts the whole pasted message.

## Daily stats

Played and Completed count distinct calendar days. Every solved puzzle
contributes a time, including puzzles played in the archive. The activity
calendar marks a day clean when any solve of that day's puzzles, at any
difficulty and on the day or in the archive, used no hint; it marks the day
as hinted when every known solve used one. Existing results keep their times.

Share text contains no spoilers and is sent through the Android share sheet,
so the app still needs no network permission. Example:

```
Wordwisp Daily #42 · Thu · Medium
🟩🟩🟩🟩🟩🟩🟩  7/7
+3 bonus
```

One square per grid word. Words containing a hinted letter are yellow.
The share text includes the hint count when a hint was used.

A solved Custom grid shares its result (squares, bonus and hint counts, the
code and the link) or the code alone. The About page's URL opens the browser.

## Difficulty model

Difficulty has several independent axes. A tier is a preset over all of
them, and the endless ramp moves within the tier's ranges.

| Axis | Easier | Harder |
| --- | --- | --- |
| Wheel letters | 5 | 7–8 |
| Grid words | 4–7 | 10–14 |
| Minimum word length | 3 | 4 (3-letter words only as fully crossed glue in dense blocks) |
| Word rarity (frequency-rank cap for grid words) | top ~12k (and the root word within ~12k) | top ~40k |
| Crossings per word | many (more help) | few |
| Rare words | none | at least 1 (Hard) or 2 (Expert) per grid |
| Plural pairs (`CAT` and `CATS`) | allowed | limited |
| Grid style | open crossword | dense blocks: parallel words touch, every run is a word |

The generator estimates solving effort by counting attempts in frequency
order for each slot length, up to the rarest grid word of that length.
Playtesting calibrates the estimate
later.

## Level generator

Pure Kotlin. No Android imports.

1. **Pick a root word** of the wheel length from the tier's certified
   roots (a build-time list of roots that generate a level passing every
   gate). Its letters, as a multiset, become the wheel.
2. **List candidate words.** These are all dictionary words that the
   multiset can spell and that meet the minimum length. A letter-count
   subset check over the whole word list is fast enough to run on a phone.
3. **Choose grid words** from the candidates within the tier's rarity cap.
   No letters are open at the start, in any mode or tier.
   The root word is always included. Words that are offensive, archaic
   or literary (reviewed list), proper nouns, or abbreviations are
   excluded. A Daily or Endless grid must include all eligible common
   words of five letters or more and at least two thirds of all eligible
   common words. Eligible common words meet the tier's answer spelling-list
   cap and minimum chosen length, with frequency rank at most 12,000 for
   words of five letters or more and 5,000 for shorter words.
   A word whose every letter is a crossing is found
   automatically when its last cell fills; it earns no Bloom points.
4. **Lay out the crossword.** Place the longest word first. For each next
   word, try every legal crossing with placed letters. A crossing is legal
   when every touched cell is empty or holds the same letter and word ends
   are not extended. In open tiers (Easy, Medium) no two words touch side
   by side. In dense tiers (Hard, Expert) parallel words may touch, but
   only when every new run of two or more letters is itself a grid word.
   Loops are optional in all tiers.
   Score layouts by crossings and by bounding-box fit. Try several
   orders and keep the best. Drop a word that cannot be placed and try a
   replacement.
5. **Everything else is bonus.** Candidate words that are valid but not in
   the grid are accepted as bonus words.

Invariants that tests must enforce:

- The same seed, generator version and dictionary (ё on or off) give the same level.
- Words that insult a group of people are never grid words.
- Every grid word and every bonus word is in the dictionary.
- The wheel can spell every grid word.
- The grid is connected, and every run of two or more adjacent letters in
  the grid is one of the grid words.
- The layout fits the tier's box: 9 columns × 7 rows for Easy, Medium,
  Hard and Custom Grid; 10 × 8 for Expert. No word hangs (one crossing,
  at its first or last letter).
- Generation finishes within a fixed operation bound (never a wall-clock
  budget).

Randomness comes from an in-repo PRNG (SplitMix64) seeded explicitly. Code
never depends on hash-map iteration order or on `java.util.Random`.

### Stability contract

- **Daily puzzles are made on the device.** A Daily opened for the first time
  is the same wherever the generator and dictionary versions are the same. An
  opened one never changes: not on a cold start, not on solving, not on an
  app update. An update may change Dailies not opened yet, so two phones on
  the same app version can show different grids for a day that one of them
  opened before the update.
- **Endless levels are generated on the device.** They may change between
  app versions. A saved, in-progress level stores its full content, so an
  update never changes it under the player. Exception: the first start of
  0.7.0 drops older boards, games in progress and share codes. Settings,
  language, calendar, results, statistics, Endless numbers and
  Bloom scores stay.

## Words

- **Commonness tiers for grid words:** SCOWL size levels (10 to 70), under
  Kevin Atkinson's MIT-like licence. The levels include inflected forms
  (`NOTES`, `STONES`) and map naturally to difficulty tiers. Lemma-only
  lists such as NGSL are too small and lack inflections.
- **Rank within a tier:** Google Books Ngram English unigram exports
  (CC BY 3.0), aggregated at build time. Only derived ranks ship.
- **Bonus words:** ENABLE (public domain).
- **Filter:** LDNOOBW English (CC BY 4.0) and dsojevic/profanity-list
  (MIT), plus a reviewed in-repo list. Matching words are never grid
  words. There is one kind of bonus word: every accepted one is counted
  and listed, crude ones too. Group insults (`tools/data/grid/insult-*`)
  and slurs are not accepted at all.
  Archaic or literary words (reviewed list) are never grid words but are
  listed bonus words. Reviewed abbreviations and informal clippings are
  rejected even as bonus words.
- **Owner's lists** (`tools/data/grid/`, applied by `:tools` on top of the
  sources, strongest first): `never-*` (group insults) and `crude-*` leave
  all grids; so does every English form in `tools/data/inflections.tsv`
  (plurals, `EATS`, `WALKED`, `WALKING`). Their bonus status does not
  change (`insult-*`, a subset of `never-*`, is rejected). `rare-*` words
  are grid words on Hard and Expert, whatever their frequency or
  spelling-list size. In Custom and Bloom, and nowhere else, one that was
  a 0.6.5 grid word stays allowed by its rank.
- Archaic or literary words are our own hand-reviewed selection, recorded
  in the reviewed in-repo list. Wiktionary and an OpenSubtitles frequency
  list were used only as shortlisting aids; neither is read by the build
  or ships.

Rejected: anything with a non-commercial or research-only clause, which
covers Google Books Syntactic Ngrams, Norvig `count_1w`, SUBTLEX-US
standalone, and wordfreq until its data provenance is resolved.

All source lists live in `data/` with their licence texts. The `tools` CLI
builds one compact asset from them: word, frequency rank, and flags. The
engine is language-agnostic, so another language means another dictionary
asset.

**Russian ё** is a switch in Settings, not a second language. Off: ё is
written as е, as before. On: ё is a letter of its own on the wheel, in the
grid and in play. Endless, Bloom and Custom boards follow the switch when they
are made. Daily, the archive, a preview and a replay never do; they always use
the dictionary with ё written as е. A changed switch reaches new boards only:
a started Endless or Bloom board, and a shared Custom code, keep their own
dictionary. Endless progress and Bloom records are shared by both settings.
How often ё appears is left to the words themselves.

## Visual design

- **Shapes only.** Circles, rounded squares, and strokes with round caps.
  Flat color with no gradients, textures, or images. Shadows are avoided.
- **Generated pastel palette.** One neutral background and ink, plus one
  soft accent hue per tier (mint, periwinkle, mauve, peach). The chosen
  difficulty sets the hue of every screen; no screen mixes tier hues. Colors come from an OKLCH generator with high lightness and low
  chroma, never neon. Filled surfaces are pastel with dark ink on top. A
  slightly deeper tone of the same hue is used for strokes and small
  marks. Contrast stays AA in both themes. Light and dark themes are both
  supported.
- **Typography.** Golos Text, bundled (SIL Open Font License), for letters
  and UI, so the game looks the same on every device.
- **Wheel.** A soft disc with letters on it. Selected letters get a
  pastel disc. The trace is not a straight line: selected discs merge
  into each other like a liquid. A neck of the same color stretches from
  the last selected disc toward the finger, thins as it stretches, and
  snaps with a small elastic wobble when the finger reaches the next
  letter or backs off. Where the trace folds, crosses itself or passes
  close to a selected letter, the corner is rounded and the narrow gap
  is closed, as if a ball had rolled along the outline. The ball shrinks
  steadily as the room closes, so a small move of the finger changes the
  shape only a little. Open middles stay open, and a trail at rest has
  no small holes. It is drawn as an analytic metaball path, so it stays
  sharp at any size and needs no blur shader.
- **Grid.** Hairline rounded cells. A found word fills cell by cell.
- **Motion.** Short (150–250 ms) and ease-out. Respects the system
  "remove animations" setting.
- **Sound.** Synthesized at runtime: short, deep, soft clicks in the
  spirit of a well-tuned system UI (the owner's reference is GrapheneOS).
  Details in Game feel.
- **Haptics.** Light. Details in Game feel.
- **Icon.** A vector adaptive icon: a few dots on a circle joined by one
  stroke. Includes a monochrome layer for themed icons.

## Game feel

Feel is a first-class requirement, not end-of-project polish. Every player
action gets an immediate, proportionate response in at least two channels:
motion, haptics, and sound. Nothing waits on a loading screen.

### Input

- **Generous hit areas.** A letter selects when the finger enters a circle
  larger than the drawn letter. Hit areas never overlap.
- **Backtracking.** Dragging back onto the previous letter deselects the
  last letter, so a slip is fixed without lifting the finger.
- **Cancel.** Releasing outside the wheel with one letter or none selected
  cancels without penalty.
- **Smooth trace.** The trace line follows the finger every frame, with
  light smoothing and no visible lag. It snaps to letter centers once they
  are selected.
- **High refresh rate.** Animations run at the display rate (90 or 120 Hz
  where available). Frame drops on a mid-range phone count as bugs.

### Haptics

Uses `View.performHapticFeedback` with `HapticFeedbackConstants` only, so
the app needs no `VIBRATE` permission. Respects the system touch-feedback
setting and has its own off switch.

| Event | Haptic |
| --- | --- |
| Letter selected | Light tick |
| Letter deselected (backtrack) | Softer low tick |
| Grid word found | Click, then a short rise |
| Bonus word found | Double light tick |
| Already found | One soft tick |
| Not a word | Low thud, gentle rather than punishing |
| Shuffle | Quick tick per letter as it moves |
| Hint | One click when the letter lands |
| Level complete | Rising sequence timed to the celebration |

### Sound

- Synthesized at runtime on a low-latency path, with no audio files.
- The voice is a short, crisp tick: a band-passed noise transient plus a
  short sine body in the low kHz, in the spirit of the GrapheneOS system
  clicks. Buttons, toggles and events differ by tick count, spacing, pitch
  direction, band and a short ring, not by loudness.
- Each next traced letter clicks a few percent higher, so a word still
  feels like it rises. Backtracking clicks slightly lower and softer.
- A found word is a tick with a short ring. A solved grid is a rising run
  of such plinks.
- A miss is a quick low-pitch triple tick, never a buzzer or a thump.
- Sound uses the media stream and has its own switch and volume.
  The usual 60 % leaves room above for a louder game.
- A press has one sound, the game's own. The phone's touch sound is kept
  out of the game.
- Every sound is paired with a light haptic, and the two are timed
  together.

### Motion

- Spring-based animation for anything that moves, short ease-out for
  fades.
- **Found word:** the letters fly from the wheel into their grid cells,
  and the cells fill in a quick wave along the word.
- **Bonus word:** the word shrinks into the bonus counter, which bumps.
- **Already found:** the existing cells pulse once.
- **Not a word:** the current word shakes slightly and fades.
- **Shuffle:** letters slide along the circle to their new places.
- **Hint:** the empty cells light up; the chosen cell's letter drops in.
- **Level complete:** generated geometric particles (dots and short
  strokes in the palette), one arpeggio, then the result card slides up.
- The system "remove animations" setting replaces motion with simple
  fades. Haptics and sound remain.

### Flow

- Cold start to playable in under one second on a mid-range phone.
- Switching apps or restoring an Android-saved session keeps the board
  and progress. After closing the app (including swiping it away), a cold
  launch opens Home and clears unfinished games in both languages.
  Completed results, stats, Endless counters, Bloom scores,
  settings, and Custom editor drafts are kept.
- Endless advances to the next level after a short pause, with no
  confirmation dialogs.
- Choosing Russian asks once, also after an update, whether ё is a letter of
  its own: a page titled «Буква Ё» with two answers, «С буквой Ё» and «Без Ё».
  It comes before the tutorial or Home and never again; Settings can change the
  answer. English never asks.
- On first launch, choosing a language opens a short interactive tutorial
  before Home. A ghost finger demonstrates the first word twice on a
  three-letter wheel. The player can close the tutorial with the X, or
  find the two crossing words, tap a word in the grid to see its
  definition and then tap Play. Either action takes them to
  Home and marks the tutorial done. Returning players can open it from
  Settings → How to play. The instructions adapt to tap mode.
- Settings changes apply immediately.

### Tuning

- A hidden developer screen ("feel lab") exposes hit radius, smoothing,
  spring stiffness, haptic strengths, and sound parameters as live sliders,
  so tuning happens on a real device rather than in code.
- A device checklist covers every event in the haptics table. The owner
  runs it on a physical phone before each release, because the build host
  has no usable emulator and JVM tests cannot judge feel.

## Adaptive layout

The game must look right on every window size and aspect ratio, from a
small phone to a tablet, in split screen, and on foldables.

- One layout rule set driven by the current window size, not by device
  type: stacked (grid above wheel) for tall windows, side by side (grid
  left, wheel right) for wide ones.
- The wheel and the grid cells size themselves to the space left, within
  comfortable limits for thumbs and for reading.
- Foldables: unfolding or folding never restarts the level, loses input,
  or replays animations. The layout animates to the new size. In tabletop
  posture (half folded, hinge horizontal), the grid sits above the hinge
  and the wheel below it. Nothing interactive sits on a hinge.
- Rotation and multi-window resizing behave the same way. Lock portrait in
  Settings keeps the app upright.
- **No vertical scrolling.** Up to font scale 1.3 every screen fits its
  window: spacing and tiles shrink first, then the rest goes to pages that
  turn to the side, with a row of dots below or beside them (at most seven;
  a smaller end dot means more pages that way). Only the licences scroll.
  Above 1.3 a screen may scroll, and everything on it can be reached.
- JVM screenshot tests cover a fixed matrix of window sizes: small phone,
  phone, phone landscape, fold cover, fold open, tabletop, split screen,
  and tablet.

## Level quality

Generated levels must be fun to look at and to solve, not just valid. A
sparse staircase of short words from one anagram family is a failure.
The generator measures each candidate level and keeps the best one.
Candidate metrics, to be tuned against levels the owner rates:

- Crossings per word, and the share of words with two or more crossings.
- Bounding-box fill and aspect ratio fit to the screen.
- No dangling tails: few long words that touch the grid at one cell only.
- Word-length mix: limited share of three-letter words.
- Variety: caps on near-duplicates such as plural pairs and words that
  share a long prefix.
- Letter choice: the wheel spells many good words, not one anagram set.

## Screens

- **Home:** the W mark of drops, the daily card (number,
  weekday, silhouette, a picker of this week's days, Play; an earlier day's
  weekday line says it is not counted, and the title and silhouette start the
  shown day too; in portrait the silhouette takes the height left, so the
  bottom row stays on screen), two equal tiles for Endless (level of the
  chosen tier) and Bloom (best score), the difficulty slider, and a row of
  round buttons: Custom grid, Archive, Stats, Settings. Wide windows put the
  Daily in the left column. The slider is one saved value for both
  languages; its thumb follows the finger, the hue follows the thumb, and a
  release springs to the nearest stop.
- **Grid editor:** draw a shape, see rule violations live, generate,
  share or enter a shape code.
- **Game:** grid, current word, wheel, Shuffle, Hint, bonus counter,
  and a top-right menu. The menu opens a bottom sheet with Main menu,
  Start over, and Continue. Back or tapping the dimmed area continues
  play. Main menu returns Home and keeps the board. Start over clears
  found words, bonuses and time. Only Daily keeps the chosen hint. In Bloom it
  records the current run and starts a new one with a fresh seed;
  the board fades out before the fresh one grows in.
  The tutorial uses its own close button.
- The **Result** screen puts hints used, bonus count, and time at the top
  as equal tiles that count up. A result always has every word, so it
  shows no word count. A silhouette of the solved grid fills in below when the
  window has room. Found bonus words sit in their own panel as chips that
  wrap into rows; the in-game bonus list uses the same panel. Screen
  actions are a row of tiles in the bottom thumb zone, here and in the game
  menu: an icon above the label, Home first, secondary actions in the soft
  accent, the main action wider, in the full accent, at the right end. The
  row wraps into two when a label does not fit; short windows put icon and
  label in one line. A lone Home is one low tile across the width. Daily and custom
  puzzles offer Share (Custom also Share code), Endless offers Next, and
  Bloom offers Play again.
  Daily (including the archive), Endless, and Custom results list the
  visible bonus words in the order the player found them, when present.
  The Bloom result lists unfilled grid words in the same chip panel; each
  chip opens its card.
- **Stats** opens with the number of words found: every grid and bonus word
  the player traced in any mode, except in replays. Words opened by hints or
  by crossings do not count. It starts from the solved Dailies kept by an
  older version. Then come the Daily totals in two tiles, followed by a
  Monday-first calendar for the last five weeks and a solve-time histogram.
  Endless shows levels finished by tier. Bloom shows the best score and
  up to ten top runs ordered by date. Charts animate on entry and include
  TalkBack summaries. What does not fit the window goes to further pages;
  the Home button stays in place.
- **Archive:** newest-first tiles for past dailies show the puzzle number,
  short date, and whether the puzzle of the chosen difficulty is solved,
  started, or unplayed; a corner dot marks a day solved only at another one. The
  grid turns pages to the side, with Home pinned below it.
- **Settings:** two columns of pastel tiles show tap mode, sound, haptics,
  theme, language, chaos and Lock portrait, and their current values,
  alongside How to play. The Sound tile holds a knob for the overall volume:
  a finger circling it turns it two full turns from 0 to 100 %. It moves in
  soft clicks, one per 2 %, each with a light haptic and the menu click at
  the new volume. At 0 the sound is off. A tap on the knob is the tile's own.
  In Russian the language tile holds a small
  «Ё» switch: crossed out and grey when off, accent-filled when on. About
  and Licences sit below in smaller tiles, with Home pinned at the bottom.
- **Store builds:** `fdroid` (F-Droid, GitHub) has chaotic mode. `play`
  (Google Play) shows its switch off and disabled with a note, makes only
  normal boards, and never shows chaotic ones saved by an `fdroid` install.
  Custom shares link to the build's own store page.
- **About:** version, licence identifier and the [source code repository](https://github.com/AntonMiklushov/wordwisp).
  The Source code action opens the link in the browser.

## Definitions

A tap on a solved word, on a board or on the solved result grid, opens a
small card with the word and a short definition in the board's language; a
crossing shows each found word through it, never an unfound one. Every listed
bonus word opens the same card; one without a definition says so. The card leaves the word
and the wheel visible and closes on any tap, Back, a trace, a solve or the
menu. The one exception: on the tutorial's last step, once every word is
found, the card may cover the wheel. The texts are bundled and read only on demand.

With ё on, a word with ё gets its own card when it has one. Otherwise it
takes the card of its е spelling only when that text is about this word, or
the card of its lemma (ёлки → ёлка) when that lemma has a text. Else the card
says «Нет определения».

## Accessibility

- Tap mode as an alternative to dragging.
- TalkBack labels for the wheel, the grid, and the controls.
- Touch targets of at least 48 dp. Text scales with the system setting.
- Found and hinted states never rely on color alone.

## Architecture

Gradle multi-module project, Kotlin DSL, version catalog, FOSS
dependencies only:

- `:engine` is pure Kotlin/JVM and holds the PRNG, dictionary, generator,
  layout, difficulty, game state machine and Dailies. It can become Kotlin Multiplatform later.
- `:app` is the Android app: Compose UI, Canvas drawing, persistence,
  sound synthesis, and haptics.
- `:tools` is a JVM CLI that builds the dictionary asset, prints levels as ASCII, and reports difficulty statistics.

Testing:

- `:engine` gets JVM unit and property tests, for example over thousands
  of seeds.
- `:app` gets JVM screenshot and UI tests (Robolectric-based), because the
  build host has no usable emulator.
- Before each release, the owner smoke-tests the APK on a physical device.

## Distribution

- F-Droid first: fastlane metadata in the repo, reproducible builds, no
  proprietary dependencies, no anti-features.
- Google Play optional, from the same source and build.

## Milestones

1. **M0 Toolchain.** Install the JDK and Android SDK, scaffold the
   modules, and build an empty APK.
2. **M1 Engine.** Dictionary pipeline, generator, layout, and difficulty,
   with property tests and ASCII output from `tools`.
3. **M2 Playable.** Game screen with wheel, grid, tracing, bonus words,
   shuffle, hint, and save/resume. Endless mode. Core game feel ships
   here: input forgiveness, haptics, sound, the main animations, and the
   feel lab.
4. **M3 Daily.** Dailies, stats, share, and archive.
5. **M4 Polish.** Feel tuning on devices, celebration effects, palette
   refinement, icon, accessibility, and dark theme.
6. **M5 Release.** Signing, fastlane metadata, reproducible-build check,
   and F-Droid submission.

## Out of scope for now

Decided 2026-11-29: no online features, no accounts, no leaderboard, and
no telemetry. The app has no `INTERNET` permission. There is no cloud
backup; device-to-device transfer of local data is allowed. Crash reports,
if added, go through a user-initiated share of the error text. If online
play returns later, the preferred shape is opt-in, nickname plus device
key without email, a shared-seed Daily Bloom board, and a FOSS server
that re-simulates submitted runs with `:engine`.

## Open questions

- Endless level variety beyond difficulty, such as one long target word or
  hidden word lengths. Decided for v1: one mechanic, with variety coming
  only from the difficulty axes.
- F-Droid's inclusion policy expects about three months of active
  development before submission.
- Daily Bloom: one shared-seed Bloom run per day, compared through share
  text only.
