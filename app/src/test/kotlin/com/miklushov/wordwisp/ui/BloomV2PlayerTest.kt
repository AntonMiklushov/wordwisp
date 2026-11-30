package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.toPixelMap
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
import com.miklushov.wordwisp.engine.BloomStage
import com.miklushov.wordwisp.launchDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers.ClassParameter

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BloomV2PlayerTest {
    @Test fun solvedWordGrowsTheRenderedHpBarAndShowsItsGainWithinEightFrames() = withBloom { run, prefs, _, _ ->
        val word = run.stage.words.first().word
        val snapshot = prefs.getString("bloom-run", null)
        motionTrace(word, release = false)
        val before = filledPixels()
        mainClock.autoAdvance = false
        motionTag("wheel").performTouchInput { up() }
        waitUntil("The solved word was accepted", 5_000) {
            runOnUiThread { mainClock.scheduler.runCurrent() }
            prefs.getString("bloom-run", null) != snapshot
        }

        val gain = "+${10 * (word.length - 1)}%"
        val widths = mutableListOf<Int>()
        var jointlyVisible = false
        repeat(8) {
            mainClock.advanceTimeByFrame()
            val width = filledPixels()
            widths += width
            if (width >= before + 4 && onNodeWithText(gain, useUnmergedTree = true).isDisplayed()) {
                jointlyVisible = true
            }
        }
        assertTrue("Within eight frames: HP fill grew from $before px to ${widths.max()} px",
            widths.max() >= before + 4)
        assertTrue("Within eight frames: HP fill grew but its $gain health gain label was absent (widths $widths)",
            jointlyVisible)
    }

    @Test
    @Config(shadows = [BloomV2NextStageShadow::class], instrumentedPackages = ["com.miklushov.wordwisp.engine"])
    fun framesAdvanceWhileNextStageGenerationIsHeld() {
        val gate = BloomV2NextStageShadow.Gate()
        BloomV2NextStageShadow.gate = gate
        try {
            withBloom { run, prefs, probe, frames ->
                val (first, last) = run.stage.words.map { it.word }
                waitUntil("Opening Bloom entered next-stage generation", 5_000) { gate.entered.count == 0L }
                assertEquals("Next-stage generation was invoked on the UI thread", false, gate.onMain)

                mainClock.autoAdvance = false
                runOnUiThread {
                    probe.value = true
                    Snapshot.sendApplyNotifications()
                }
                repeat(6) { mainClock.advanceTimeByFrame() }
                assertTrue("Three UI frames must run during held generation (observed ${runOnUiThread { frames.toList() }})",
                    runOnUiThread { frames.size == 3 && frames.zipWithNext().all { (a, b) -> a < b } })
                assertTrue("The generator must still be waiting when the frames run", !gate.finished)

                mainClock.autoAdvance = true
                val snapshot = prefs.getString("bloom-run", null)
                motionTrace(first)
                waitUntil("The first word was saved during held generation", 5_000) {
                    prefs.getString("bloom-run", null) != snapshot
                }
                assertTrue("The generator must still be waiting after the first word is saved", !gate.finished)

                BloomV2NextStageShadow.gate = null
                gate.release.countDown()
                motionTrace(last)
                waitUntil("The next stage became playable after generation", 5_000) {
                    onNodeWithText("Stage 2", useUnmergedTree = true).isDisplayed() && motionTagExists("wheel")
                }
            }
        } finally {
            BloomV2NextStageShadow.gate = null
            gate.release.countDown()
        }
    }

    private fun ComposeUiTest.filledPixels(): Int {
        val bar = motionTag("hp").captureToImage().toPixelMap()
        val y = bar.height / 2
        val track = bar[bar.width * 7 / 8, y]
        return (0 until bar.width * 7 / 8).count { bar[it, y] != track }
    }

    private fun withBloom(
        test: ComposeUiTest.(BloomRun, SharedPreferences, MutableState<Boolean>, List<Long>) -> Unit,
    ) = runAndroidComposeUiTest<ComponentActivity> {
        val host = requireNotNull(activity)
        runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
        val prefs = host.getSharedPreferences("bloom-v2-player", Context.MODE_PRIVATE)
        check(prefs.edit().clear().putString(LANGUAGE_KEY, "en").commit())
        val engine = host.motionEngine()
        val seed = (0L..50L).first { candidate ->
            val words = engine.bloomStart(candidate).words
            words.size == 2 && words.none { word ->
                words.any { it != word && it.cells().containsAll(word.cells()) }
            }
        }
        val now = 1_780_000_000_000L
        val run = BloomRun.start(engine, seed, now).copy(hp = 0.5)
        val stamp = Stamp(now, now, 1)
        checkNotNull(runBlocking { ProgressStore(prefs).saveBloom(BloomSave(run, stamp), false, null) })
        val probe = mutableStateOf(false)
        val frames = mutableListOf<Long>()
        setContent {
            if (probe.value) LaunchedEffect(Unit) { repeat(3) { withFrameNanos { frames += it } } }
            App(engine, prefs, today = { launchDate }, now = { now }, monotonic = { now }, bootCount = { 1 })
        }
        motionTag("mode:bloom").performClick()
        waitUntil("Bloom is playable", 5_000) { motionTagExists("wheel") }
        waitForIdle()
        test(run, prefs, probe, frames)
    }
}

@Implements(className = "com.miklushov.wordwisp.engine.Bloom", isInAndroidSdk = false)
class BloomV2NextStageShadow {
    @RealObject private lateinit var bloom: Any

    @Implementation
    protected fun next(seed: Long, previous: BloomStage): BloomStage {
        val held = gate
        try {
            if (held != null) {
                held.onMain = Looper.myLooper() == Looper.getMainLooper()
                held.entered.countDown()
                // If generation regresses onto main, report it without deadlocking the UI driver.
                if (!held.onMain) check(held.release.await(15, TimeUnit.SECONDS)) { "Test did not release generation" }
            }
            return Shadow.directlyOn(bloom, bloom.javaClass, "next",
                ClassParameter.from(Long::class.javaPrimitiveType!!, seed),
                ClassParameter.from(BloomStage::class.java, previous))
        } finally {
            if (held != null) held.finished = true
        }
    }

    class Gate {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        var onMain = false
        @Volatile var finished = false
    }

    companion object {
        @Volatile var gate: Gate? = null
    }
}
