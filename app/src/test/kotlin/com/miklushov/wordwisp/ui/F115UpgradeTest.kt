package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Parcel
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.test.core.app.ApplicationProvider
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.BloomScore
import com.miklushov.wordwisp.DailyStats
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.GameResult
import com.miklushov.wordwisp.MainActivity
import com.miklushov.wordwisp.PROGRESS_PREFS
import com.miklushov.wordwisp.bloomPreferences
import com.miklushov.wordwisp.bootCount
import com.miklushov.wordwisp.wallTimeMillis
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.dailyDate
import com.miklushov.wordwisp.gameLanguage
import com.miklushov.wordwisp.level
import com.miklushov.wordwisp.readEngine
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.BloomRules
import com.miklushov.wordwisp.engine.GEN_VERSION
import com.miklushov.wordwisp.engine.CustomResult
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.ShareCode
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
import com.miklushov.wordwisp.launchDate
import java.time.Duration
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers
import org.robolectric.shadows.ShadowSystemClock

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class F115UpgradeTest {
    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = app.getSharedPreferences("f115-board", Context.MODE_PRIVATE)
    private val bloom = app.getSharedPreferences("f115-bloom", Context.MODE_PRIVATE)
    private val old = fixture("0.6.5-upgrade.json")
    private val daily = fixture("daily-bonus-0.6.5.json")
    private val languages = listOf("en", "ru")
    private val engines = languages.associateWith { lazy { app.assets.readEngine(it) } }
    private val now = Stamp(1796256000001, 0, null)

    @Test fun killedAfterEachDurableWriteThenStartedTwice() {
        for (boundary in 1..2) {
            prepare()
            var writes = 0
            val stop: (SharedPreferences.Editor) -> Boolean = { edit ->
                val committed = edit.commit()
                assertTrue(committed)
                if (++writes == boundary) throw ProcessStopped()
                committed
            }
            assertThrows(ProcessStopped::class.java) { start(intercept(prefs, stop), intercept(bloom, stop)) }
            assertEquals("reached write boundary", boundary, writes)
            assertEquals(boundary == 1, prefs.contains("ru:level:${endless("ru")}"))
            repeat(2) {
                start(prefs, bloom)
                verifyKept()
                verifyDropped()
            }
        }
    }

    @Test fun firstActivityRecreatedWithAnAndroidBundleDropsTheOldEndlessBoard() {
        val releasedPrefs = app.getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)
        val releasedBloom = app.bloomPreferences(releasedPrefs)
        val failures = mutableListOf<String>()
        for (language in languages) for (route in routes(language).dropLast(1)) {
            prepare(releasedPrefs, releasedBloom, language, route)
            val state = savedStateWithoutComposeRoute()
            assertFalse(state.isEmpty)
            Robolectric.buildActivity(MainActivity::class.java).create(state).use {
                val store = ProgressStore(releasedPrefs, language, releasedBloom)
                checkReadAndReplacement(store, language, route, failures)
                if (route.startsWith("custom:")) {
                    checkReadAndReplacement(store, language, routes(language).last(), failures)
                }
                verifyKept(releasedPrefs, releasedBloom, selected = language)
            }
        }
        assertTrue(failures.joinToString("; "), failures.isEmpty())
    }

    @Test
    @Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
    fun upgradeDiscardsRealComposeRoutesAndRecordsTheBloomScoreOnce() = runEmptyComposeUiTest {
        val board = app.getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)
        val scores = app.bloomPreferences(board)
        val failures = mutableListOf<String>()
        for (kind in savedRouteKinds) {
            val saved = captureCurrentRoute(kind, board, scores)
            val oldRoute = when (kind) {
                "daily" -> "daily:2"
                "endless" -> endless("ru")
                "custom" -> routes("ru")[2]
                "bloom" -> "bloom"
                else -> "home"
            }
            prepare(board, scores, "ru", oldRoute)
            val legacyStore = ProgressStore(board, "ru")
            val oldRun = checkNotNull(runBlocking { legacyStore.bloom() }).run
            val raw = JSONArray(checkNotNull(board.getString("ru:bloom-run", null)))
                .put(13, wallTimeMillis() - 600_000).put(16, JSONObject.NULL)
            assertTrue(board.edit().putString("ru:bloom-run", raw.toString()).commit())
            val expired = checkNotNull(runBlocking { legacyStore.bloom() })
            assertTrue("0.6.5 run expires while the app is down", expired.run.advance(expired.time(
                Stamp(wallTimeMillis(), SystemClock.elapsedRealtime(), app.bootCount()),
            )).ended != null)
            val store = ProgressStore(board, "ru", scores)
            fun scoreCount() = store.bloomScores().count { it.score == oldRun.score }
            saved.bundle.remove("generator")
            assertFalse("0.6.5 Bundle has no generator stamp", saved.bundle.containsKey("generator"))
            Robolectric.buildActivity(MainActivity::class.java).setup(saved.bundle).use {
                val screen = restoredScreen()
                if (screen != "home-screen") failures += "$kind restored $screen instead of Home"
                else {
                    f101Tap("archive")
                    awaitTag("archive-screen")
                }
                val recorded = scoreCount()
                if (recorded != 1) failures += "$kind first start recorded Bloom score ${oldRun.score} $recorded times"
            }
            Robolectric.buildActivity(MainActivity::class.java).setup().use {
                awaitTag("home-screen")
                val recorded = scoreCount()
                if (recorded != 1) failures += "$kind next start recorded Bloom score ${oldRun.score} $recorded times in total"
            }
        }
        assertTrue(failures.joinToString("; "), failures.isEmpty())
    }

    @Test
    @Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
    fun currentVersionRecreationKeepsTheRealComposeRouteAndSession() = runEmptyComposeUiTest {
        val board = app.getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)
        val scores = app.bloomPreferences(board)
        for (kind in savedRouteKinds) {
            val saved = captureCurrentRoute(kind, board, scores)
            val store = ProgressStore(board, "ru", scores)
            // Only the activity's saved state can select the route in this recreation.
            store.closeBoard()
            assertNull(store.activeRoute())
            Robolectric.buildActivity(MainActivity::class.java).setup(saved.bundle).use {
                assertEquals("$kind retained its route", saved.screen, restoredScreen())
                if (saved.level != null) {
                    val route = checkNotNull(saved.route)
                    assertEquals("$kind retained its board", saved.level, store.level(route))
                    assertEquals("$kind retained its progress", saved.progress, store.progress(route, saved.level))
                    assertEquals("$kind retained its elapsed time", saved.elapsed, store.elapsed(route))
                    assertEquals("$kind retained the displayed letters", saved.letters, displayedLetters())
                }
                if (saved.bloom != null) {
                    val restored = checkNotNull(runBlocking { store.bloom() }).run
                    assertEquals("Bloom retained its seed and board", saved.bloom.seed to saved.bloom.stage,
                        restored.seed to restored.stage)
                    assertEquals("Bloom retained its score and solved letters", saved.bloom.score to saved.bloom.solved,
                        restored.score to restored.solved)
                    assertNull("Bloom is still running", restored.ended)
                    assertEquals("Bloom retained the displayed letters", saved.letters, displayedLetters())
                    assertTrue("Live Bloom score was not banked", store.bloomScores().isEmpty())
                }
            }
        }
    }

    private val savedRouteKinds = listOf("daily", "endless", "custom", "bloom", "archive")

    private data class SavedRoute(
        val bundle: Bundle,
        val screen: String,
        val route: String?,
        val level: Level?,
        val progress: GameProgress?,
        val elapsed: Long,
        val letters: Map<String, String>,
        val bloom: BloomRun?,
    )

    private fun ComposeUiTest.captureCurrentRoute(
        kind: String, board: SharedPreferences, scores: SharedPreferences,
    ): SavedRoute {
        val day = dailyDate(2).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        if (wallTimeMillis() < day) assertTrue(SystemClock.setCurrentTimeMillis(day))
        assertEquals(dailyDate(2), java.time.Instant.ofEpochMilli(wallTimeMillis()).atZone(ZoneId.systemDefault()).toLocalDate())
        assertTrue(scores.edit().clear().commit())
        assertTrue(board.edit().clear().putString("game-language", "ru").putBoolean("tutorial-done", true)
            .putBoolean("sound", false).putBoolean("haptics", false).putLong("endless-salt", 104)
            .putInt("ru:index:MEDIUM", lastIndex("ru")).commit())
        val engine = engines.getValue("ru").value
        val store = ProgressStore(board, "ru", scores)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        controller.use {
            awaitTag("home-screen")
            when (kind) {
                "daily" -> f101Tap("daily")
                "endless" -> f101Tap("mode:endless")
                "custom" -> {
                    val oldCode = ShareCode.decode(old.getString("code"))
                    val code = ShareCode.encode(oldCode.cells, oldCode.seed, "ru")
                    f101Tap("custom")
                    awaitTag("code-input")
                    motionTag("code-input").performTextReplacement(code)
                    f101Tap("import")
                }
                "archive" -> f101Tap("archive")
                "bloom" -> {
                    val stamp = Stamp(wallTimeMillis(), SystemClock.elapsedRealtime(), app.bootCount())
                    val run = BloomRun.start(engine, 55, stamp.wall)
                    checkNotNull(runBlocking { store.saveBloom(BloomSave(run, stamp), false, null) })
                    f101Tap("mode:bloom")
                }
            }
            val screen = when (kind) {
                "archive" -> "archive-screen"
                "bloom" -> "stage"
                else -> "wheel"
            }
            awaitTag(screen)
            val route = store.activeRoute()
            if (kind != "archive") assertEquals("$kind fixture opened its route", kind, route?.substringBefore(':'))
            val level = route?.let(store::level)
            if (level != null) {
                assertTrue("Playable $kind starts without letters", displayedLetters().values.all(String::isEmpty))
                motionTrace(level.words.first().word)
                waitUntil("$kind saved its revealed letters", 10_000) {
                    store.progress(checkNotNull(route), level).revealed.isNotEmpty()
                }
                ShadowSystemClock.advanceBy(Duration.ofMillis(4_321))
            } else if (kind == "bloom") {
                val run = checkNotNull(runBlocking { store.bloom() }).run
                val word = run.stage.words.first().word
                motionTrace(word)
                waitUntil("Bloom saved a scored, partial stage", 10_000) {
                    val playing = checkNotNull(runBlocking { store.bloom() }).run
                    playing.score > 0 && playing.solved.isNotEmpty()
                }
            }
            if (kind in listOf("daily", "endless", "custom")) assertTrue("$kind reached a board", level != null)
            waitForIdle()
            val letters = if (kind == "archive") emptyMap() else displayedLetters()
            if (kind != "archive") assertTrue("$kind displayed some solved letters", letters.values.any(String::isNotEmpty))
            val bundle = Bundle()
            controller.pause().stop().saveInstanceState(bundle)
            assertFalse("Android saved the real $kind activity", bundle.isEmpty)
            val progress = level?.let { boardLevel -> store.progress(checkNotNull(route), boardLevel) }
            val elapsed = if (level == null) 0L else store.elapsed(checkNotNull(route))
            if (level != null) assertTrue("$kind saved elapsed play time: $elapsed", elapsed >= 4_321)
            val bloom = if (kind == "bloom") checkNotNull(runBlocking { store.bloom() }).run else null
            if (bloom != null) assertNull(bloom.ended)
            return SavedRoute(parcelled(bundle), screen, route, level, progress, elapsed, letters, bloom)
        }
    }

    private fun ComposeUiTest.awaitTag(tag: String) =
        waitUntil("visible $tag", 10_000) { motionTagExists(tag) }

    private fun ComposeUiTest.restoredScreen(): String {
        val tags = listOf("home-screen", "settings-screen", "archive-screen", "bloom-result", "stage", "wheel", "result")
        var screen = ""
        waitUntil("restored activity reached a screen", 10_000) {
            screen = tags.firstOrNull { motionTagExists(it) }.orEmpty()
            if (screen.isEmpty() && onAllNodes(hasText("Головоломка недоступна") or hasText("Puzzle unavailable"), useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()) screen = "puzzle unavailable"
            screen.isNotEmpty()
        }
        return screen
    }

    private fun ComposeUiTest.displayedLetters(): Map<String, String> =
        onAllNodes(SemanticsMatcher("grid cells") {
            it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("cell:") == true
        }, useUnmergedTree = true).fetchSemanticsNodes().associate {
            it.config[SemanticsProperties.TestTag] to
                it.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("") { label -> label.text }
        }

    private fun parcelled(bundle: Bundle): Bundle {
        val parcel = Parcel.obtain()
        return try {
            parcel.writeBundle(bundle)
            parcel.setDataPosition(0)
            checkNotNull(parcel.readBundle(MainActivity::class.java.classLoader))
        } finally {
            parcel.recycle()
        }
    }

    @Test
    @Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi", shadows = [F115StartupCommitFailure::class])
    fun failedUpgradeLaunchAndLanguageSwitchKeepOldRoutesClosed() = runEmptyComposeUiTest {
        val board = app.getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)
        val scores = app.bloomPreferences(board)
        val failures = mutableListOf<String>()
        val commitFailures = listOf(true to false, false to false, false to true)
        for (language in languages) for (kind in listOf("daily", "endless", "custom", "bloom")) {
            for ((failBloom, expiredAtLaunch) in commitFailures) for (hasState in listOf(false, true)) {
                if (expiredAtLaunch && kind != "bloom") continue
                val other = languages.single { it != language }
                val file = if (failBloom) "Bloom" else "board"
                val label = "$language/$kind/$file/savedState=$hasState" +
                    if (kind == "bloom") "/expired=$expiredAtLaunch" else ""
                fun route(code: String) = when (kind) {
                    "daily" -> "daily:2"
                    "endless" -> endless(code)
                    "custom" -> routes(code)[2]
                    else -> "bloom"
                }
                val state = if (hasState) savedStateWithoutComposeRoute() else null
                val day = dailyDate(2).atTime(8, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                if (wallTimeMillis() < day) assertTrue(SystemClock.setCurrentTimeMillis(day))
                prepare(board, scores, language, route(language))
                assertTrue(board.edit().putString("${prefix(other)}active-board", route(other))
                    .remove("ru:bloom-run").commit())
                val bloomStore = ProgressStore(scores, language)
                val legacySave = if (kind == "bloom") {
                    val packed = if (language == "ru") old.getJSONObject("prefs").getString("ru:bloom-run")
                        else RELEASE_EN_BLOOM
                    val savedWall = wallTimeMillis() - if (expiredAtLaunch) 360_000 else 0
                    val payload = JSONArray(packed).put(13, savedWall).put(16, JSONObject.NULL)
                    assertTrue(scores.edit().putString("${prefix(language)}bloom-run", payload.toString()).commit())
                    checkNotNull(runBlocking { bloomStore.bloom() })
                } else null
                val legacyRun = legacySave?.run
                val earnedScore = legacySave?.let { save ->
                    assertTrue("$label Bloom fixture has unrecorded earnings", save.run.score > 0 && save.run.ended == null)
                    val launch = Stamp(wallTimeMillis(), SystemClock.elapsedRealtime(), null)
                    assertEquals("$label fixture is expired at launch", expiredAtLaunch,
                        save.run.advance(save.time(launch)).ended != null)
                    val ended = checkNotNull(save.run.advance(save.run.at + 360_000).ended)
                    BloomScore(save.run.score, java.time.Instant.ofEpochMilli(ended)
                        .atZone(ZoneId.systemDefault()).toLocalDate().toString())
                }

                val activity = Robolectric.buildActivity(MainActivity::class.java)
                activity.use {
                    F115StartupCommitFailure.arm(if (failBloom) scores else board)
                    try {
                        if (state == null) activity.create() else activity.create(state)
                        assertEquals("$label first startup reached the injected commit", 1, F115StartupCommitFailure.hits)
                        assertFalse("$label upgrade edit rolled back", board.contains("generator"))
                        for (code in languages) {
                            assertEquals("$label retained raw old route for $code", route(code),
                                board.getString("${prefix(code)}active-board", null))
                        }
                    } finally {
                        F115StartupCommitFailure.target = null
                    }
                    if (legacyRun != null) {
                        val retained = runBlocking { bloomStore.bloom() }?.run
                        if (failBloom) {
                            assertEquals("$label failed Bloom commit retained the live run", legacyRun, retained)
                            assertEquals("$label failed Bloom commit banked no score", emptyList<BloomScore>(),
                                bloomStore.bloomScores())
                        } else {
                            assertNull("$label successful Bloom commit closed the old run", retained)
                            assertEquals("$label score history immediately after the failed board commit",
                                expectedBloomScores(language, earnedScore.takeIf { expiredAtLaunch }),
                                bloomStore.bloomScores())
                        }
                    }
                    activity.start().resume().visible()
                    fun returnHome() {
                        runOnUiThread { activity.get().onBackPressedDispatcher.onBackPressed() }
                        awaitTag("home-screen")
                    }
                    val first = restoredScreen()
                    if (first != "home-screen") {
                        failures += "$label first screen $first, expected Home"
                        returnHome()
                    }
                    if (legacyRun != null && failBloom) {
                        val store = ProgressStore(board, language, scores)
                        val retained = runBlocking { store.bloom() }?.run
                        if (retained?.seed == legacyRun.seed && retained.ended == null) {
                            f101Tap("mode:bloom")
                            awaitTag("stage")
                            val resumed = checkNotNull(runBlocking { store.bloom() }).run
                            if (resumed.seed != legacyRun.seed || resumed.score != legacyRun.score) {
                                failures += "$label explicit Bloom open lost the retained run"
                            }
                            returnHome()
                        } else failures += "$label old Bloom run unavailable for explicit reopening"
                    }
                    f101Tap("settings")
                    awaitTag("settings-screen")
                    f101Tap("setting:language")
                    waitUntil("$label switched to $other", 10_000) { board.gameLanguage(scores) == other }
                    waitForIdle()
                    val afterSwitch = restoredScreen()
                    if (afterSwitch !in listOf("home-screen", "settings-screen")) {
                        failures += "$label language switch opened $afterSwitch"
                    }
                }

                if (legacyRun != null && failBloom) ShadowSystemClock.advanceBy(Duration.ofMinutes(6))
                val expectedScore = earnedScore.takeIf { expiredAtLaunch || failBloom }
                repeat(if (expiredAtLaunch) 2 else 1) { attempt ->
                    val launch = if (attempt == 0) "retry" else "one more start"
                    Robolectric.buildActivity(MainActivity::class.java).setup().use {
                        val next = restoredScreen()
                        if (next != "home-screen") failures += "$label $launch screen $next, expected Home"
                        else {
                            f101Tap("archive")
                            awaitTag("archive-screen")
                        }
                        if (legacyRun != null) {
                            val store = ProgressStore(board, language, scores)
                            assertNull("$label $launch closed the former run", runBlocking { store.bloom() })
                            assertEquals("$label $launch Bloom scores",
                                expectedBloomScores(language, expectedScore), store.bloomScores())
                        }
                        try {
                            verifyKept(board, scores, other, additionalBloomScore = expectedScore?.let { language to it })
                        } catch (failure: AssertionError) {
                            failures += "$label $launch kept data: ${failure.message}"
                        }
                    }
                }
            }
        }
        assertTrue(failures.joinToString("; "), failures.isEmpty())
    }

    @Test fun solvedEndlessLevelCountsAsPassedExactlyOnceEvenAfterACommitRetry() {
        val failures = mutableListOf<String>()
        for (failBloom in listOf(true, false)) for (action in NextAction.entries) {
            prepare()
            val edit = prefs.edit()
            for (language in languages) {
                val route = endless(language)
                val level = releasedLevel(prefs, language, route)
                val prefix = prefix(language)
                edit.putString("${prefix}progress:$route", legacyProgress(level, solved = true))
                    .putString("${prefix}result:$route", "[84,0]").remove("${prefix}elapsed:$route")
            }
            assertTrue(edit.commit())
            for (language in languages) {
                val route = endless(language)
                val prefix = prefix(language)
                assertEquals(lastIndex(language), prefs.getInt("${prefix}index:MEDIUM", -1))
                assertEquals("[84,0]", prefs.getString("${prefix}result:$route", null))
                assertEquals(releasedLevel(prefs, language, route).words.flatMap(Placed::cells).toSet(),
                    GameProgress.decode(checkNotNull(prefs.getString("${prefix}progress:$route", null))).revealed)
            }
            failStartupCommit(failBloom)
            fun checkState(language: String, state: String, field: String, expected: Any?, actual: Any?) {
                if (expected != actual) {
                    val file = if (failBloom) "Bloom" else "board"
                    failures += "$language/$file/$action/$state $field expected $expected, got $actual"
                }
            }
            for (language in languages) {
                val store = ProgressStore(prefs, language, bloom)
                val engine = engines.getValue(language).value
                val next = lastIndex(language) + 1
                val key = "endless:MEDIUM:$next"
                val fresh = engine.endless(Tier.MEDIUM, next, 104)
                val offered = store.endlessIndex(Tier.MEDIUM)
                checkState(language, "failed start", "index", next, offered)
                checkState(language, "failed start", "solved count", next, store.endlessSolved(Tier.MEDIUM))
                if (action == NextAction.NOTHING) {
                    checkState(language, "failed start", "old board", null, store.level(endless(language))?.root)
                    continue
                }

                val shown = runBlocking { store.endless(engine, Tier.MEDIUM, offered) }
                val shownKey = "endless:MEDIUM:$offered"
                checkState(language, "open", "board", fresh.root, shown.root)
                checkState(language, "open", "new grid matches", true, shown == fresh)
                checkState(language, "open", "progress", GameProgress(emptySet()), store.progress(shownKey, shown))
                checkState(language, "open", "time", 0L, store.elapsed(shownKey))
                checkState(language, "open", "result", null, store.result(shownKey))

                // Exercise the next-level writes even when a broken index offered the old board.
                val level = if (offered == next) shown else runBlocking { store.endless(engine, Tier.MEDIUM, next) }
                store.rememberLevel(key, level, key)
                if (action == NextAction.HALF_PLAYED) {
                    val progress = GameProgress(level.words.first().cells().toSet())
                    assertTrue(progress.revealed.size < level.words.flatMap(Placed::cells).toSet().size)
                    store.saveProgress(key, progress, key, 4_321)
                    assertEquals(progress, store.progress(key, level))
                } else if (action == NextAction.FINISHED_AND_NEXT) {
                    val solved = GameProgress(level.words.flatMap(Placed::cells).toSet())
                    val result = checkNotNull(store.finish(key, null, dailyDate(2), solved, 9_000))
                    assertEquals(9L, result.seconds)
                    store.advance(Tier.MEDIUM, next, key)
                    val following = "endless:MEDIUM:${next + 1}"
                    val followingLevel = runBlocking { store.endless(engine, Tier.MEDIUM, next + 1) }
                    store.rememberLevel(following, followingLevel, following)
                }
            }
            repeat(2) { attempt ->
                start(prefs, bloom)
                for (language in languages) {
                    val store = ProgressStore(prefs, language, bloom)
                    val next = lastIndex(language) + 1
                    val expected = next + if (action == NextAction.FINISHED_AND_NEXT) 1 else 0
                    val state = if (attempt == 0) "retry" else "restart"
                    checkState(language, state, "index", expected, store.endlessIndex(Tier.MEDIUM))
                    checkState(language, state, "solved count", expected, store.endlessSolved(Tier.MEDIUM))
                    checkState(language, state, "old result", null, store.result(endless(language)))
                    if (action == NextAction.HALF_PLAYED) {
                        val key = "endless:MEDIUM:$next"
                        // Every launch clears unfinished games (CONCEPT); the board itself stays.
                        val level = store.level(key)
                        checkState(language, state, "progress after a launch", GameProgress(emptySet()),
                            level?.let { store.progress(key, it) })
                    }
                }
            }
        }
        assertTrue(failures.joinToString("; "), failures.isEmpty())
    }

    private enum class NextAction { NOTHING, OPENED, HALF_PLAYED, FINISHED_AND_NEXT }

    @Test
    @OptIn(ExperimentalTestApi::class)
    @Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
    fun bloomBonusStaysListedWhenItLaterGetsAGridSlot() = runAndroidComposeUiTest<ComponentActivity> {
        val engine = engines.getValue("en").value
        val startingStage = if (GEN_VERSION == 1) 2 else 3
        val (seed, bonus) = (0L until 1_000).asSequence().mapNotNull { seed ->
            var stage = engine.bloomStart(seed)
            repeat(startingStage - 1) { stage = engine.bloomNext(seed, stage) }
            val next = engine.bloomNext(seed, stage)
            val wheel = stage.wheel.groupingBy { it }.eachCount()
            val added = next.words.filter { it.word in next.added }
            val slot = added.firstOrNull { slot ->
                val word = slot.word
                val cells = slot.cells().toSet()
                word.length == 4 && word !in stage.used && engine.accepts(word) &&
                    word.groupingBy { it }.eachCount().all { (letter, count) -> count <= wheel.getOrDefault(letter, 0) } &&
                    added.any { other -> other.cells().any { it !in cells } }
            }
            slot?.let { seed to it.word }
        }.firstOrNull() ?: error("No playable stage-$startingStage bonus promotion in the first 1,000 seeds")
        var run = BloomRun.start(engine, seed, now.wall)
        repeat(startingStage - 1) {
            val stage = run.stage
            for (slot in stage.words) {
                if (run.stage != stage) break
                run = run.submit(engine, slot.word, now.wall).first
            }
            assertEquals(stage.stage + 1, run.stage.stage)
        }
        val stage = run.stage
        val listed = bonus.uppercase()
        val (accepted, event) = run.submit(engine, bonus, now.wall)
        assertEquals("shipped fixture accepts $listed as a bonus", Trace.Bonus, event.trace)
        assertTrue(event.points > 0 && bonus in accepted.found)
        assertTrue("same seed puts $listed on the next grid", bonus in engine.bloomNext(seed, stage).added)
        val board = app.getSharedPreferences("f115-bonus", Context.MODE_PRIVATE)
        assertTrue(board.edit().clear().putString("game-language", "en")
            .putBoolean("tutorial-done", true).commit())
        val store = ProgressStore(board)
        checkNotNull(runBlocking { store.saveBloom(BloomSave(run, now), false, null) })
        val cues = mutableListOf<Beat>()
        val clock = AtomicLong(now.wall)
        setContent {
            CompositionLocalProvider(LocalFeedback provides { beat, _ -> cues.add(beat) }) {
                App(engine, board, { launchDate }, clock::get, { now.mono }, { now.boot })
            }
        }
        motionTag("mode:bloom").performClick()
        waitUntil("Bloom wheel", 10_000) { motionTagExists("wheel") }
        motionTrace(bonus)
        waitUntil("the actual trace was saved", 10_000) {
            bonus in checkNotNull(runBlocking { store.bloom() }).run.found
        }
        waitUntil("the accepted bonus cue", 10_000) { runOnIdle { Beat.Bonus in cues } }
        assertEquals(1 to listOf(listed), readBloomBonus())
        for (slot in stage.words) {
            val checkpoint = checkNotNull(runBlocking { store.bloom() }).run
            if (checkpoint.stage != stage) break
            val index = stage.words.indexOf(slot)
            if (index in checkpoint.solved) continue
            motionTrace(slot.word)
            waitUntil("Bloom saves ${slot.word}", 10_000) {
                val saved = checkNotNull(runBlocking { store.bloom() }).run
                saved.stage != stage || index in saved.solved
            }
        }
        val next = checkNotNull(runBlocking { store.bloom() }).run
        assertEquals(stage.stage + 1, next.stage.stage)
        assertTrue("$listed is still recorded as found", bonus in next.found)
        val index = next.stage.words.indexOfFirst { it.word == bonus }
        assertTrue("$listed has an unsolved slot and another slot remains", index >= 0 &&
            index !in next.solved && next.stage.words.indices.count { it !in next.solved } > 1)
        val beforeSolve = readBloomBonus()
        val solveAt = clock.addAndGet(50_000)
        val drained = next.advance(solveAt)
        val expectedHp = drained.hp + BloomRules.restore(bonus.length, bonus = false, next.stage.stage)
        assertTrue("The grid restore is measurable below the cap", drained.hp > 0 && expectedHp < 1.0)
        motionTrace(bonus)
        waitUntil("$listed fills its grid slot", 10_000) {
            val saved = checkNotNull(runBlocking { store.bloom() }).run
            saved.stage == next.stage && index in saved.solved
        }
        val solved = checkNotNull(runBlocking { store.bloom() }).run
        assertEquals("$listed scores only once", next.score, solved.score)
        assertEquals("$listed restores grid HP", expectedHp, solved.hp, 1e-9)
        assertEquals("$listed adds no flow", drained.flow, solved.flow, 1e-9)
        assertEquals("$listed counts only once", next.words, solved.words)
        val afterSolve = readBloomBonus()
        assertTrue("$listed may move from bonuses to the solved grid: $afterSolve",
            afterSolve in listOf(1 to listOf(listed), 0 to emptyList()))
        assertEquals("$listed remains counted and listed until its slot is solved", 1 to listOf(listed), beforeSolve)
    }

    @OptIn(ExperimentalTestApi::class)
    private fun ComposeUiTest.readBloomBonus(): Pair<Int, List<String>> {
        waitForIdle()
        val button = motionTag("bonus words")
        val bounds = button.fetchSemanticsNode().boundsInRoot
        val badge = onAllNodes(SemanticsMatcher("count over the bonus button") { node ->
            bounds.contains(node.boundsInRoot.center) &&
                node.config.getOrNull(SemanticsProperties.Text)?.singleOrNull()?.text?.toIntOrNull() != null
        }, useUnmergedTree = true).fetchSemanticsNodes().single().config[SemanticsProperties.Text].single().text.toInt()
        button.performClick()
        waitForIdle()
        val listed = onAllNodes(hasTestTag("bonus-word"), useUnmergedTree = true)
            .fetchSemanticsNodes().map { it.config[SemanticsProperties.Text].single().text }
        onNodeWithText("Bonus words", useUnmergedTree = true).performTouchInput { click() }
        waitForIdle()
        return badge to listed
    }

    @Test fun failedBloomCommitCannotExposeReleasedEndlessBoard() = failedStart(true)
    @Test fun failedBoardCommitCannotExposeReleasedEndlessBoard() = failedStart(false)

    private fun failedStart(failBloom: Boolean) {
        prepare()
        failStartupCommit(failBloom)
        val failures = mutableListOf<String>()
        for (language in languages) {
            val store = ProgressStore(prefs, language, bloom)
            for (route in routes(language)) checkReadAndReplacement(store, language, route, failures)
        }
        verifyKept()
        repeat(2) {
            start(prefs, bloom)
            verifyKept()
            verifyDropped(allowNewBoards = true)
        }
        assertTrue(failures.joinToString("; "), failures.isEmpty())
    }

    private fun failStartupCommit(failBloom: Boolean) {
        var calls = 0
        val fail: (SharedPreferences.Editor) -> Boolean = { edit ->
            assertTrue(edit.commit())
            calls++
            // Android publishes the in-memory map even when the disk commit fails.
            false
        }
        if (failBloom) start(prefs, intercept(bloom, fail)) else start(intercept(prefs, fail), bloom)
        assertEquals("one startup commit failed", 1, calls)
    }

    private fun checkReadAndReplacement(
        store: ProgressStore, language: String, route: String, failures: MutableList<String>,
    ) {
        val engine = engines.getValue(language).value
        val legacy = releasedLevel(language, route)
        val fresh = when {
            route.startsWith("daily:") -> engine.daily(Tier.MEDIUM, 2)
            route.startsWith("endless:") -> engine.endless(Tier.MEDIUM, lastIndex(language), 104)
            else -> {
                val code = ShareCode.decode(route.substringAfter("custom:"))
                (engine.custom(code.cells, code.seed) as CustomResult.Filled).level
            }
        }
        val label = "$language $route"
        fun checkRead(expected: Level?) {
            val loaded = store.level(route)
            val progress = store.progress(route, fresh)
            val elapsed = store.elapsed(route)
            val result = store.result(route)
            val issues = buildList {
                if (loaded == legacy) add("opened released board ${legacy.root}")
                else if (loaded != expected) add("expected ${expected?.root}, read ${loaded?.root}")
                if (progress != GameProgress(fresh.reveal.toSet())) add("old progress")
                if (elapsed != 0L) add("old time $elapsed ms")
                if (result != null) add("old result ${result.seconds} s")
            }
            if (issues.isNotEmpty()) failures += "$label ${if (expected == null) "read" else "replacement"}: ${issues.joinToString()}"
        }
        checkRead(null)
        if (route.startsWith("endless:")) {
            val level = runBlocking { store.endless(engine, Tier.MEDIUM, lastIndex(language)) }
            if (level != fresh) failures += "$label generated ${level.root}, expected ${fresh.root}"
        } else store.rememberLevel(route, fresh)
        checkRead(fresh)
    }

    private fun prepare(
        board: SharedPreferences = prefs, scores: SharedPreferences = bloom,
        selected: String = "ru", active: String = "bloom",
    ) {
        assertTrue(scores.edit().clear().commit())
        val editor = board.edit().clear().putString("game-language", selected)
            .putString("${prefix(selected)}active-board", active).putLong("endless-salt", 104)
            .putBoolean("tapMode", true).putBoolean("sound", false).putBoolean("haptics", false).putString("theme", "dark")
            .putString("ru:bloom-run", old.getJSONObject("prefs").getString("ru:bloom-run"))
            .putString("ru:bloom-top", old.getJSONObject("prefs").getString("ru:bloom-top"))
            .putString("bloom-top", "[[321,\"2026-12-02\"]]")
            .putString("ru:result:daily:0", "[12,1]").putString("ru:result:daily:1", "[13,2]")
        for (language in languages) {
            val prefix = prefix(language)
            Tier.entries.zip(indices(language)).forEach { (tier, index) -> editor.putInt("${prefix}index:${tier.name}", index) }
            for ((index, route) in routes(language).withIndex()) {
                val packed = releasedBoard(language, route)
                val solved = index == 3
                editor.putString("${prefix}level:$route", packed.toString())
                    .putString("${prefix}progress:$route", legacyProgress(packed.level(), solved))
                if (solved) editor.putString("${prefix}result:$route", "[84,0]")
                else editor.putLong("${prefix}elapsed:$route", 3_000)
            }
        }
        for ((language, prefix) in listOf("en" to "", "ru" to "ru:")) {
            val result = daily.getJSONObject(language).getJSONObject("accepted")
            val day = result.getInt("day")
            editor.putString("${prefix}progress:daily:$day",
                JSONObject().put("revealed", result.getJSONArray("revealed")).put("hinted", JSONArray())
                    .put("bonus", JSONArray(listOf(result.getString("shown"))))
                    .put("hidden", JSONArray(listOf(result.getString("word"))))
                    .put("date", dailyDate(day).toString()).put("dailyEligible", true).toString())
            editor.putString("${prefix}result:daily:$day", "[83,1]")
            editor.putStringSet("${prefix}daily:played", setOf(day.toString(), (day + 1).toString()))
            editor.putStringSet("${prefix}daily:completed", setOf(day.toString()))
            editor.putStringSet("${prefix}daily:clean", setOf(day.toString()))
        }
        assertTrue(editor.commit())
        for (language in languages) for ((index, route) in routes(language).withIndex()) {
            val prefix = prefix(language)
            val packed = JSONArray(checkNotNull(board.getString("${prefix}level:$route", null)))
            assertEquals(9, packed.length())
            assertEquals(releasedLevel(language, route), packed.level())
            val progress = GameProgress.decode(checkNotNull(board.getString("${prefix}progress:$route", null)))
            assertTrue("$language $route must have old letters", progress.revealed.isNotEmpty())
            assertEquals(if (index == 3) 0L else 3_000L, board.getLong("${prefix}elapsed:$route", 0))
            assertEquals(if (index == 3) "[84,0]" else null, board.getString("${prefix}result:$route", null))
        }
        val run = checkNotNull(runBlocking { ProgressStore(board, "ru").bloom() })
        assertNull(run.run.ended)
        assertTrue(run.run.score > 0)
        verifyKept(board, scores, selected, beforeStart = true)
    }

    private fun prefix(language: String) = if (language == "ru") "ru:" else ""
    private fun indices(language: String) = if (language == "ru") listOf(3, 7, 11, 17) else listOf(5, 6, 7, 8)
    private fun lastIndex(language: String) = indices(language)[Tier.MEDIUM.ordinal]
    private fun endless(language: String) = "endless:MEDIUM:${lastIndex(language)}"

    private fun routes(language: String): List<String> {
        val code = old.getString(if (language == "ru") "code" else "englishCode")
        val decoded = ShareCode.decode(code)
        val used = ShareCode.encode(decoded.copy(seed = decoded.seed + 1))
        return listOf("daily:2", endless(language), "custom:$code", "custom:$used")
    }

    private fun releasedLevel(language: String, route: String) = releasedBoard(language, route).level()

    private fun releasedLevel(board: SharedPreferences, language: String, route: String) =
        JSONArray(checkNotNull(board.getString("${prefix(language)}level:$route", null))).level()

    private fun releasedBoard(language: String, route: String): JSONArray {
        val position = routes(language).indexOf(route)
        if (position == 0) return daily.getJSONObject(language).getJSONObject("unfinished").getJSONArray("level")
        val russian = old.getJSONObject("prefs")
        if (language == "ru" && position in 1..2) return JSONArray(russian.getString("ru:level:$route"))
        // These four snapshots come from the 040f378 engine at salt 104 or the released Custom code's seed.
        return JSONArray(when {
            language == "ru" -> """["HARD","пртсо","спорт",[["сорт",1,0,0],["пост",0,1,1]],[],[],3.2250000000000005,0,17310]"""
            position == 1 -> """["MEDIUM","verlec","clever",[["clever",2,0,0],["ever",0,4,1],["lever",0,1,0],["eve",0,2,1],["lee",2,1,1],["rev",4,0,0]],[34],[],6.0,0,240459]"""
            position == 2 -> """["HARD","pstea","paste",[["past",1,0,0],["tape",0,1,1]],[],[],3.0250000000000004,0,24404]"""
            else -> """["HARD","psaet","paste",[["east",1,0,0],["past",0,1,1]],[],[],2.6000000000000005,0,24404]"""
        })
    }

    private fun legacyProgress(level: Level, solved: Boolean): String {
        val cells = if (solved) level.words.flatMap(Placed::cells).toSet()
            else level.reveal.toSet() + level.words.first().cells()
        return JSONObject().put("revealed", JSONArray(cells.map { it.r * 16 + it.c }))
            .put("hinted", JSONArray()).put("bonus", JSONArray()).put("hidden", JSONArray())
            .put("dailyEligible", false).toString()
    }

    private fun verifyKept(
        board: SharedPreferences = prefs, scoresFile: SharedPreferences = bloom, selected: String = "ru",
        beforeStart: Boolean = false, additionalBloomScore: Pair<String, BloomScore>? = null,
    ) {
        assertEquals(selected, board.gameLanguage(scoresFile))
        for (language in languages) {
            val store = ProgressStore(board, language, scoresFile)
            val scores = if (beforeStart) ProgressStore(board, language).bloomScores() else store.bloomScores()
            val result = daily.getJSONObject(language).getJSONObject("accepted")
            val day = result.getInt("day")
            assertEquals(GameSettings(tapMode = true, sound = false, haptics = false, theme = "dark"), store.settings())
            assertEquals(indices(language), Tier.entries.map(store::endlessIndex))
            assertEquals(1, store.streak(dailyDate(day)))
            assertEquals(setOf(day, day + 1) to mapOf(day to true), store.dailyActivity(day..day + 1))
            val expectedTimes = if (language == "ru") listOf(12L, 13L, 83L) else listOf(83L)
            val (stats, times) = store.history(dailyDate(day))
            assertEquals(DailyStats(2, expectedTimes.size, 1, 1), stats)
            assertEquals(expectedTimes, times.sorted())
            assertEquals(GameResult(83, 1), store.result("daily:$day"))
            val level = engines.getValue(language).value.daily(Tier.MEDIUM, day)
            val progress = store.progress("daily:$day", level)
            assertEquals(level.words.flatMap(Placed::cells).toSet(), progress.revealed)
            assertEquals(listOf(result.getString("shown"), result.getString("word")), progress.bonus)
            val additional = additionalBloomScore?.takeIf { it.first == language }?.second
            assertEquals(expectedBloomScores(language, additional), scores)
        }
    }

    private fun expectedBloomScores(language: String, earned: BloomScore? = null) =
        (listOf(BloomScore(if (language == "ru") 275 else 321, "2026-12-02")) + listOfNotNull(earned))
            .sortedByDescending(BloomScore::score)

    private fun verifyDropped(allowNewBoards: Boolean = false) {
        for (language in languages) {
            val store = ProgressStore(prefs, language, bloom)
            assertNull(store.activeRoute())
            for (route in routes(language)) {
                val level = store.level(route)
                if (!allowNewBoards) assertNull("$language $route", level)
                else assertFalse("$language $route kept the old board", level == releasedLevel(language, route))
                assertEquals(0L, store.elapsed(route))
                assertNull(store.result(route))
            }
            assertNull(runBlocking { store.bloom() })
        }
    }

    private fun fixture(name: String) =
        JSONObject(checkNotNull(javaClass.getResourceAsStream("/d1/$name")).bufferedReader().use { it.readText() })

    private fun start(board: SharedPreferences, scores: SharedPreferences) =
        ProgressStore.closeSession(board, scores, board.gameLanguage(scores)) { now }

    private fun intercept(prefs: SharedPreferences, commit: (SharedPreferences.Editor) -> Boolean) =
        object : SharedPreferences by prefs {
            override fun edit(): SharedPreferences.Editor {
                val editor = prefs.edit()
                return object : SharedPreferences.Editor by editor {
                    override fun commit(): Boolean = commit(editor)
                }
            }
        }

    private class ProcessStopped : RuntimeException()

    private companion object {
        // Seed 104 after tracing THIS in the 0.6.5 English engine.
        const val RELEASE_EN_BLOOM =
            """[104,[1,"START","hist",[["this",0,0,0],["its",-1,0,1],["hit",-1,2,1]],["this","its","hit"],[],["hist"],["this","its","hit"],75,1],1796256000000,1,0.105,1796256000000,25,["this"],[0],1,"this",0.105,null,1796256000000,0,[],null,false]"""
    }
}

@Implements(className = "android.app.SharedPreferencesImpl\$EditorImpl", isInAndroidSdk = false)
class F115StartupCommitFailure {
    @RealObject private lateinit var editor: SharedPreferences.Editor

    @Implementation
    protected fun commit(): Boolean {
        val committed = Shadow.directlyOn<Boolean>(editor, EDITOR, "commit")
        if (ReflectionHelpers.getField<SharedPreferences>(editor, "this\$0") !== target) return committed
        check(committed) { "Commit fixture must publish the in-memory edit before returning false" }
        target = null
        hits++
        return false
    }

    companion object {
        private const val EDITOR = "android.app.SharedPreferencesImpl\$EditorImpl"
        @Volatile var target: SharedPreferences? = null
        var hits: Int = 0
            private set

        fun arm(file: SharedPreferences) {
            hits = 0
            target = file
        }
    }
}
