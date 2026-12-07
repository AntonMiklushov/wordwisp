package com.miklushov.wordwisp.ui

import com.miklushov.wordwisp.engine.Tier
import android.content.Context
import android.os.SystemClock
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
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class W27SessionGuardTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Test fun coldCleanupDiscardsLiveBloomWithoutRecordingIt() =
        checkColdBloom(expired = false, alreadyRecorded = false)

    @Test fun coldCleanupRecordsAnExpiredCheckpointMissingFromHistory() =
        checkColdBloom(expired = true, alreadyRecorded = false)

    @Test fun coldCleanupDoesNotDuplicateAnEndedConfirmationInHistory() =
        checkColdBloom(expired = true, alreadyRecorded = true)

    private fun checkColdBloom(expired: Boolean, alreadyRecorded: Boolean) {
        val prefs = app.getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)
        val bloom = app.getSharedPreferences("wordwisp-bloom", Context.MODE_PRIVATE)
        val store = ProgressStore(prefs, "en", bloom)
        val wall = launchDate.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        check(SystemClock.setCurrentTimeMillis(wall))
        check(prefs.edit().putString(LANGUAGE_KEY, "en").putBoolean("sound", false).commit())
        val at = if (expired) wall - 160_000 else wall
        val active = BloomRun.start(app.assets.readEngine("en"), 63L, at).copy(score = 180)
        val run = if (alreadyRecorded) active.advance(wall) else active
        runBlocking {
            checkNotNull(store.saveBloom(BloomSave(run, Stamp(at, 0, null)), alreadyRecorded, null))
        }
        if (alreadyRecorded) {
            check(bloom.edit().putString("bloom-confirmed", bloom.getString("bloom-run", null)).commit())
        }

        val expected = if (expired) listOf(BloomScore(180, launchDate.toString())) else emptyList()
        repeat(2) {
            Robolectric.buildActivity(MainActivity::class.java).create().use {
                assertEquals("History at return from onCreate, including on a second launch", expected, store.bloomScores())
                assertFalse(bloom.contains("bloom-confirmed"))
                val remaining = bloom.getString("bloom-run", null)
                if (remaining != null) assertFalse("Any surviving snapshot has ended", JSONArray(remaining).isNull(12))
                if (!expired) assertFalse("Still-running snapshot was discarded", bloom.contains("bloom-run"))
            }
        }
    }

    @Test fun theMenuStateStaysWithTheBoardWhileItsControlsAreHidden() = runAndroidComposeUiTest<ComponentActivity> {
        val level = app.assets.readEngine("en").daily(Tier.MEDIUM, 1)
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
            waitUntil("The first Home action plays sound", timeoutMillis = 5_000) {
                F55AudioTrackShadow.plays.isNotEmpty()
            }
        }
    }
}
