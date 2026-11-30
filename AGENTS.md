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
- Controls sit where the player's thumbs rest. Buttons (Next, Home, Play
  again, Share, page actions) go in the bottom part of the screen, within
  one-handed thumb reach. Titles and read-only content go above them. A
  screen with only a few buttons stacks them at the bottom, never right
  under the title.
- All visual and audio assets are generated in code. No bitmaps, no audio
  files. The only bundled asset besides data is the Lexend font.

## Build

- The checkout lives on a `noexec` CIFS mount: run the wrapper as
  `sh ./gradlew ...`.
- Toolchain: `JAVA_HOME=/home/admin/toolchain/jdk-17`,
  `ANDROID_HOME=/home/admin/toolchain/android-sdk`.
- Check: `sh ./gradlew --no-daemon assembleDebug :engine:test :tools:run`.
  On a fresh clone, run `python3 -B design/russian/fetch.py` once first
  (it downloads the Russian sources that `:tools:run` needs).
