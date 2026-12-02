package com.miklushov.wordwisp.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.test.core.app.ActivityScenario
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.BloomScore
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.MainActivity
import com.miklushov.wordwisp.PROGRESS_PREFS
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class W27SessionGuardTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Test fun coldCleanupDiscardsTheRunIfRecordingFails() = runBlocking {
        val prefs = app.getSharedPreferences("w27-progress", Context.MODE_PRIVATE)
        val bloom = app.getSharedPreferences("w27-bloom", Context.MODE_PRIVATE)
        val store = ProgressStore(prefs, "en", bloom)
        val engine = app.assets.readEngine("en")
        val stamp = Stamp(100L, 0L, 1)
        checkNotNull(store.saveBloom(BloomSave(BloomRun.start(engine, 60L, stamp.wall), stamp), false, null))

        ProgressStore.closeSession(prefs, bloom, "en") { error("Failed to record abandoned run") }.await()

        assertNull("The broken snapshot cannot fail another launch", store.bloom())
    }

    @Test fun coldCleanupRecordsAnEndedConfirmationMissingFromHistory() = recoverConfirmation(alreadyRecorded = false)

    @Test fun coldCleanupDoesNotDuplicateAnEndedConfirmationInHistory() = recoverConfirmation(alreadyRecorded = true)

    private fun recoverConfirmation(alreadyRecorded: Boolean) = runBlocking {
        val prefs = app.getSharedPreferences("w27-progress", Context.MODE_PRIVATE)
        val bloom = app.getSharedPreferences("w27-bloom", Context.MODE_PRIVATE)
        val store = ProgressStore(prefs, "en", bloom)
        val engine = app.assets.readEngine("en")
        val wall = launchDate.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val active = BloomSave(BloomRun.start(engine, 63L, wall).copy(score = 180), Stamp(wall, 0L, 1))
        checkNotNull(store.saveBloom(active, false, null))
        val ended = active.copy(run = active.run.copy(hp = 0.0, ended = wall))
        val interrupted = IllegalStateException("Interrupted after the confirmation commit")
        val failure = runCatching { store.saveBloom(ended, true) { throw interrupted } }.exceptionOrNull()
        assertEquals(interrupted.message, failure?.message)
        assertEquals(wall, store.bloom()?.run?.ended)
        if (alreadyRecorded) {
            check(bloom.edit().putString("bloom-top", """[[180,"$launchDate"]]""").commit())
        }

        repeat(2) {
            ProgressStore.closeSession(prefs, bloom, "en") { error("The run already ended") }.await()
            assertEquals(listOf(BloomScore(180, launchDate.toString())), store.bloomScores())
            assertFalse(bloom.contains("bloom-confirmed"))
            assertFalse(bloom.contains("bloom-run"))
        }
    }

    @Test fun theMenuStateStaysWithTheBoardWhileItsControlsAreHidden() = runAndroidComposeUiTest<ComponentActivity> {
        val level = app.assets.readEngine("en").daily(1)
        val progress = mutableStateOf(GameProgress(level.reveal.toSet()))
        val showControls = mutableStateOf(true)
        setContent {
            PlayGame(level, Modifier, progress, onHome = if (showControls.value) ({}) else null) { _, _, _ -> }
        }

        onNodeWithTag("game-menu").performClick()
        onNodeWithTag("menu-continue").assertExists()
        runOnIdle { showControls.value = false }
        onNodeWithTag("game-menu").assertDoesNotExist()
        onNodeWithTag("menu-continue").assertDoesNotExist()
        runOnIdle { showControls.value = true }
        onNodeWithTag("menu-continue").assertExists("The existing board should retain its open menu")
    }

    @Test
    @Config(shadows = [F55AudioTrackShadow::class])
    fun theFirstHomeActionAfterColdStartPlaysSound() = runEmptyComposeUiTest {
        app.getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE).edit().putString(LANGUAGE_KEY, "en")
            .putBoolean("tutorial-done", true).putBoolean("sound", true).commit()
        F55AudioTrackShadow.plays.clear()

        ActivityScenario.launch(MainActivity::class.java).use {
            waitUntilAtLeastOneExists(hasTestTag("home-screen"), timeoutMillis = 10_000)
            onNodeWithTag("daily", useUnmergedTree = true).performClick()
            runOnIdle { assertTrue("The first Home action requests sound", F55AudioTrackShadow.plays.isNotEmpty()) }
        }
    }
}
