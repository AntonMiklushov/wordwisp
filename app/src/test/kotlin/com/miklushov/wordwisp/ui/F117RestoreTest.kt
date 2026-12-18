package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Parcel
import android.os.SystemClock
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.test.core.app.ApplicationProvider
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.MainActivity
import com.miklushov.wordwisp.PROGRESS_PREFS
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.bloomPreferences
import com.miklushov.wordwisp.dailyDate
import com.miklushov.wordwisp.readEngine
import com.miklushov.wordwisp.wallTimeMillis
import com.miklushov.wordwisp.engine.Cell
import com.miklushov.wordwisp.engine.CustomResult
import com.miklushov.wordwisp.engine.ShareCode
import java.io.File
import java.time.ZoneId
import com.miklushov.wordwisp.engine.GEN_VERSION
import java.time.Duration
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi", shadows = [F115StartupCommitFailure::class])
class F117RestoreTest {
    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val board = app.getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)
    private val scores = app.bloomPreferences(board)

    private fun prefix(language: String) = if (language == "en") "" else "ru:"
    private fun index(language: String) = if (language == "en") 6 else 7
    private fun endless(language: String) = "endless:MEDIUM:${index(language)}"
    private fun oldWheel(language: String) = if (language == "en") "verlec" else "зеднаб"

    private val released = JSONObject(checkNotNull(javaClass.getResourceAsStream("/d1/0.6.5-upgrade.json"))
        .bufferedReader().use { it.readText() }).getJSONObject("prefs")
    private fun oldLevel(language: String) = if (language == "ru") released.getString("ru:level:${endless(language)}")
        else """["MEDIUM","verlec","clever",[["clever",2,0,0],["ever",0,4,1],["lever",0,1,0],["eve",0,2,1],["lee",2,1,1],["rev",4,0,0]],[34],[],6.0,0,240459]"""

    private fun seed(language: String) {
        assertTrue(scores.edit().clear()
            .putString("bloom-top", """[[9999,"2026-12-01"]]""")
            .putString("ru:bloom-top", """[[9998,"2026-12-01"]]""").commit())
        val edit = board.edit().clear().putBoolean("yo", false).putString("game-language", language).putBoolean("tutorial-done", true)
            .putBoolean("sound", false).putBoolean("haptics", false).putString("theme", "dark")
            .putLong("endless-salt", 104)
        for (code in listOf("en", "ru")) {
            val p = prefix(code)
            edit.putInt("${p}index:MEDIUM", index(code)).putString("${p}active-board", endless(code))
                .putString("${p}level:${endless(code)}", oldLevel(code))
                .putStringSet("${p}daily:played", setOf("0", "1"))
                .putStringSet("${p}daily:completed", setOf("0", "1"))
                .putStringSet("${p}daily:clean", setOf("0", "1"))
                .putString("${p}result:daily:1", "[13,2]")
        }
        assertTrue(edit.commit())
    }

    private fun assertKept(language: String, board: SharedPreferences = this.board, scores: SharedPreferences = this.scores) {
        assertEquals(language, board.getString("game-language", null))
        assertEquals("dark", board.getString("theme", null))
        assertFalse(board.getBoolean("sound", true))
        assertEquals(104L, board.getLong("endless-salt", 0))
        for ((code, score) in listOf("en" to 9999, "ru" to 9998)) {
            val p = prefix(code)
            assertEquals(index(code), board.getInt("${p}index:MEDIUM", 0))
            assertEquals("[13,2]", board.getString("${p}result:daily:1", null))
            for (key in listOf("played", "completed", "clean"))
                assertEquals(setOf("0", "1"), board.getStringSet("${p}daily:$key", emptySet()))
            assertEquals(listOf(score), ProgressStore(board, code, scores).bloomScores().map { it.score })
        }
    }

    private fun ComposeUiTest.waitForTag(tag: String) = waitUntil("visible $tag", 10_000) { motionTagExists(tag) }

    private fun ActivityController<MainActivity>.save(parcelled: Boolean): Bundle {
        val bundle = Bundle()
        pause().stop().saveInstanceState(bundle)
        assertFalse("fixture produced Android instance state", bundle.isEmpty)
        if (!parcelled) return bundle
        val parcel = Parcel.obtain()
        return try {
            parcel.writeBundle(bundle)
            parcel.setDataPosition(0)
            checkNotNull(parcel.readBundle(MainActivity::class.java.classLoader))
        } finally {
            parcel.recycle()
        }
    }

    private fun failedStart(activity: ActivityController<MainActivity>, failBoard: Boolean) {
        F115StartupCommitFailure.arm(if (failBoard) board else scores)
        try {
            activity.setup()
            assertEquals("fixture failed the targeted commit", 1, F115StartupCommitFailure.hits)
            assertFalse("generator write is rolled back", board.contains("generator"))
        } finally {
            F115StartupCommitFailure.target = null
        }
    }

    @Test fun newlyPlayedEndlessSurvivesRecreationAfterEitherFirstCommitFails() = runEmptyComposeUiTest {
        val failures = mutableListOf<String>()
        for (language in listOf("en", "ru")) for (failBoard in listOf(false, true)) for (parcelled in listOf(false, true)) {
            seed(language)
            val route = endless(language)
            val label = "$language boardFailure=$failBoard parcelled=$parcelled"
            val store = ProgressStore(board, language, scores)
            val activity = Robolectric.buildActivity(MainActivity::class.java)
            val saved = activity.use {
                failedStart(activity, failBoard)
                waitForTag("home-screen")
                f101Tap("mode:endless")
                waitForTag("wheel")
                val level = checkNotNull(store.level(route))
                assertNotEquals("old wheel was discarded", oldWheel(language), level.wheel)
                motionTrace(level.words.first().word)
                waitUntil("fixture saved letters", 10_000) { store.progress(route, level).revealed.isNotEmpty() }
                ShadowSystemClock.advanceBy(Duration.ofMillis(4321))
                activity.save(parcelled)
            }
            val level = checkNotNull(store.level(route))
            val before = store.progress(route, level)
            val elapsed = store.elapsed(route)
            assertTrue("$label fixture played a new board", before.revealed.isNotEmpty() && elapsed >= 4321)
            assertFalse(board.contains("generator"))
            Robolectric.buildActivity(MainActivity::class.java).setup(saved).use {
                waitUntil("restored task shows Home or the wheel", 10_000) {
                    motionTagExists("home-screen") || motionTagExists("wheel")
                }
                val actualLetters = store.progress(route, level).revealed
                val actualTime = store.elapsed(route)
                if (!motionTagExists("wheel") || level != store.level(route) ||
                    before.revealed != actualLetters || actualTime != elapsed) {
                    failures += "$label wheel=${motionTagExists("wheel")} letters ${before.revealed.size}->${actualLetters.size} time $elapsed->$actualTime"
                }
            }
            Robolectric.buildActivity(MainActivity::class.java).setup().use {
                waitForTag("home-screen")
                assertEquals(GEN_VERSION, board.getInt("generator", 0))
                assertKept(language)
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun newlyPlayedBloomSurvivesRecreationAfterEitherFirstCommitFails() = runEmptyComposeUiTest {
        val failures = mutableListOf<String>()
        for (language in listOf("en", "ru")) for (failBoard in listOf(false, true)) for (parcelled in listOf(false, true)) {
            seed(language)
            val label = "$language boardFailure=$failBoard parcelled=$parcelled"
            val store = ProgressStore(board, language, scores)
            val activity = Robolectric.buildActivity(MainActivity::class.java)
            val saved = activity.use {
                failedStart(activity, failBoard)
                waitForTag("home-screen")
                assertNull("fixture starts without a Bloom run", runBlocking { store.bloom() })
                f101Tap("mode:bloom")
                waitForTag("stage")
                val run = checkNotNull(runBlocking { store.bloom() }).run
                motionTrace(run.stage.words.first().word)
                waitUntil("fixture scores in the new run", 10_000) {
                    (runBlocking { store.bloom() }?.run?.score ?: 0) > 0
                }
                activity.save(parcelled)
            }
            val before = checkNotNull(runBlocking { store.bloom() }).run
            assertNull(before.ended)
            assertTrue(before.score > 0 && before.solved.isNotEmpty())
            assertFalse(board.contains("generator"))
            Robolectric.buildActivity(MainActivity::class.java).setup(saved).use {
                waitUntil("restored task shows Home or Bloom", 10_000) {
                    motionTagExists("home-screen") || motionTagExists("stage")
                }
                val actual = runBlocking { store.bloom() }?.run
                if (!motionTagExists("stage") || actual == null || actual.seed != before.seed || actual.stage != before.stage ||
                    actual.solved != before.solved || actual.ended != null) {
                    failures += "$label live Bloom seed ${before.seed}->${actual?.seed} score ${before.score}->${actual?.score}"
                }
            }
            Robolectric.buildActivity(MainActivity::class.java).setup().use {
                waitForTag("home-screen")
                assertNull(runBlocking { store.bloom() })
                assertEquals(GEN_VERSION, board.getInt("generator", 0))
                assertKept(language)
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun freshInstallStartsWithLanguageAndTutorial() = runEmptyComposeUiTest {
        // A preset yo=false would skip the Ё question, so a fresh install must store nothing first.
        assertTrue(board.edit().clear().commit())
        assertTrue(scores.edit().clear().commit())
        val question = "Буква Ё"
        Robolectric.buildActivity(MainActivity::class.java).setup().use {
            waitForTag("language-picker")
            f101Tap("lang:ru")
            waitUntil("Ё question", 10_000) { onAllNodesWithText(question, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            assertFalse(board.contains("yo"))
            onNodeWithText("С буквой Ё", useUnmergedTree = true).performClick()
            waitForTag("tutorial-screen")
            f101Tap("tutorial-close")
            waitForTag("home-screen")
        }
        assertTrue(board.getBoolean("yo", false))
        Robolectric.buildActivity(MainActivity::class.java).setup().use {
            waitForTag("home-screen")
            assertTrue(onAllNodesWithText(question, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
            assertEquals("ru", board.getString("game-language", null))
            assertTrue(board.getBoolean("tutorial-done", false))
            assertTrue(board.getBoolean("yo", false))
        }
    }

    @Test fun transferredPreferenceFilesRetainPlayerDataAndDiscardOldBoards() {
        seed("ru")
        val directory = File(app.applicationInfo.dataDir, "shared_prefs")
        fun transfer(from: String, to: String): SharedPreferences {
            File(directory, "$from.xml").copyTo(File(directory, "$to.xml"), overwrite = true)
            return app.getSharedPreferences(to, Context.MODE_PRIVATE)
        }
        val importedBoard = transfer(PROGRESS_PREFS, "f117-transferred-board")
        val importedBloom = transfer("wordwisp-bloom", "f117-transferred-bloom")
        assertEquals(board.all, importedBoard.all)
        assertEquals(scores.all, importedBloom.all)
        ProgressStore.closeSession(importedBoard, importedBloom, "ru") { Stamp(1796256000000L, 0, null) }
        assertKept("ru", importedBoard, importedBloom)
        for (code in listOf("en", "ru")) {
            val store = ProgressStore(importedBoard, code, importedBloom)
            assertNull(store.activeRoute())
            assertNull(store.level(endless(code)))
        }
    }

    @Test fun newlyPlayedDailyAndCustomSurviveRecreationAfterEitherFirstCommitFails() = runEmptyComposeUiTest {
        val wall = dailyDate(2).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        if (wallTimeMillis() < wall) assertTrue(SystemClock.setCurrentTimeMillis(wall))
        val failures = mutableListOf<String>()
        for (language in listOf("en", "ru")) {
            val engine = app.assets.readEngine(language)
            val shape = (0..4).map { Cell(0, it) }.toSet() + listOf(Cell(1, 2), Cell(2, 2))
            val customSeed = (0..30).first { engine.custom(shape, it) is CustomResult.Filled }
            val code = ShareCode.encode(shape, customSeed, language)
            for (failBoard in listOf(false, true)) for (custom in listOf(false, true)) {
                seed(language)
                val route = if (custom) "custom:$code" else dailyKey(0, Tier.MEDIUM)
                val label = "$language boardFailure=$failBoard ${route.substringBefore(':')}"
                val store = ProgressStore(board, language, scores)
                val activity = Robolectric.buildActivity(MainActivity::class.java)
                val saved = activity.use {
                    failedStart(activity, failBoard)
                    waitForTag("home-screen")
                    if (custom) {
                        f101Tap("custom")
                        waitForTag("code-input")
                        motionTag("code-input").performTextReplacement(code)
                        f101Tap("import")
                    } else {
                        f101Tap("archive")
                        waitForTag("archive-screen")
                        f101Tap("archive:1")
                    }
                    waitForTag("wheel")
                    val level = checkNotNull(store.level(route))
                    assertTrue("$label has enough words for partial progress", level.words.size > 1)
                    motionTrace(level.words.first().word)
                    waitUntil("fixture saved letters", 10_000) { store.progress(route, level).revealed.isNotEmpty() }
                    ShadowSystemClock.advanceBy(Duration.ofMillis(4321))
                    activity.save(parcelled = true)
                }
                val level = checkNotNull(store.level(route))
                val before = store.progress(route, level)
                val elapsed = store.elapsed(route)
                assertTrue("$label fixture played a new board", before.revealed.isNotEmpty() && elapsed >= 4321)
                assertNull("$label fixture remains unfinished", store.result(route))
                assertFalse(board.contains("generator"))
                Robolectric.buildActivity(MainActivity::class.java).setup(saved).use {
                    waitUntil("restored task shows Home or the wheel", 10_000) {
                        motionTagExists("home-screen") || motionTagExists("wheel")
                    }
                    val letters = store.progress(route, level).revealed
                    val actualTime = store.elapsed(route)
                    if (!motionTagExists("wheel") || level != store.level(route) ||
                        letters != before.revealed || actualTime != elapsed) {
                        failures += "$label wheel=${motionTagExists("wheel")} letters ${before.revealed.size}->${letters.size} time $elapsed->$actualTime"
                    }
                }
                Robolectric.buildActivity(MainActivity::class.java).setup().use {
                    waitForTag("home-screen")
                    assertKept(language)
                }
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Suppress("DEPRECATION")
    private fun generatorPaths(state: Bundle, parent: String = ""): List<String> =
        state.keySet().flatMap { key ->
            val path = "$parent/$key"
            val child = state.get(key) as? Bundle
            val nested = child?.let { generatorPaths(it, path) }.orEmpty()
            if (key == "generator") listOf(path) + nested else nested
        }

    @Test fun earlierTaskBundleCannotBypassUpgradeAfterAnotherTaskStartedFirst() = runEmptyComposeUiTest {
        seed("en")
        val store = ProgressStore(board, "en", scores)
        val saved = Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            waitForTag("home-screen")
            f101Tap("mode:bloom")
            waitForTag("stage")
            // The released activity saves the same unversioned Compose route.
            assertTrue(board.edit().remove("generator").commit())
            controller.save(parcelled = true)
        }
        assertFalse(board.contains("generator"))
        assertNotNull(runBlocking { store.bloom() })
        Robolectric.buildActivity(MainActivity::class.java).setup().use {
            waitForTag("home-screen")
            assertEquals(GEN_VERSION, board.getInt("generator", 0))
            assertNull("first task dropped the old Bloom run", runBlocking { store.bloom() })
        }
        val stampPaths = generatorPaths(saved)
        if (stampPaths.isNotEmpty()) {
            assertEquals("the activity owns the top-level Bundle stamp", listOf("/generator"), stampPaths)
            assertEquals(GEN_VERSION, saved.getInt("generator"))
        }
        saved.remove("generator")
        assertTrue("legacy Bundle contains no generator stamp", generatorPaths(saved).isEmpty())
        Robolectric.buildActivity(MainActivity::class.java).setup(saved).use {
            waitUntil("restored task shows Home or Bloom", 10_000) {
                motionTagExists("home-screen") || motionTagExists("stage")
            }
            assertEquals("old task must also open Home", "home", if (motionTagExists("stage")) "bloom" else "home")
        }
    }
}
