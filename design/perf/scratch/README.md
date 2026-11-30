# S5 perf scratch (not shipped)

Harnesses ran in an isolated copy (engine/src/test of a copy of the tree at
3030d9c + working-tree changes), JDK 17 HotSpot on a Ryzen 7 7800X3D.
- `S5Bench.kt`: load, Endless (200 levels/tier), Daily, classify, Custom (golden shapes), Bloom v1 (50 seeds x 40 stages).
- `S5Cold.kt`: first calls in a fresh JVM; run with default JIT, `-XX:TieredStopAtLevel=1`, `-Xint`.
- `S5Cold2.kt`: 5 fresh JVMs per case: Engine + first levels, load split, and the cold replay of Bloom seed 176 stage 5.
- `S5BloomFit.kt`: least-squares ms = a*tried + b*ops on 7,800 warm shipped stages; replays the worst stage.
- `S5Budget.kt`: needs `S5Trace` (ops at the last `best` update) added to the copy's `search()`.
- `S5Synth.kt`: `synthesize()` copied verbatim from `app/.../ui/Feedback.kt`.
- `nearDuplicate-guard.diff`: the one exact change tried; Golden*, BloomRunTest, InvariantsTest pass;
  RussianTest r2GridAnswersAreCommonFoldedNounLemmas fails with and without it (pre-existing).
- `results.txt`: raw outputs; `jfr-top.txt`: JFR execution-sample summaries (`jfrtop.py`).
Gradle: `-Ds5.which=... -Ds5.jvm="..."` forwarded by a `tasks.test` block added to the copy's engine/build.gradle.kts.

Heat and battery follow-up (base a178b42):
- `S5FramesTest.kt` (app, Robolectric): counts busy frames, recompositions, `bloom-run` writes and JVM
  allocations per 16 ms test-clock frame for idle Home, idle puzzle, drag, and live Bloom. It also has a
  test-injection baseline drag.
- `S5SizesTest.kt` (app, Robolectric): prefs size after a year of Dailies, and Bloom save size and time by stage.
- `alloc.py`: aggregates JFR `jdk.ObjectAllocationSample` events in Wheel or drag stacks.
- `hp-snap.diff`: the copy-only patch behind the "snapped drain" row (16 busy frames/s).
- `S5Cold2.kt` now takes `-Ds5.seed` (144 = the v2 worst stage).
- The app tests need a `tasks.withType<Test>` block in the copy's app/build.gradle.kts that forwards `-Ds5.jvm`.
