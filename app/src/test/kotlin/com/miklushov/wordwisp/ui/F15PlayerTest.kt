package com.miklushov.wordwisp.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.engine.BloomKind
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.launchDate
import kotlin.math.roundToInt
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
class F15PlayerTest {
    @Test fun touchingTheVisibleBloomLetterSelectsThatLetterDuringGrowth() = withWindow { host ->
        val engine = host.motionEngine()
        val prefs = host.getSharedPreferences("f15-bloom", Context.MODE_PRIVATE)
        check(prefs.edit().currentTestInstall().commit())
        val store = ProgressStore(prefs)
        val now = 12_000L
        val seed = checkNotNull((0L..500L).firstOrNull { seed ->
            val opening = engine.bloomStart(seed)
            val next = engine.bloomNext(seed, opening)
            next.kind == BloomKind.GROW && next.wheel.length == 5 &&
                next.wheel.drop(1) == opening.wheel && next.wheel.first() !in opening.wheel
        }) { "No opening growth that moves the top letter to slot one" }
        var before = BloomRun.start(engine, seed, now = 0L).advance(now)
        val last = before.stage.words.last().word
        for (word in before.stage.words.dropLast(1)) before = before.submit(engine, word.word, now).first
        val next = before.submit(engine, last, now).first
        assertEquals("Fixture grows from four letters to five", 4 to 5, before.stage.wheel.length to next.stage.wheel.length)
        runBlocking { store.saveBloom(BloomSave(before, Stamp(now, now, 1)), record = false, confirmed = null) }
        store.openBoard("bloom")
        store.saveSettings(GameSettings(tapMode = true, sound = false, haptics = false, theme = "light"))
        setContent { App(engine, prefs, today = { launchDate }, now = { now }, monotonic = { now }, bootCount = { 1 }) }
        waitUntil("Bloom opens", 4_000) { motionTagExists("letter:3") }
        val wheel = motionTag("wheel")
        val top = motionTag("letter:0").fetchSemanticsNode()
        val visibleLetter = top.config[SemanticsProperties.Text].single().text
        assertTrue("The fixture's top letter is retained on the next wheel",
            visibleLetter.lowercase() in next.stage.wheel)
        val oldTop = top.boundsInRoot.center - wheel.fetchSemanticsNode().boundsInRoot.center

        motionTrace(last, release = false)
        mainClock.autoAdvance = false
        wheel.performTouchInput { up() }
        waitUntil("Stage advance was accepted", 4_000) {
            runOnUiThread { mainClock.scheduler.runCurrent() }
            runBlocking { store.bloom()?.run?.stage?.stage } == next.stage.stage
        }
        repeat(8) { if (!motionTagExists("letter:4")) mainClock.advanceTimeByFrame() }
        assertTrue("The five-letter wheel must be installed", motionTagExists("letter:4"))
        mainClock.advanceTimeBy(64)

        val image = wheel.captureToImage().toPixelMap()
        // The new letter takes slot zero and the old top letter moves toward slot one.
        val near = Offset(image.width / 2f, image.height / 2f) + oldTop + Offset(55f, 19f)
        val ink = buildList {
            for (y in near.y.roundToInt() - 24..near.y.roundToInt() + 24) {
                for (x in near.x.roundToInt() - 24..near.x.roundToInt() + 24) {
                    val pixel = image[x, y]
                    if (pixel.red < .42f && pixel.green < .42f && pixel.blue < .42f) add(Offset(x.toFloat(), y.toFloat()))
                }
            }
        }
        assertTrue("The moving $visibleLetter is visibly drawn between slots", ink.size > 12)
        val touch = ink.reduce(Offset::plus) / ink.size.toFloat()
        wheel.performTouchInput { click(touch) }
        mainClock.advanceTimeByFrame()
        val selected = onAllNodes(SemanticsMatcher("selected letter") {
            it.config.getOrNull(SemanticsProperties.Selected) == true
        }, useUnmergedTree = true).fetchSemanticsNodes().flatMap { it.config[SemanticsProperties.Text] }.map { it.text }
        assertEquals("Tapping the rendered Bloom letter at $touch", listOf(visibleLetter), selected)
    }

    @Test fun solvedWheelDoesNotLetPlayersTraceAWordItWillDiscard() = withWindow { host ->
        val engine = host.motionEngine()
        val prefs = host.getSharedPreferences("f15-win", Context.MODE_PRIVATE)
        check(prefs.edit().currentTestInstall().commit())
        val store = ProgressStore(prefs)
        val level = Level(Tier.MEDIUM, "stone", "stone",
            listOf(Placed("stone", 0, 0, 0), Placed("note", 0, 3, 1)),
            emptyList(), emptyList(), 0.0, 0, 0)
        store.rememberLevel("daily:0", level, "daily:0")
        val beats = mutableListOf<Beat>()
        setContent {
            CompositionLocalProvider(LocalFeedback provides { beat, _ -> beats += beat }) {
                App(engine, prefs, today = { launchDate }, now = { 0L })
            }
        }
        motionTrace("STONE")
        motionTrace("NOTE", release = false)
        mainClock.autoAdvance = false
        motionTag("wheel").performTouchInput { up() }
        mainClock.advanceTimeBy(450)
        assertTrue("The Daily is already saved", store.result("daily:0") != null)
        assertTrue("The win animation has started", Beat.Win in beats)
        if (motionTagExists("wheel")) {
            runOnUiThread { beats.clear() }
            motionTrace("TONE")
            assertTrue("The solved wheel gave tracing feedback for a word it silently dropped: $beats",
                Beat.Select !in beats || beats.any { it != Beat.Select })
        }
    }

    @Test
    @Config(qualifiers = "en-rUS-w1180dp-h820dp-land-notnight-mdpi")
    fun doubleTappingSettingsHomeDoesNotOpenTheFadingDailyCard() = withWindow { host ->
        val engine = host.motionEngine()
        val prefs = host.getSharedPreferences("f15-home", Context.MODE_PRIVATE)
        check(prefs.edit().putString(LANGUAGE_KEY, "en").commit())
        val store = ProgressStore(prefs)
        store.saveSettings(GameSettings(sound = false, haptics = false))
        setContent { App(engine, prefs, today = { launchDate }, now = { 0L }) }
        motionTag("settings").performClick()
        val home = motionTag("home").fetchSemanticsNode().boundsInRoot
        val tap = Offset(home.left + home.width / 5, home.center.y) -
            onRoot().fetchSemanticsNode().boundsInRoot.topLeft
        mainClock.autoAdvance = false
        onRoot().performTouchInput { click(tap) }
        mainClock.advanceTimeBy(48)
        assertTrue("First tap returned from Settings", motionTagExists("home-screen"))
        val card = motionTag("daily").fetchSemanticsNode()
        val alpha = runOnUiThread { card.computeEffectiveAlpha() }
        onRoot().performTouchInput { click(tap) }
        mainClock.advanceTimeByFrame()
        val stayedHome = motionTagExists("home-screen")
        mainClock.autoAdvance = true
        if (!stayedHome) waitUntil("The accidentally opened screen finishes loading", 4_000) {
            store.activeRoute() != null
        }
        assertTrue("Second tap at the same spot left Home for ${store.activeRoute()} (Daily opacity $alpha)", stayedHome)
    }

    @Test fun aQuickSettingsTapStillShowsThePressSpring() = withWindow { host ->
        val engine = host.motionEngine()
        val prefs = host.getSharedPreferences("f15-press", Context.MODE_PRIVATE)
        check(prefs.edit().putString(LANGUAGE_KEY, "en").commit())
        val store = ProgressStore(prefs)
        store.saveSettings(GameSettings(sound = false, haptics = false))
        setContent { App(engine, prefs, today = { launchDate }, now = { 0L }) }
        motionTag("settings").performClick()
        val theme = motionTag("setting:theme")
        val resting = theme.fetchSemanticsNode().boundsInRoot.width
        mainClock.autoAdvance = false
        theme.performTouchInput { down(center) }
        fun sample(frames: Int) = List(frames) {
            mainClock.advanceTimeByFrame()
            theme.fetchSemanticsNode().boundsInRoot.width
        }
        val held = sample(4)
        theme.performTouchInput { advanceEventTime(64); up() }
        val released = sample(14)
        assertEquals("The 64 ms tap changed the theme", "light", store.settings().theme)
        assertTrue("The theme row stayed at its resting width $resting through the tap: ${(held + released).distinct()}",
            (held + released).any { it < resting - 1f })
    }

    private fun withWindow(test: AndroidComposeUiTest<ComponentActivity>.(ComponentActivity) -> Unit) =
        runAndroidComposeUiTest<ComponentActivity> {
            val host = requireNotNull(activity)
            runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
            test(host)
        }
}
