package com.miklushov.wordwisp.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.launchDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F27PlayerTest {
    @Test fun bloomingSetByCrossingCanResume() = runAndroidComposeUiTest<ComponentActivity> {
        val host = requireNotNull(activity)
        val engine = host.motionEngine()
        var run = BloomRun.start(engine, 11L, 0)
        while (run.stage.stage < 22) {
            check(run.ended == null) { "Bloom ended before the crossing fixture at stage 22" }
            val word = run.stage.words[run.stage.words.indices.first { it !in run.solved }].word
            run = run.submit(engine, word, run.at + 1_000).first
        }
        run = run.submit(engine, "sir", run.at + 1_000).first
        val before = run
        run = run.submit(engine, "tie", run.at + 1_000).first
        assertEquals(setOf("set", "tie"), run.found - before.found)
        val store = ProgressStore(host.getSharedPreferences("f27-crossing", Context.MODE_PRIVATE))
        val save = BloomSave(run, Stamp(run.at, run.at, 1))
        runBlocking {
            assertEquals(save, store.saveBloom(save, false, null))
            assertEquals("A run with a word filled by crossings must resume after reopening",
                run, store.bloom()?.run)
        }
    }

    @Test fun oldHpSegmentDoesNotFlashWhenNewHpIsGained() = runAndroidComposeUiTest<ComponentActivity> {
        val host = requireNotNull(activity)
        runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
        val prefs = host.getSharedPreferences("f27-bloom", Context.MODE_PRIVATE)
        assertTrue(prefs.edit().clear().putString(LANGUAGE_KEY, "en").commit())
        val engine = host.motionEngine()
        val seed = (1_780_000_000_000L..1_780_000_000_050L).first { engine.bloomStart(it).words.size == 2 }
        val word = engine.bloomStart(seed).words.first().word
        setContent { App(engine, prefs, today = { launchDate }, now = { seed }, monotonic = { seed }, bootCount = { 1 }) }
        motionTag("mode:bloom").performClick()
        waitUntil("Bloom is playable", 5_000) { motionTagExists("wheel") }
        waitForIdle()

        val before = oldSegmentColor()
        submit(word)
        val label = onNodeWithText("+${10 * (word.length - 1)}%", useUnmergedTree = true)
        waitUntil("the first word's HP gain appears", 5_000) { label.isDisplayed() }
        mainClock.advanceTimeByFrame()
        assertEquals("BLOOM.md calls for flashing only the gained segment, so the preexisting 25% pixel stays the same",
            before, oldSegmentColor())
    }

    private fun ComposeUiTest.oldSegmentColor() = motionTag("hp").captureToImage().toPixelMap().let {
        it[it.width / 4, it.height / 2]
    }

    private fun ComposeUiTest.hp() =
        motionTag("hp").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current

    private fun ComposeUiTest.submit(word: String) {
        motionTrace(word, release = false)
        mainClock.autoAdvance = false
        motionTag("wheel").performTouchInput { up() }
        waitUntil("HP gain is durably confirmed", 5_000) {
            runOnUiThread { mainClock.scheduler.runCurrent() }
            mainClock.advanceTimeByFrame()
            hp() > .5f
        }
    }
}
