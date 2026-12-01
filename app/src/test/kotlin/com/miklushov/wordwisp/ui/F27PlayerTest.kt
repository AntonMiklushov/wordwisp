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
import com.miklushov.wordwisp.engine.BloomKind
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.BloomStage
import com.miklushov.wordwisp.engine.Placed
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
        // LORD finishes LED through crossings, while OLIVE keeps the stage open.
        val words = listOf(
            Placed("evil", 1, 0, 0), Placed("dive", 2, 0, 0), Placed("led", 0, 0, 1),
            Placed("lord", 0, 0, 0), Placed("olive", 4, 0, 0),
        )
        val stage = BloomStage(
            5, BloomKind.GROW, "deilorv", words, added = listOf("lord", "olive"),
            dissolved = emptyList(), tabu = listOf("deilorv"), used = words.map { it.word }, ops = 0, tried = 0,
        )
        val before = BloomRun.start(engine, 11L, 0).copy(stage = stage)
            .submit(engine, "evil", 1_000).first.submit(engine, "dive", 2_000).first
        val run = before.submit(engine, "lord", 3_000).first
        assertEquals(setOf("evil", "dive"), before.found)
        assertEquals(setOf("led", "lord"), run.found - before.found)
        assertEquals(stage, run.stage)
        val prefs = host.getSharedPreferences("f27-crossing", Context.MODE_PRIVATE)
        val store = ProgressStore(prefs)
        val save = BloomSave(run, Stamp(run.at, run.at, 1))
        runBlocking {
            assertEquals(save, store.saveBloom(save, false, null))
            assertEquals("A run with a word filled by crossings must resume after reopening",
                run, ProgressStore(prefs).bloom()?.run)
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
        val label = onNodeWithText("+50%", useUnmergedTree = true)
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
