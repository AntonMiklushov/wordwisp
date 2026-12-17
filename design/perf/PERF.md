# Performance: what the player waits on, and what to do (S5)

Base: §1–2 use HEAD `3030d9c` plus the working tree of 2026-11-30, except the v2 row, which uses `a178b42`. §3 uses `a178b42`. Raw data, harnesses
and profiles were removed in 8e69d3e (`git show 8e69d3e^:design/perf/scratch/`). **M** = measured here. **U** =
unmeasured: arithmetic, a model, or a phone figure.

**Machine.** JDK 17 HotSpot on a Ryzen 7 7800X3D. No device or emulator was
available (`adb devices` listed nothing), so **every phone figure is U**.

**Phone factor.** Phone ≈ **5×** the desktop *cold-process* time (U). The
plausible range is 3–8× for a 2022–23 Cortex-A78-class phone running ART.
Budget phones with only A55 cores can be about 15×.

**Cold base.** Players generate one level every few minutes. The base is
therefore the first call in a fresh JVM (`S5Cold2`, default JIT, 5 fresh
JVMs, min–max), not warm loops. `-Xint` is only an upper bound, because ART's
interpreter and JIT differ from HotSpot `-Xint`.

**Bloom v2.** The first pass modelled v2, because it was not yet in Kotlin.
v2 is now committed (`a178b42`) and measured directly (§3.1). The v2 row
below is updated with the measured figures.

## 1. Hot paths

| Path | Desktop (M unless marked) | Phone (U, 5×) | Thread / who waits |
|---|---|---|---|
| Engine load (`MainActivity.kt:46`) | EN `Engine` 78–90 ms cold. Split: asset read 13–17, `Lexicon` 67–86, certified 3–4, Daily archive 7–9. RU `Engine` 59–67 ms. Split: `Lexicon` 52–58 (this includes Russian bonus forms, which were not isolated), certified 2, Daily 5–6. Warm: 52 / 20 ms. `-Xint`: 1.36 / 0.47 s. Heap: EN +9 MB, RU +5 MB. One in-harness first call gave EN `Lexicon` 180 ms (outlier, after forced GCs) | EN ~0.4–0.45 s, RU ~0.3 s | IO, with the `Loading` screen up. Paid on every cold start, and again whenever the Activity is recreated while the process lives. Common triggers: Back, then reopen; also dark-mode or locale changes (`engines` is a `remember`). Paid again for every cross-language share code: `GameScreen.kt:283` and `CustomScreen.kt:116` call `readEngine` and bypass `engines` |
| Endless level (`Generator.kt` `generate`) | First level in a cold process: EN 102–137 ms, RU 72–83. Cold Medium: 23–38. Cold Expert: 41–71. Warm p50 / p95 over 200 levels: Easy 6 / 17–18 (RU warm max 31), Medium 6 / 12, Hard 15 / 35–42 (max 60), Expert 15–18 / 51–63 (max 83) | first level ~0.5–0.7 s. Later levels ~0.1–0.35 s | Default. `Loading` shows between **Next** and the board |
| Custom fill (`Custom.kt` `customFill`) | 20 golden shapes. Cold first call: 29–35 ms. Warm p50 / p95: EN 25–30 / 50, RU 16–17 / 27–48 | 0.1–0.25 s | Default, with `busy` set. 74% of the time is root ranking (`subKeys` × `byKey`) |
| Bloom stage, v1 at `3030d9c` (`Bloom.kt` `next`) | Warm p95: EN 1.9 ms, RU 0.5. Worst stage replayed (seed 176, stage 5, 111,088 ops, 66 wheels tried; the ops equal the Python run, so parity holds): warm 21–30 ms; cold (fourth `bloomNext` in a fresh JVM) **103–127 ms** | worst ~0.5–0.6 s | Default, but **inside** `BloomRun.submit` in the input loop (`BloomScreen.kt`). The clearing word's feedback and any queued ticks wait for it |
| Bloom stage, v2 (`a178b42`, M) | Warm, 50 seeds × 40 stages: EN p50 0.7 ms, p95 2.9, max 22 (ops p95 31k); RU p95 1.1 ms. Worst stage replayed in Kotlin (seed 144, stage 5, **400,482 ops**, 68 wheels, the same ops as Python): **113–214 ms cold** (n=3). The earlier model's range was 136–460 ms | warm p95 ~15 ms; cold worst **~0.55–1.1 s** | Same as above. HP is charged from the input stamp, so the new stage drains while unseen: ~1.7% of the bar per second at stage 5 |
| Daily decode | 2.6–5.4 µs warm, ≤1 ms first call | <0.1 ms | IO. No action |
| `classify` per traced word | EN 0.34 µs, RU 1.24 µs warm | <10 µs | **Main thread**, but negligible. No action |
| Sound synthesis (40,320 samples) | 9 ms cold, 1.1 ms warm | ~45 ms | Default. One bank (`LocalFeedback`). Building the 24 static `LOW_LATENCY` `AudioTrack`s is U. Fast-mixer slots are scarce, so some clips may fall back to normal latency (U) |
| Goo path and recomposition | not measured | U | The Canvas reads animation values in the draw phase, which is cheap. `finger` is read in composition (`Wheel.kt:209`), so every pointer move recomposes the Wheel body (U). Check recomposition counts in Layout Inspector before changing it |
| Prefs | not measured | U | One file. `level:`, `progress:` and `result:daily:N` are never removed (~1 KB/day, ~0.4 MB/year per language, U). The whole file is parsed on first access and rewritten on every `apply()` (each found word). **Every accepted Bloom word** waits for a `commit()` (fsync) of the whole file before its feedback plays, which is far more often than a stage clear |

**Where the time goes (JFR, M).**
- Endless: `search` takes 95% (`moves` 56%, `check` 24%, `metrics` 14%).
- Load: `Lexicon.<init>` takes 92% (string decode ~27%, `index` HashMaps ~23%, building the `keys` array with `letterKey` sorts ~12%).
- Bloom: about half the time is setup outside `ops`, paid on every `attach`. `nearDuplicate` alone is ~19% inclusive.

**The budget is not slack (M).** Every search spends its full budget: ops
p50 equals the budget. The p95 of 2–4× the budget has two causes. For Easy
and Medium it is the 10 onboarding levels, which run two deliveries. For Hard
and Expert it is the seed fallbacks.

In levels 10–209 (EN / RU), the last improvement of `best` comes after half
the budget in:

| Tier | Searches |
|---|---|
| Easy | 7–9% |
| Medium | 13–22% |
| Hard | 25–30% |
| Expert | 34–39% |

A budget cut changes all of those levels. It also needs a `GEN_VERSION` bump,
new goldens and re-certified roots. Its gameplay impact is unmeasured.

## 2. Plan (by gain ÷ (gameplay risk × code cost))

1. **Bloom: prefetch the next stage, and add an exact guard.**
   - `bloomNext` depends only on (seed, previous stage). Start it on Default
     when a stage is published (`BloomScreen.kt`). Keep a one-entry memo in
     `Engine` keyed by (seed, prev), holding the **in-flight** `Deferred` or
     lazy, so a clear that lands mid-prefetch waits for that computation
     instead of starting another. `bloomNext` checks the memo first.
   - Add `if (a[0] != b[0]) return false` at the top of `nearDuplicate`
     (`Grid.kt`). Each of its three rules implies equal first letters, so the
     results are identical.
   - Measured guard effect (M): the goldens pass and ops are identical. Warm
     Bloom cost falls from 111–139 to 70–74 ns/op. The worst shipped stage
     falls from 21–30 to 11–13 ms warm and from 103–127 to 90–104 ms cold.
     These are v1 figures at `3030d9c`. The guard was not re-run on
     `a178b42`, where warm v2 already costs 85–89 ns/op.
   - Gain: the stage-clear wait drops to ~0 whenever the player spends
     longer on a stage than its generation takes (the v2 worst case is
     0.55–1.1 s on a phone, U). Gameplay risk: none. Code: about 10 lines.
2. **Bloom saves in their own small prefs file (U; measure the `commit()`
   first).** Every accepted Bloom word blocks its verdict on an fsync of the
   whole shared file, which grows with Daily history. A separate file makes
   that write a few kilobytes. In the same change, drop `level:daily:N` once
   that day's result exists: Daily decode costs 5 µs.
3. **Process-level engine cache, loaded early.** Move `engines` out of
   `setContent` into a process holder: an `object` with one `Deferred` per
   language. Start loading the saved language in `onCreate`, before
   `setContent`. Use the holder at `MainActivity.kt:33`, `GameScreen.kt:283`
   and `CustomScreen.kt:116`. Gain: no reload on reopen, on recreation or on
   foreign share codes (~0.3–0.45 s each, U), and the load overlaps first
   composition (U). Risk: none. Memory: +5 MB only once both languages are
   loaded.
4. **Endless prefetch.** When level *i* is shown (`PuzzleScreen`,
   `GameScreen.kt:273`), generate `endless(tier, i+1)` on Default and call
   `store.rememberLevel("endless:T:i+1", it)` with no route. **Next** then
   opens from the cache with no `Loading`. Gain: 0.1–0.7 s per level (U).
   Risk: none, because the level is the same deterministic one. Cost: about
   5 lines.
5. **Cheaper `Lexicon` parsing, same asset bytes.** Decode the suffixes
   straight from the backing array instead of calling `readFully` per word,
   and pre-size the `byKey` / `bonusByKey` maps. Parity risk: none, because
   the asset format does not change. Gain: U; prototype it against the
   67–86 ms cold `Lexicon` time first. Storing the sorted keys in the asset
   would save the ~12% `keys` build, but it changes the format, so it is not
   proposed.
6. **Baseline profile (U, optional).** `androidx.profileinstaller`
   (Apache-2.0) plus a hand-written `baseline-prof.txt` for
   `com/miklushov/wordwisp/**`. On non-Play installs it helps only after the
   next dexopt. Measure on a device before adopting it.

**Not proposed:**
- Budget cuts or early exits (see above).
- New data structures for `classify` or Daily: both already take
  microseconds.
- Search micro-optimizations. Only cheaper-per-op changes keep the output
  identical, because `ops` is the budget clock and the RNG is drawn per move
  and child. Prefetch hides Endless anyway.
- Custom tuning: it runs off the main thread and takes ≤50 ms on desktop.

**Next measurement.** Before shipping v2, time items 1–4 on one real
mid-range phone. Wrap `System.nanoTime` around `Engine(...)`,
`endless(EASY, 0)` and the Kotlin v2 `bloomNext` on Python seed 144,
stage 5. Those numbers replace every U phone figure above.

## 3. Heat and battery (follow-up, base `a178b42`)

**Method.** Robolectric with the real `App` (`S5FramesTest`). The Compose
test clock was stepped in 16 ms frames, sampling at each step:
- **busy frames/s**: steps where a `Recomposer` had pending work, meaning
  an animation awaited a frame or a state changed. This counts frame
  callbacks, not proven drawn frames.
- **recompositions/s**: from `RecomposerInfo.changeCount`.
- **in-memory prefs writes/s**: changes of `bloom-run`.
- **JVM bytes allocated** per frame.

A `View` draw listener never fired under Robolectric, so draw-only
invalidations are not counted. On a device, busy frames are rendered at the
panel rate (60–120 Hz), whereas the test clock runs at 62.5 frames/s. Phone
power, fsync and thermal effects are **U**.

### 3.1 Measured

| State | Busy frames/s | Recompositions/s | Prefs writes/s | JVM alloc |
|---|---|---|---|---|
| Home, idle | **0** | 0 | 0 | 0.1 KB/frame |
| Puzzle, idle (before and after a drag) | **0** | 0 | 0 | 0.1 KB/frame |
| Puzzle, drag | every move | 1 per move | 0 | 75–86 KB per move, of which ~27 KB is test-injection baseline, so the **app share is ~48–60 KB per move** |
| **Bloom live, no input** | **62.5 (every frame)** | 8 | **8** | main 5.8 KB/frame; all threads 19.5 KB/frame (~1.2 MB/s) |
| Bloom, HP drain snapped instead of tweened (copy patch) | **16** (2 per tick) | 8 | 8 | main 2.5 KB/frame |

- **Sizes (M).** One year of Dailies leaves 1,098 keys and ~176 KB of
  values in the shared prefs file, before XML escaping. The Bloom save grows
  from 0.3 KB (stage 2) to 3.3 KB (stage 61), and `saveBloom` takes ~1 ms
  on the JVM.
- **Disk writes (U).** In AOSP, each `apply()` rewrites and fsyncs the
  whole file after a 100 ms delay, and a newer `apply()` supersedes an older
  one only inside that window. With 125 ms ticks, live Bloom therefore
  writes about 8 × 3 KB/s on a fresh install. After a year of Dailies that
  becomes about 8 × 180 KB/s, roughly 1.4 MB/s. If every Daily of the year
  was played, a 37-minute run (the "good" model player in BLOOM.md) would
  write ~3 GB to flash.
- **Bloom v2 engine (M).** Covered in §1. Stage generation is not a heat
  source: p95 is 2.9 ms per stage.

### 3.2 Code reading (static, certain)

- **No infinite or idle animation exists.** There is no `InfiniteTransition`,
  `withFrameNanos` loop or polling, and the date comes from an
  `ACTION_DATE_CHANGED` receiver. That matches the 0 frames/s idle result.
- **The Bloom tick runs continuously.** The loop at `BloomScreen.kt:119–123`
  wakes every 125 ms while the run lives, and it keeps waking while the
  Activity is paused or stopped: only the `tick()` is skipped. Each tick
  publishes `run.advance` (`BloomScreen.kt:90`, the `word == null` branch). That leads to `saveBloom`
  → `apply()` (`MainActivity.kt` `saveBloom`), and to a recomposition of
  `BloomContent` / `PlayGame`.
- **Every tick restarts two 125 ms tweens.** `fill.animateTo(hp, gauge)`
  (`BloomScreen.kt:202`) and `animateFloatAsState(run.flow, gauge)` (`:210`)
  each restart, so the HP bar animates without a gap at the panel rate.
  The drain is (1 + 2.5 ln s)/300 of the bar per second. On a ~960 px bar
  that is about 3 px/s at stage 1 and about 34 px/s at stage 50.
- **Low HP pulses continuously.** At HP ≤ 25% (`BloomScreen.kt:213–219`)
  there is a haptic tick and a 475 ms pulse every 850 ms, for as long as HP
  stays low. That is ~1.2 haptics/s, and frames are busy ~56% of the time.
  Other haptics are bounded by input: one per letter, plus 1–5 follow-up
  ticks on grid, bonus or win (`Feedback.kt:48`).
- **Each drag move recomposes the wheel body.** `finger` (`Wheel.kt:73`) is
  read in composition (`:209–211`, `animateOffsetAsState`), so every
  pointer move recomposes `PlayArea`. JFR attributes the drag allocations to
  `PlayArea` (`Trail` objects, `Modifier` chains, slot-table writes). The
  goo `Canvas` itself reads its animations in the draw phase, and it does
  not redraw while idle (M: 0 frames).
- **Audio.** One `ClickPlayer` creates 24 static `PERFORMANCE_MODE_LOW_LATENCY`
  tracks on first composition with sound on. They live until the App's
  composition is disposed, including while the app is in the background
  (`Feedback.kt:57–75`). In AOSP a static track that has played to its end
  leaves the mixer, so idle power should be ~0 (U). Fast-mixer slots are
  scarce.
- **Frame rate.** No frame-rate or refresh-rate request exists. None is
  needed while frames are 0. Live Bloom currently drives the panel at full
  rate.
- **Background work after leaving a screen.** Effects cancel on leaving.
  `saveBloom` deliberately finishes under `NonCancellable`. Nothing else
  outlives its screen. The repeated engine work that does exist is listed
  in §2 (engine reload on recreation, plan item 3).

### 3.3 Targets

| State | Target |
|---|---|
| Idle Home, puzzle and result screens | **0 frames/s, 0 recompositions, 0 timers** (met, M) |
| Live Bloom without input | **≤ 2 frames per tick**, ticks paced to ≥ 1 px of drain and capped at 250 ms: about 6 frames/s early, ≤ 16/s late. Dropping the second frame per tick would halve that (U) |
| Prefs writes during live Bloom | **0 between words** |
| Bloom while not `RESUMED` | **0 wakeups** |
| Drag | 0 recompositions per move (draw-phase only); < 5 KB allocated per move |
| Low HP | haptics bounded, e.g. 3 beats per low-HP episode |

### 3.4 Fixes (by gain ÷ code cost)

1. **Stop saving Bloom on ticks** (`BloomScreen.kt:90`, the `word == null`
   branch). Drain is a pure function of the saved run and its `Stamp`:
   `BloomSave.time` already re-advances it on load (`BloomScreen.kt:81`).
   Save only on words, stage clears, `ON_PAUSE` and death.
   - Within one boot, killing the app cannot dodge the drain, because the
     monotonic stamp is restored.
   - After a reboot, `time()` falls back to the wall-clock delta. The dodge
     window then grows from 125 ms to the time since the last save.
   - Gain (M in memory): 8 → 0 writes/s, and about 0.85 MB/s less
     background allocation. Disk: up to ~1.4 MB/s and ~8 fsyncs/s less (U).
   - Code: about 3 lines.
   - **The owner must rule first.** Oracle O3a in
     `MotionBloomTest.kt:58–64` advances 256 ms and then waits for a drain
     save. Neither this fix nor "save every 5 s" passes it.
   - The reload oracles (`F10PlayerTest`, `F21PlayerTest`) are probably
     neutral, because loading saves a fresh stamp (U: run the suite).
   - Combine with plan item 2 (§2): a separate small prefs file for Bloom.
2. **Snap the drain and pace the tick by pixels** (`BloomScreen.kt:202`,
   `:210`, `:121`). Keep the spring for gains and snap decreases. Set the
   delay to `clamp(1 px / drain rate, 125 ms, 1 s)`.
   - Gain (M for the snap): 62.5 → 16 busy frames/s, and main-thread
     allocation 5.8 → 2.5 KB/frame. Pacing by pixels should take it to
     ~2–8 frames/s (U).
   - Code: about 6 lines.
   - The snap alone is test-neutral: `MotionBloomTest.kt:66` expects the
     HUD to show the exact drained HP 3 frames after the save.
   - Pacing above ~250 ms breaks that oracle. The tick also clocks the
     low-HP beat (`run.at / 850`) and when game-over appears, so cap the
     pacing at 250 ms. That gives ~4–8 ticks/s.
   - **Owner check:** CONCEPT.md:131 says "The HP bar flows smoothly".
     1 px steps should read as smooth, but that is the owner's call. Gains
     keep their spring.
3. **Pause the tick loop when not `RESUMED`** (`BloomScreen.kt:119–123`).
   Wait on `lifecycle.currentStateFlow.first { it.isAtLeast(RESUMED) }`
   instead of delaying. Gain: 8 → 0 wakeups/s in the background (U).
   Code: about 2 lines.
4. **Bound the low-HP heartbeat** (`BloomScreen.kt:213`). Pulse every beat,
   but make the haptic fire only on the first 3 beats of each low-HP
   episode. Gain: U. Code: about 2 lines. **This needs an owner ruling:**
   CONCEPT.md:131–132 specifies "a soft heartbeat haptic" while HP is
   low.
5. **Move `finger` out of composition** (`Wheel.kt:73`, `:209–211`). Keep
   the tail in an `Animatable` that the pointer handler updates and only the
   Canvas reads. Gain: removes one recomposition per move (M). The
   measured ~48–60 KB/move also includes pointer dispatch, selection
   changes and draw, so the share this fix removes is U, and the
   JFR attribution rests on about ten samples. "< 5 KB" is a goal, not a
   measurement. Code: about 15 lines.
6. **Optional (U):**
   - Release the `AudioTrack`s on `ON_STOP`.
   - Request a low frame-rate category during HUD-only Bloom updates
     (Android 15 `View.setRequestedFrameRate`).
   - Do either only if a device trace shows a cost.

### 3.5 Verifying on a device (package `com.miklushov.wordwisp`)

- **Frames.**
  - Run `adb shell dumpsys gfxinfo com.miklushov.wordwisp reset`, wait
    10 s on the screen, then run `adb shell dumpsys gfxinfo
    com.miklushov.wordwisp`.
  - "Total frames rendered" should be 0 for idle Home and puzzle. For live
    Bloom it is now 600–1,200 per 10 s; the target is ≤ ~60 early and
    ≤ ~160 late.
  - Developer options → "Show refresh rate" shows whether the panel drops
    when the screen is static.
- **Wakeups, CPU and I/O.**
  - Capture 30 s with `adb shell perfetto -o
    /data/misc/perfetto-traces/s5.pftrace -t 30s sched freq idle gfx view
    am wm power disk`.
  - Count `Choreographer#doFrame` slices, main-thread wakeups and CPU
    frequency residency, and look for `fsync` or `f2fs` writes from the
    app's `QueuedWork` thread.
  - Read `write_bytes` before and after 60 s of Bloom with
    `adb shell run-as com.miklushov.wordwisp cat /proc/$(adb shell pidof
    com.miklushov.wordwisp)/io`. This needs a debuggable build, because
    another app's `/proc/<pid>/io` is not readable.
- **Battery and heat.**
  - Run `adb shell dumpsys batterystats --reset` and `adb shell dumpsys
    battery unplug`, then play Bloom for 15 min.
  - Read per-UID CPU time and wakeups with `adb shell dumpsys batterystats
    com.miklushov.wordwisp`, or load an `adb bugreport` into Battery
    Historian.
  - Before and after, record `adb shell dumpsys thermalservice` (skin
    temperature and throttling status).
  - Afterwards, run `adb shell dumpsys battery reset`.
- **Audio.** `adb shell dumpsys media.audio_flinger` should show
  `Standby: yes` on the output thread while no clip is playing.
