package com.miklushov.wordwisp.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isDisplayed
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
class F31PlayerTest {
    @Test fun threeLetterGridTraceNearlyFillsTheStageOneBarAndShowsItsGain() =
        runAndroidComposeUiTest<ComponentActivity> {
            val host = requireNotNull(activity)
            runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
            val prefs = host.getSharedPreferences("f31-bloom", Context.MODE_PRIVATE)
            check(prefs.edit().clear().putString(LANGUAGE_KEY, "en").commit())
            val engine = host.motionEngine()
            val now = 1_780_000_000_000L
            fun threeLetterSlot(run: BloomRun) = run.stage.words.firstOrNull { slot ->
                slot.word.length == 3 && run.stage.words.any { other ->
                    other.cells().any { it !in slot.cells() }
                }
            }
            val run = (0L until 1_000).asSequence().map { BloomRun.start(engine, it, now) }
                .firstOrNull { threeLetterSlot(it) != null }?.copy(hp = 0.25)
                ?: error("No non-clearing three-letter slot in the first 1,000 English Bloom openings")
            val word = checkNotNull(threeLetterSlot(run)).word
            check(run.stage.stage == 1 && run.stage.words.any { it.word == word })
            val stamp = Stamp(now, now, 1)
            checkNotNull(runBlocking { ProgressStore(prefs).saveBloom(BloomSave(run, stamp), false, null) })

            setContent { App(engine, prefs, today = { launchDate }, now = { now }, monotonic = { now }, bootCount = { 1 }) }
            motionTag("mode:bloom").performClick()
            waitUntil("Bloom is playable", 5_000) { motionTagExists("wheel") }
            waitForIdle()
            assertEquals("HP before tracing $word", 0.25f, hp(), 0.001f)
            val unfilled = hpPixelAt94Percent()

            val saved = prefs.getString("bloom-run", null)
            motionTrace(word, release = false)
            mainClock.autoAdvance = false
            motionTag("wheel").performTouchInput { up() }
            waitUntil("$word was accepted", 5_000) {
                runOnUiThread { mainClock.scheduler.runCurrent() }
                prefs.getString("bloom-run", null) != saved
            }

            val percent = Regex("""\+\d+%""")
            val gain = onNode(SemanticsMatcher("HP gain label") { node ->
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { percent.matches(it.text) }
            }, useUnmergedTree = true)
            val labels = mutableSetOf<String>()
            repeat(8) {
                mainClock.advanceTimeByFrame()
                if (gain.isDisplayed()) {
                    labels += gain.fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }
                }
            }
            mainClock.advanceTimeBy(500)
            val after = hp()
            val filled = hpPixelAt94Percent() != unfilled
            assertTrue("After $word, expected HP >= 0.94, fill at 94%, and +65% to +75%; " +
                "got HP $after, fill at 94% = $filled, and $labels",
                after >= 0.94f && filled && (65..75).any { "+$it%" in labels })
        }

    private fun ComposeUiTest.hp() =
        motionTag("hp").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current

    private fun ComposeUiTest.hpPixelAt94Percent() =
        motionTag("hp").captureToImage().toPixelMap().let { bar ->
            bar[(bar.width * 0.94).toInt() - 1, bar.height / 2]
        }
}
