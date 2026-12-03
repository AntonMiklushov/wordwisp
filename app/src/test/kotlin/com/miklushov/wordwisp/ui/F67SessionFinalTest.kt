package com.miklushov.wordwisp.ui

import android.content.Context
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.test.core.app.ActivityScenario
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.MainActivity
import com.miklushov.wordwisp.PROGRESS_PREFS
import com.miklushov.wordwisp.level
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class F67SessionFinalTest {
    @Test fun acceptedDailyRestartSurvivesRecreationDuringTheSheetExit() = runEmptyComposeUiTest {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)
        prefs.edit().putString(LANGUAGE_KEY, "en").putBoolean("tutorial-done", true)
            .putBoolean("sound", false).putBoolean("haptics", false).apply()
        fun tap(tag: String) {
            waitUntilAtLeastOneExists(hasTestTag(tag), timeoutMillis = 5000)
            onNodeWithTag(tag, useUnmergedTree = true).performClick()
        }
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            tap("daily")
            waitUntilAtLeastOneExists(hasTestTag("wheel"), timeoutMillis = 5000)
            // Dailies have no hints, so the fixture is a traced word.
            val level = JSONArray(prefs.getString(prefs.all.keys.single { it.startsWith("level:") }, null)).level()
            val word = level.words.first { !level.reveal.containsAll(it.cells()) }
            motionTrace(word.word)
            val key = prefs.all.keys.single { it.startsWith("progress:") }
            val before = GameProgress.decode(checkNotNull(prefs.getString(key, null)))
            assertTrue("The fixture must contain a found word", before.revealed.containsAll(word.cells()))
            tap("game-menu")
            waitUntilAtLeastOneExists(hasTestTag("menu-restart"), timeoutMillis = 5000)
            waitForIdle()
            mainClock.autoAdvance = false
            try {
                tap("menu-restart")
                mainClock.advanceTimeBy(48)
                onNodeWithTag("menu-restart", useUnmergedTree = true).assertExists()
                activity.recreate()
            } finally {
                mainClock.autoAdvance = true
            }
            waitUntilAtLeastOneExists(hasTestTag("wheel"), timeoutMillis = 5000)
            val after = prefs.getString(key, null)?.let(GameProgress::decode)
            assertEquals("A selected Start over must clear found words across recreation",
                level.reveal.toSet(), after?.revealed ?: level.reveal.toSet())
        }
    }
}
