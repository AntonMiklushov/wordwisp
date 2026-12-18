package com.miklushov.wordwisp.ui

import android.content.Context
import android.os.Bundle
import android.os.Parcel
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.test.core.app.ApplicationProvider
import com.miklushov.wordwisp.*
import java.time.Duration
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/**
 * D1.10.1: a state saved by this version is a recreation, also after a failed first-start commit.
 * Failure "none" is the control that proves the fixture.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class F118UpgradeTest {
    private val app = ApplicationProvider.getApplicationContext<Context>()

    @Test
    @Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi", shadows = [F115StartupCommitFailure::class])
    fun recreationAfterFailedFirstStartKeepsTheNewGame() = runEmptyComposeUiTest {
        val board = app.getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)
        val scores = app.bloomPreferences(board)
        val failures = mutableListOf<String>()
        for (language in listOf("en", "ru")) for (failure in listOf("none", "board", "bloom"))
            for (mode in listOf("endless", "daily", "bloom")) {
                val label = "$language/$mode/failed commit=$failure"
                val p = if (language == "en") "" else "ru:"
                assertTrue(scores.edit().clear().putString("${p}bloom-top", """[[321,"2026-12-02"]]""").commit())
                assertTrue(board.edit().clear().putBoolean("yo", false).putString("game-language", language).putBoolean("tutorial-done", true)
                    .putBoolean("sound", false).putBoolean("haptics", false).putLong("endless-salt", 118)
                    .putInt("${p}index:MEDIUM", 5).putString("${p}result:daily:0", "[12,1]").commit())
                val store = ProgressStore(board, language, scores)
                var bundle = Bundle()
                var screen = ""
                var route = ""
                var letters = emptyMap<String, String>()
                var elapsed = 0L
                var seed: Long? = null
                var score = 0
                val first = Robolectric.buildActivity(MainActivity::class.java)
                first.use {
                    if (failure != "none") F115StartupCommitFailure.arm(if (failure == "board") board else scores)
                    first.setup()
                    F115StartupCommitFailure.target = null
                    if (failure != "none") assertEquals("$label commit failed", 1, F115StartupCommitFailure.hits)
                    assertEquals("$label stored number", failure == "none", board.contains("generator"))
                    await("home-screen")
                    f101Tap(if (mode == "daily") "daily" else "mode:$mode")
                    screen = if (mode == "bloom") "stage" else "wheel"
                    await(screen)
                    route = checkNotNull(board.getString("${p}active-board", null))
                    if (mode == "bloom") {
                        val run = checkNotNull(runBlocking { store.bloom() }).run
                        motionTrace(run.stage.words.first().word)
                        waitUntil("$label scored", 10_000) { checkNotNull(runBlocking { store.bloom() }).run.score > 0 }
                    } else {
                        val level = checkNotNull(store.level(route))
                        motionTrace(level.words.first().word)
                        waitUntil("$label letters saved", 10_000) { store.progress(route, level).revealed.isNotEmpty() }
                        ShadowSystemClock.advanceBy(Duration.ofMillis(4_321))
                    }
                    waitForIdle()
                    letters = cells()
                    assertTrue("$label fixture shows letters", letters.values.any(String::isNotEmpty))
                    first.pause().stop().saveInstanceState(bundle)
                    if (mode == "bloom") checkNotNull(runBlocking { store.bloom() }).run.let { seed = it.seed; score = it.score }
                    else elapsed = store.elapsed(route)
                    first.destroy()
                }
                val parcel = Parcel.obtain()
                parcel.writeBundle(bundle)
                parcel.setDataPosition(0)
                bundle = checkNotNull(parcel.readBundle(MainActivity::class.java.classLoader))
                parcel.recycle()
                Robolectric.buildActivity(MainActivity::class.java).setup(bundle).use {
                    var now = ""
                    waitUntil("$label restored", 10_000) {
                        now = listOf("home-screen", "bloom-result", "stage", "wheel", "result")
                            .firstOrNull { motionTagExists(it) }.orEmpty()
                        now.isNotEmpty()
                    }
                    waitForIdle()
                    val lost = mutableListOf<String>()
                    if (now != screen) lost += "screen $now instead of $screen"
                    else if (cells() != letters) lost += "letters changed"
                    if (mode == "bloom") {
                        val run = runBlocking { store.bloom() }?.run
                        if (run?.seed != seed || run?.score != score) lost += "run score $score -> ${run?.score}"
                    } else {
                        val level = store.level(route)
                        if (level == null || store.progress(route, level).revealed.isEmpty()) lost += "saved letters gone"
                        if (store.elapsed(route) != elapsed) lost += "time $elapsed -> ${store.elapsed(route)}"
                    }
                    if (lost.isNotEmpty()) failures += "$label: ${lost.joinToString()}"
                }
                Robolectric.buildActivity(MainActivity::class.java).setup().use {
                    await("home-screen")
                    assertEquals("$label index kept", 5, store.endlessIndex(com.miklushov.wordwisp.engine.Tier.MEDIUM))
                    assertTrue("$label result kept", board.contains("${p}result:daily:0"))
                    assertTrue("$label score kept", store.bloomScores().any { it.score == 321 })
                    assertFalse("$label board reopened", motionTagExists("wheel"))
                }
            }
        println("F118 recreation failures: ${failures.size}\n" + failures.joinToString("\n"))
        assertTrue(failures.joinToString("; "), failures.isEmpty())
    }

    private fun ComposeUiTest.await(tag: String) = waitUntil("visible $tag", 10_000) { motionTagExists(tag) }

    private fun ComposeUiTest.cells() = onAllNodes(SemanticsMatcher("grid cells") {
        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("cell:") == true
    }, useUnmergedTree = true).fetchSemanticsNodes().associate {
        it.config[SemanticsProperties.TestTag] to
            it.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("") { label -> label.text }
    }
}
