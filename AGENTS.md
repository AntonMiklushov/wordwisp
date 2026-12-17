# Wordwisp project rules

Wordwisp is a free, open-source (GPL-3.0), offline Android word game.
Read `docs/CONCEPT.md` before changing behavior.

## Code

- Minimal and compact. Prefer the fewest mechanisms that meet the
  requirement. One code path shared by all game modes beats parallel
  pipelines. Delete what is unused.
- Code, comments, docs, and commit messages are in English.
- `:engine` is pure Kotlin/JVM with no Android imports. Game logic lives
  there and is covered by JVM tests.
- Determinism: a level is fully determined by (generator version,
  dictionary version, mode, seed). Use the in-repo PRNG, never
  `java.util.Random`, hash-map iteration order, or wall-clock budgets.
- FOSS dependencies only. No network code; the app has no `INTERNET`
  permission.
- Every transition and every player action has motion, sound and haptic
  feedback: at least a short, simple animation (screen changes, presses,
  found and bonus words, wins, stage changes). Nothing appears, disappears
  or counts silently in a single frame. Motion is finite and short.
- Controls sit where the player's thumbs rest. Screen actions (Next, Home,
  Play again, Share, Play) are pinned in the bottom part of the screen,
  within one-handed thumb reach, never right under the title. Page content
  (settings, archive, stats, text) starts under the title and fills the
  page in a balanced layout; never pile a whole page into a heap at the
  bottom.
- Pages look like Home: settings and collections are pastel tiles of equal
  size with code-drawn icons, not plain lists or uneven chips. Labels never
  break inside a word.
- All visual and audio assets are generated in code. No bitmaps, no audio
  files. The only bundled asset besides data is the Golos Text font.

## Build

- The checkout lives on a `noexec` CIFS mount: run the wrapper as
  `sh ./gradlew ...`.
- Toolchain: `JAVA_HOME=/home/admin/toolchain/jdk-17`,
  `ANDROID_HOME=/home/admin/toolchain/android-sdk`.
- Check: `sh ./gradlew --no-daemon assembleDebug :engine:test :tools:run`; release gates add `:engine:slowTest` (long sweeps, `@Category(Slow::class)`).
  App tests run per store flavor: `:app:testFdroidDebugUnitTest :app:testPlayDebugUnitTest`.
  On a fresh clone, run `python3 -B design/russian/fetch.py` once first
  (it downloads the Russian sources that `:tools:run` needs).
