package com.miklushov.wordwisp.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.engine.BloomKind
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.launchDate
import kotlin.math.roundToInt
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
class F16PlayerTest {
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun tappingAVisibleDepartingBloomLetterDoesNotEnterItsReplacement() = runAndroidComposeUiTest<ComponentActivity> {
        val host = requireNotNull(activity)
        runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
        val engine = host.motionEngine()
        val prefs = host.getSharedPreferences("f16-bloom-swap", Context.MODE_PRIVATE)
        check(prefs.edit().currentTestInstall().commit())
        val store = ProgressStore(prefs)
        val now = 12_000L
        val seed = checkNotNull((0L..500L).firstOrNull { seed ->
            var ninth = engine.bloomStart(seed)
            repeat(8) { ninth = engine.bloomNext(seed, ninth) }
            val tenth = engine.bloomNext(seed, ninth)
            val changed = ninth.wheel.zip(tenth.wheel).singleOrNull { (old, new) -> old != new }
            tenth.kind == BloomKind.SWAP8 && changed != null &&
                changed.first !in tenth.wheel && changed.second !in ninth.wheel
        }) { "No stage-nine swap with a replacement in the departing letter's slot" }
        var run = BloomRun.start(engine, seed, now = now)
        while (run.stage.stage < 9) {
            val stage = run.stage.stage
            for (word in run.stage.added) {
                if (run.stage.stage != stage) break
                run = run.submit(engine, word, now).first
            }
            check(run.stage.stage > stage)
        }
        for (word in run.stage.added.dropLast(1)) run = run.submit(engine, word, now).first
        val lastWord = run.stage.added.last()
        val next = run.submit(engine, lastWord, now).first
        assertEquals(BloomKind.SWAP8, next.stage.kind)
        val swapped = run.stage.wheel.indices.single { run.stage.wheel[it] != next.stage.wheel[it] }
        val departingLetter = run.stage.wheel[swapped].uppercaseChar().toString()
        val incomingLetter = next.stage.wheel[swapped].uppercaseChar().toString()
        runBlocking { store.saveBloom(BloomSave(run, Stamp(now, now, 1)), record = false, confirmed = null) }
        store.openBoard("bloom")
        store.saveSettings(GameSettings(tapMode = true, sound = false, haptics = false, theme = "light"))
        setContent { App(engine, prefs, today = { launchDate }, now = { now }, monotonic = { now }, bootCount = { 1 }) }
        waitUntil("The saved Bloom stage opens", 5_000) { motionTagExists("letter:7") }
        val wheel = motionTag("wheel")
        val slot = motionTag("letter:$swapped")
        val letters = run.stage.wheel.map(Char::uppercaseChar).map { it.toString() }.toMutableList()
        for (letter in lastWord.uppercase()) {
            val index = letters.indexOf(letter.toString())
            motionTag("letter:$index").performTouchInput { click() }
            letters[index] = ""
        }
        assertEquals(lastWord.uppercase(), motionTag("submit").fetchSemanticsNode()
            .config[SemanticsProperties.Text].single().text)
        mainClock.autoAdvance = false
        motionTag("submit").performTouchInput { click() }
        waitUntil("Stage 10 is saved", 5_000) {
            runOnUiThread { mainClock.scheduler.runCurrent() }
            runBlocking { store.bloom()?.run?.stage?.stage } == next.stage.stage
        }
        fun slotLetter() = slot.fetchSemanticsNode().config[SemanticsProperties.Text].single().text
        repeat(10) { if (slotLetter() == departingLetter) mainClock.advanceTimeByFrame() }
        assertEquals("The new wheel is installed", incomingLetter, slotLetter())
        mainClock.advanceTimeBy(32)

        val wheelBounds = wheel.fetchSemanticsNode().boundsInRoot
        val replacement = slot.fetchSemanticsNode().boundsInRoot.translate(-wheelBounds.topLeft)
        val touch = replacement.center
        val pixels = wheel.captureToImage().toPixelMap()
        val departingInk = (-15..15).sumOf { dy ->
            (-15..15).count { dx ->
                val at = touch.rounded() + Offset(dx.toFloat(), dy.toFloat())
                val color = pixels[at.x.toInt(), at.y.toInt()]
                !replacement.contains(at) && color.red < .42f && color.green < .42f && color.blue < .42f
            }
        }
        wheel.performTouchInput { click(touch) }
        mainClock.advanceTimeByFrame()
        val selected = onAllNodes(SemanticsMatcher("selected letter") {
            it.config.getOrNull(SemanticsProperties.Selected) == true
        }, useUnmergedTree = true).fetchSemanticsNodes().flatMap { it.config[SemanticsProperties.Text] }.map { it.text }
        assertTrue("The departing $departingLetter is visible at the tap point ($departingInk dark pixels)",
            departingInk > 12)
        assertTrue("Tapping the departing $departingLetter selected $selected", incomingLetter !in selected)
    }

    @Test
    @Config(qualifiers = "en-rUS-w360dp-h640dp-port-notnight-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun homeTierNamesFitAtMaximumSystemTextSize() {
        val original = RuntimeEnvironment.getFontScale()
        RuntimeEnvironment.setFontScale(2f)
        try {
            runAndroidComposeUiTest<ComponentActivity> {
                val host = requireNotNull(activity)
                runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
                val engine = host.motionEngine()
                val prefs = host.getSharedPreferences("f16-large-text", Context.MODE_PRIVATE)
                check(prefs.edit().putString(LANGUAGE_KEY, "en").commit())
                ProgressStore(prefs).saveSettings(GameSettings(sound = false, haptics = false))
                setContent { App(engine, prefs, today = { launchDate }) }
                val clipped = listOf("Easy", "Medium", "Hard", "Expert").mapIndexedNotNull { index, tier ->
                    f101SelectTier(Tier.entries[index])
                    val layouts = mutableListOf<TextLayoutResult>()
                    onNodeWithText(tier, useUnmergedTree = true)
                        .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                    layouts.single().takeIf { it.hasVisualOverflow }?.let { "$tier in ${it.size.width}px" }
                }
                assertTrue("Difficulty names clip at 360×640 and 200% text size: $clipped", clipped.isEmpty())
            }
        } finally {
            RuntimeEnvironment.setFontScale(original)
        }
    }

    private fun Offset.rounded() = Offset(x.roundToInt().toFloat(), y.roundToInt().toFloat())
}
