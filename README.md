# Wordwisp

Wordwisp is a free, offline Android word game: trace letters on a wheel to fill
a generated crossword. It is licensed under GPL-3.0 and has no network access.

Modes: Daily (one shared puzzle per day and difficulty, with one hint per puzzle, stats and an archive),
Endless (Easy, Medium, Hard, Expert), Bloom (a timed survival run that grows
the grid) and Custom grid (draw a shape, share it as a code). Levels come from
a deterministic generator in `:engine`; `:tools` builds the word data. The
design is in `docs/CONCEPT.md` and `design/generator/FINAL.md`.

To build, use JDK 17 and an Android SDK with platform 37.1 and Build-Tools 37.0.0.
Set `JAVA_HOME` and `ANDROID_HOME` to their installation directories on an
executable filesystem. Running the wrapper through `sh` works when the checkout
is on a `noexec` mount.

```sh
export JAVA_HOME=/home/admin/toolchain/jdk-17
export ANDROID_HOME=/home/admin/toolchain/android-sdk
sh ./gradlew --no-daemon assembleDebug :engine:test :tools:run :tools:test :app:testFdroidDebugUnitTest :app:testPlayDebugUnitTest
```

The debug APKs are generated in `app/build/outputs/apk/fdroid/debug/` and
`app/build/outputs/apk/play/debug/`. On a fresh clone,
run `python3 -B design/russian/fetch.py` once before `:tools:run`; it downloads
the Russian sources (see `design/russian/README.md`).

## Releasing

Set `versionName` and `versionCode` in `app/build.gradle.kts`. The version code
is a release counter. Start at 5 for 0.5.0 and increment it for every release.
Add the matching changelog to both Fastlane locale folders.

Configure `wordwisp.storeFile`, `wordwisp.passwordFile` and `wordwisp.keyAlias`
in your user Gradle properties. Use absolute paths outside the checkout for
the keystore and the single-line password file. The key and keystore share
that password. Builds with all three properties unset produce an unsigned APK.

There are two store flavors. The properties above sign `fdroid` (F-Droid and
GitHub). The `play` bundle (`:app:bundlePlayRelease`) is signed only with the
separate upload key in `wordwisp.upload.storeFile`, `.passwordFile` and
`.keyAlias`; otherwise it is unsigned.

Build from a clean release commit with the SDK and JDK configured as above
and apksigcopier on your PATH. [apksigcopier](https://github.com/obfusk/apksigcopier)

```sh
version=0.5.0
sh ./gradlew --no-daemon :app:assembleFdroidRelease
apk="app/build/outputs/apk/fdroid/release/wordwisp-$version.apk"
cp app/build/outputs/apk/fdroid/release/app-fdroid-release.apk "$apk"
sh tools/repro-check.sh "$apk"
git tag -a "v$version" -m "Wordwisp $version"
git push origin "v$version"
gh release create "v$version" "$apk" --verify-tag --title "Wordwisp $version"
```

The reproducibility check builds the tracked source twice with signing
properties empty and compares both APKs byte for byte. It uses the Gradle
cache populated by the signed build and makes fresh copies under
`/home/admin/toolchain/tmp/` (override with `WORDWISP_REPRO_TMPDIR`).
It then copies the upstream signature to a rebuild, compares it byte for
byte with the signed APK, and verifies the certificate using `apksigner`.
See [the submission draft](design/fdroid/).

## Credits

[Lexend variable font](https://github.com/google/fonts/blob/beda156f5a2abc96ec52442f60bb1ab4d122e38d/ofl/lexend/Lexend%5Bwght%5D.ttf)
from Google Fonts, commit `beda156f5a2abc96ec52442f60bb1ab4d122e38d`,
SHA-256 `3add53e641fbc81da64da4bb254285e2831b52b029527bc0714e2b9610832ee6`.
Licensed under the [SIL Open Font License 1.1](LICENSES/OFL-1.1-Lexend.txt).

English word-data credits are in [tools/data](tools/data/README.md).
The Russian lexicon uses OpenCorpora, Google Books Russian 1-grams, and
LDNOOBW. Answer selection also uses Russian Wiktionary via Kaikki, Hermit
Dave’s FrequencyWords Russian counts, and OpenRussian’s noun export
(all CC BY-SA 4.0). The adapted Russian word data is CC BY-SA 4.0.
[Russian sources and build instructions](design/russian/README.md).
AndroidX, Kotlin and kotlinx.coroutines are under the
[Apache License 2.0](LICENSES/Apache-2.0.txt). The app shows all notices under
Settings > Licences.
