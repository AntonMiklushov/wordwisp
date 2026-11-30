package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.SharedPreferences
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.launchDate
import java.io.File
import java.lang.management.ManagementFactory
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// S5 scratch instrumentation. Not part of the project.
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class S5FramesTest {
    private val out = File("/home/admin/toolchain/tmp/s5/frames.txt")
    private val mx = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
    @Volatile private var now = 1_000_000L
    private var draws = 0
    private var commits = 0
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> commits++ }

    private fun allBytes(): Long = mx.allThreadIds.sumOf { mx.getThreadAllocatedBytes(it).coerceAtLeast(0) }

    private fun ComposeUiTest.measure(name: String, seconds: Double, prefs: SharedPreferences, step: (Int) -> Unit = {}) {
        mainClock.autoAdvance = false
        val infos = Recomposer.runningRecomposers.value
        val frames = (seconds * 1000 / 16).toInt()
        var busy = 0
        var saves = 0
        var last = prefs.getString("bloom-run", null)
        val c0 = infos.sumOf { it.changeCount }
        val d0 = draws; val p0 = commits
        val m0 = mx.currentThreadAllocatedBytes; val a0 = allBytes()
        val t0 = mainClock.currentTime
        for (i in 0 until frames) {
            step(i)
            if (infos.any { it.hasPendingWork }) busy++
            prefs.getString("bloom-run", null).let { if (it != last) { saves++; last = it } }
            mainClock.advanceTimeByFrame()
            now += 16
            Thread.sleep(1)
            runOnUiThread { mainClock.scheduler.runCurrent() }
        }
        val secs = (mainClock.currentTime - t0) / 1000.0
        val line = "[$name] %.1f s: busyFrames/s=%.1f recompositions/s=%.1f draws/s=%.1f prefsCommits/s=%.1f bloomRunWrites/s=%.1f mainAlloc/frame=%.1f KB allAlloc/frame=%.1f KB".format(
            secs, busy / secs, (infos.sumOf { it.changeCount } - c0) / secs, (draws - d0) / secs, (commits - p0) / secs, saves / secs,
            (mx.currentThreadAllocatedBytes - m0) / 1024.0 / frames, (allBytes() - a0) / 1024.0 / frames)
        println(line); out.appendText(line + "\n")
    }

    private fun session(test: ComposeUiTest.(SharedPreferences) -> Unit) = runAndroidComposeUiTest<ComponentActivity> {
        val host = requireNotNull(activity)
        runOnUiThread {
            WindowCompat.setDecorFitsSystemWindows(host.window, false)
            host.window.decorView.viewTreeObserver.addOnDrawListener(ViewTreeObserver.OnDrawListener { draws++ })
        }
        val prefs = host.getSharedPreferences("s5", Context.MODE_PRIVATE)
        check(prefs.edit().clear().putString(LANGUAGE_KEY, "en").commit())
        prefs.registerOnSharedPreferenceChangeListener(listener)
        val engine = host.motionEngine()
        setContent { App(engine, prefs, today = { launchDate }, now = { now }, monotonic = { now }, bootCount = { 1 }) }
        waitUntil("home", 5_000) { motionTagExists("mode:bloom") }
        test(prefs)
    }

    private fun ComposeUiTest.settle(ms: Long) { mainClock.autoAdvance = false; repeat((ms / 16).toInt()) { mainClock.advanceTimeByFrame(); now += 16; Thread.sleep(1); runOnUiThread { mainClock.scheduler.runCurrent() } } }

    @Test fun home() = session { prefs ->
        settle(2_000)
        measure("home idle", 5.0, prefs)
    }

    @Test fun puzzle() = session { prefs ->
        mainClock.autoAdvance = true
        motionTag("tier:EASY").performClick()
        waitUntil("wheel", 10_000) { motionTagExists("wheel") }
        settle(3_000)
        measure("puzzle idle", 5.0, prefs)
        drag("puzzle drag", prefs)
        settle(3_000)
        measure("puzzle idle after drag", 5.0, prefs)
    }

    @Test fun bloom() = session { prefs ->
        mainClock.autoAdvance = true
        motionTag("mode:bloom").performClick()
        waitUntil("wheel", 10_000) { motionTagExists("wheel") }
        settle(3_000)
        measure("bloom live (no input)", 5.0, prefs)
        val run = prefs.getString("bloom-run", null)
        out.appendText("[bloom] bloom-run payload ${run?.length} chars; prefs file chars ${prefs.all.values.sumOf { it.toString().length }}\n")
        drag("bloom drag", prefs)
        settle(3_000)
        measure("bloom live after drag", 5.0, prefs)
    }

    @Test fun dragOnly() = session { prefs ->
        mainClock.autoAdvance = true
        motionTag("tier:EASY").performClick()
        waitUntil("wheel", 10_000) { motionTagExists("wheel") }
        settle(1_000)
        repeat(2) { drag("drag-only", prefs); settle(500) }
        val root = motionTag("game")
        fun at(i: Int) = Offset(8f + 6f * cos(i * 2 * PI / 90).toFloat(), 8f + 6f * sin(i * 2 * PI / 90).toFloat())
        root.performTouchInput { down(at(0)) }
        measure("baseline drag (no handler, injection only)", 2.0, prefs) { i -> root.performTouchInput { moveTo(at(i + 1)) } }
        root.performTouchInput { up() }
    }

    private fun ComposeUiTest.drag(name: String, prefs: SharedPreferences) {
        val wheel = motionTag("wheel")
        val box = wheel.fetchSemanticsNode().boundsInRoot
        val c = Offset(box.width / 2, box.height / 2)
        val r = minOf(box.width, box.height) * 0.33f
        fun at(i: Int) = c + Offset(r * cos(i * 2 * PI / 90).toFloat(), r * sin(i * 2 * PI / 90).toFloat())
        wheel.performTouchInput { down(at(0)) }
        measure(name, 2.0, prefs) { i -> wheel.performTouchInput { moveTo(at(i + 1)) } }
        wheel.performTouchInput { up() }
    }
}
