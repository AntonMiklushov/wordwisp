package com.miklushov.wordwisp.ui

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.test.core.app.ActivityScenario
import com.miklushov.wordwisp.ENDLESS_SALT_KEY
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.MainActivity
import com.miklushov.wordwisp.PROGRESS_PREFS
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F105HintTest {
    @Test fun aTapJustOutsideTheGridCanPickAnEdgeCell() =
        f101Window(F101Window(320, 640, 1f, "en")) {
            val level = Level(Tier.MEDIUM, "stareon", "stareon",
                listOf(Placed("stare", 2, 0, 0), Placed("era", 2, 4, 1), Placed("arose", 4, 4, 0)),
                emptyList(), emptyList(), 0.0, 0, 0)
            val progress = mutableStateOf(GameProgress(emptySet()))
            setContent {
                PlayGame(level, Modifier.fillMaxSize(), progress) { _, _, respond -> respond(Trace.None) }
            }
            f101Tap("hint")
            val cell = motionTag("cell:2:0").assertHasClickAction().fetchSemanticsNode().boundsInRoot
            val grid = motionTag("grid").fetchSemanticsNode().boundsInRoot
            val point = Offset(cell.left - cell.width / 4, cell.center.y)
            assertTrue("Fixture must offer a small edge cell and a point outside the grid",
                cell.width < 48 && point.x < grid.left)
            val root = onRoot()
            val origin = root.fetchSemanticsNode().boundsInRoot.topLeft
            root.performTouchInput { click(point - origin) }
            assertEquals("A tap a quarter-cell outside the board must open the nearest edge cell",
                setOf(level.words.first().cells().first()), runOnIdle { progress.value.hinted })
        }

    @Test
    @Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
    fun activityRecreationKeepsPickingOnTheRestoredEndlessBoard() = runEmptyComposeUiTest {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)
        check(prefs.edit().clear().putString(LANGUAGE_KEY, "en").putLong(ENDLESS_SALT_KEY, 1L)
            .putBoolean("sound", false).putBoolean("haptics", false).commit())
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            f101OpenEndless(Tier.EASY)
            waitUntilAtLeastOneExists(hasTestTag("grid"), 5_000)
            f101RevealHint()
            val letters = f101Letters()
            f101Tap("hint")
            val choices = choices()
            assertTrue(choices.isNotEmpty())
            runOnIdle { ProgressStore(prefs).saveDifficulty(Tier.EXPERT) }
            scenario.recreate()
            waitUntilAtLeastOneExists(hasTestTag("grid"), 5_000)
            assertEquals("Recreating the activity must retain the Easy board under an Expert preference",
                "endless:EASY:0", ProgressStore(prefs).activeRoute())
            assertEquals("Recreating the activity must retain letters already opened", letters, f101Letters())
            assertEquals("Recreating the activity must retain which cells can be picked", choices, choices())
        }
    }

    @Test fun gameMenuKeepsPickingOnContinueAndClearsItOnRestartAndHome() = f101Window { prefs ->
        f101App(prefs)
        f101OpenEndless(Tier.EASY)
        waitUntilAtLeastOneExists(hasTestTag("grid"), 5_000)
        val before = f101Letters()
        f101Tap("hint")
        val choices = choices()
        assertTrue(choices.isNotEmpty())
        f101Tap("game-menu")
        f101Tap("menu-continue")
        assertEquals(choices, choices())
        f101Tap("game-menu")
        f101Tap("menu-restart")
        assertEquals(before, f101Letters())
        assertTrue(choices().isEmpty())
        f101Tap("hint")
        f101Tap("game-menu")
        f101Tap("menu-home")
        f101Tap("mode:endless")
        waitUntilAtLeastOneExists(hasTestTag("grid"), 5_000)
        assertEquals(before, f101Letters())
        assertTrue(choices().isEmpty())
        assertTrue(ProgressStore(prefs).activeRoute()?.startsWith("endless:EASY:") == true)
    }

    @Test fun tracingTheLastWordCancelsPickingAndShowsTheResult() = f101Window { prefs ->
        f101App(prefs)
        f101OpenEndless(Tier.EASY)
        waitUntilAtLeastOneExists(hasTestTag("grid"), 5_000)
        val route = "endless:EASY:0"
        val store = ProgressStore(prefs)
        val lastWord = motionSolveAllButLast(checkNotNull(store.level(route)))
        f101Tap("hint")
        assertTrue(choices().isNotEmpty())
        motionTrace(lastWord, release = false)
        assertTrue("Tracing the last word must dismiss picking before the word is submitted", choices().isEmpty())
        motionTag("wheel").performTouchInput { up() }
        waitUntilAtLeastOneExists(hasTestTag("result"), 5_000)
        assertTrue("The board must clear with no hint used", store.progress(route, checkNotNull(store.level(route)))
            .hinted.isEmpty())
    }

    private fun ComposeUiTest.choices() = f101Cells().filter { hasClickAction().matches(it) }
        .map { it.config[SemanticsProperties.TestTag] }.toSet()
}
