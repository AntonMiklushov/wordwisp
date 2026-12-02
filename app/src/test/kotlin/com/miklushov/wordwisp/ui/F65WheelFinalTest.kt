package com.miklushov.wordwisp.ui

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.engine.Cell
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi", shadows = [F56WheelPath::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F65WheelFinalTest {
    @Test fun pressReachesHalfItsSettledRadiusWithinFourFrames() = withBoard(Trace.None) { points ->
        mainClock.autoAdvance = false
        wheel().performTouchInput { down(points[0]) }
        val early = List(4) { drawFrame().maxOfOrNull { it.r } ?: 0f }
        repeat(30) { mainClock.advanceTimeByFrame() }
        val settled = discRadius(points[0], drawFrame())
        wheel().performTouchInput { up() }
        assertTrue("Press frames 1–4: ${early.map { "%.2f".format(it) }} px, settled %.2f px".format(settled),
            settled > 10f && early.last() >= .5f * settled)
    }

    @Test fun aFingerCapThatEmergesAfterAStationaryPressStartsSmall() = withBoard(Trace.None) { points ->
        mainClock.autoAdvance = false
        wheel().performTouchInput { down(points[0]) }
        repeat(24) { drawFrame() }
        val stationary = drawFrame()
        val startRadius = discRadius(points[0], stationary)
        check(startRadius > 25f && stationary.filter { it.kind == "tail" }.all {
            (Offset(it.x, it.y) - points[0]).getDistance() + it.r <= startRadius + 1f
        }) {
            "Expected a settled start and no separate cap: $stationary"
        }
        val finger = points[0] + Offset(0f, 85f)
        wheel().performTouchInput { moveTo(finger, delayMillis = 16) }
        val start = stationary.single { it.kind == "disc" }
        val wheelWidth = wheel().fetchSemanticsNode().boundsInRoot.width
        val radii = List(20) {
            drawFrame().singleOrNull {
                it.kind == "tail" && ((Offset(it.x, it.y) - finger).getDistance() < 2f ||
                    it.isEnteringRimBud(start, finger, wheelWidth))
            }?.r ?: 0f
        }
        wheel().performTouchInput { up() }
        val first = radii.first { it > 0f }
        val settled = radii.last()
        assertTrue("Cap moved into open space: first %.2f px, settled %.2f px".format(first, settled),
            settled > 10f && first <= .1f * settled)
    }

    @Test fun retakingWhileTheOldDiscRetractsDoesNotPopInALargeDisc() = withBoard(Trace.None) { points ->
        mainClock.autoAdvance = false
        wheel().performTouchInput { down(points[0]) }
        repeat(24) { drawFrame() }
        check(selected("STONE") == listOf(0))
        for (slot in 1..2) {
            wheel().performTouchInput { moveTo(points[slot], delayMillis = 16) }
            repeat(24) { drawFrame() }
            check(selected("STONE") == (0..slot).toList()) { "Going to slot $slot: ${selected("STONE")}" }
        }
        val held = drawFrame()
        val before = discRadius(points[2], held)
        check(before > 20f) { "Expected a settled O disc at ${points[2]}, got $held and ${selected("STONE")}" }
        wheel().performTouchInput { moveTo(points[1], delayMillis = 16) }
        val retraction = List(10) { drawFrame() }
        check(selected("STONE") == listOf(0, 1)) { "Expected ST after backtrack: ${selected("STONE")}" }
        val retracting = retraction.last().filter { it.kind == "disc" }.minBy { it.r }
        val oldDistance = (Offset(retracting.x, retracting.y) - points[2]).getDistance()
        check(oldDistance > 10f && retracting.r > .1f * before) { "Retracting disc: $retracting at distance $oldDistance" }
        wheel().performTouchInput { moveTo(points[2], delayMillis = 16) }
        val retake = discRadius(points[2], drawFrame())
        check(selected("STONE") == listOf(0, 1, 2)) { "Expected STO on retake: ${selected("STONE")}" }
        wheel().performTouchInput { up() }
        assertTrue("Retake: old disc %.2f px away, new disc radius %.2f px (settled %.2f px)"
            .format(oldDistance, retake, before), retake <= .1f * before)
    }

    @Test fun backtrackingDwellAndLiftUseTheEnlargedStartDiscAllowance() {
        val failures = mutableListOf<String>()
        for (side in listOf(188, 319)) for (count in 3..8) {
            val letters = "KEYBOARD".take(count)
            withWheel(letters, side) { points, submitted ->
                mainClock.autoAdvance = false
                var radius = 0f
                val start = points[0]
                val next = points[1]
                for (dwell in listOf(true, false)) for (tilt in listOf(-.3f, 0f, .3f)) {
                    val inward = Offset(tilt, 1f).let { it / it.getDistance() }
                    wheel().performTouchInput { down(start) }
                    mainClock.advanceTimeByFrame()
                    if (radius == 0f) {
                        repeat(24) { drawFrame() }
                        radius = discRadius(start, drawFrame())
                        check(radius > 10f) { "${side}dp/$count letters: start disc radius $radius" }
                    }
                    val stop = start + inward * (1.24f * radius)
                    val approach = start + inward * (1.6f * radius)
                    wheel().performTouchInput {
                        listOf(next, Offset(side / 2f, side / 2f), approach, stop).forEach {
                            moveTo(it, delayMillis = 16)
                        }
                    }
                    mainClock.advanceTimeByFrame()
                    val swept = selected(letters)
                    if (dwell) mainClock.advanceTimeBy(144)
                    val selectedBeforeLift = selected(letters)
                    wheel().performTouchInput { up() }
                    mainClock.advanceTimeByFrame()
                    val accepted = if (dwell) selectedBeforeLift == listOf(0) else submitted.lastOrNull() == letters.take(1)
                    if (!accepted) failures += "${side}dp/$count letters, tilt $tilt, ${if (dwell) "dwell" else "lift"} " +
                        "%.2f px from start, sweep %s, result %s".format((stop - start).getDistance(), swept,
                            if (dwell) selectedBeforeLift else submitted.lastOrNull())
                    submitted.clear()
                }
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun theGridCellDoesNotFlashBackToItsEmptyColourAtLanding() {
        val failures = mutableListOf<String>()
        for (step in listOf(16L, 8L)) withBoard(Trace.Grid(0), firstRevealed = step == 8L, step = step) { points ->
            val cell = if (step == 8L) 1 else 0
            val center = motionTag("cell:0:$cell").fetchSemanticsNode().boundsInRoot.center
            val probe = center + Offset(10f, 10f)
            trace(points)
            val empty = bitmap().pixel(probe)
            wheel().performTouchInput { up() }
            val colors = List((560 / step).toInt()) { bitmapAfterFrame().pixel(probe) }
            val settled = colors.last()
            check(colorDelta(empty, settled) > 45) { "Probe must see the grid accent after landing" }
            val arrival = colors.indexOfFirst { colorDelta(it, settled) <= 4 }
            check(arrival >= 0)
            val flash = colors.drop(arrival + 1).indexOfFirst { colorDelta(it, empty) <= 10 }
            if (flash >= 0) {
                val frame = arrival + flash + 1
                failures += "%d ms step, cell %d: f%d #%06X then f%d #%06X (empty #%06X)".format(
                    step, cell, arrival + 1, colors[arrival] and 0xFFFFFF,
                    frame + 1, colors[frame] and 0xFFFFFF, empty and 0xFFFFFF)
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun theBonusGlyphDoesNotOverpaintItsStationaryWheelGlyphAtTakeover() = withBoard(Trace.Bonus) { points ->
        val origin = wheel().fetchSemanticsNode().boundsInRoot.topLeft
        val center = points[1] + origin
        trace(points.slice(1..3))
        val before = bitmap()
        wheel().performTouchInput { up() }
        val after = bitmapAfterFrame()
        val changes = (-10..10).flatMap { x ->
            (-12..12).map { y ->
                val probe = center + Offset(x.toFloat(), y.toFloat())
                colorDelta(before.pixel(probe), after.pixel(probe))
            }
        }
        assertTrue("Stationary T, worst RGB channel change ${changes.max()} with ${changes.count { it > 24 }} pixels over 24",
            changes.count { it > 24 } <= 3)
    }

    private fun withWheel(
        letters: String, side: Int = 319, check: ComposeUiTest.(List<Offset>, MutableList<String>) -> Unit,
    ) = runAndroidComposeUiTest<ComponentActivity> {
        runOnUiThread { F56WheelPath.reset() }
        val submitted = mutableListOf<String>()
        setContent {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                PlayArea(letters, side.dp, 390.dp, 48.dp, false, 0, rememberPalette(1),
                    { _, _ -> }, Modifier, null, {}) { word, _, respond ->
                    submitted += word
                    respond(Trace.None)
                }
            }
        }
        check(points(letters.length), submitted)
    }

    private fun withBoard(
        result: Trace, firstRevealed: Boolean = false, step: Long = 16,
        check: ComposeUiTest.(List<Offset>) -> Unit,
    ) = runAndroidComposeUiTest<ComponentActivity> {
        val host = requireNotNull(activity)
        runOnUiThread {
            WindowCompat.setDecorFitsSystemWindows(host.window, false)
            F56WheelPath.reset()
            val environment = ReflectionHelpers.getField<Any>(this, "this\$0")
            val clock = ReflectionHelpers.getField<Any>(environment, "frameClock")
            ReflectionHelpers.setField(clock, "frameDelayNanos", step * 1_000_000L)
            ReflectionHelpers.setField(mainClock, "frameDelayMillis", step)
        }
        val level = Level(Tier.MEDIUM, "stone", "stone",
            listOf(Placed("stone", 0, 0, 0), Placed("note", 0, 3, 1)),
            if (firstRevealed) listOf(Cell(0, 0)) else emptyList(), emptyList(), 0.0, 0, 0)
        setContent {
            GameScreen(level, { word, _ ->
                if (result != Trace.None) assertEquals(if (result == Trace.Bonus) "TON" else "STONE", word)
                result
            }, {})
        }
        check(points(5))
    }

    private fun ComposeUiTest.trace(points: List<Offset>) {
        mainClock.autoAdvance = false
        wheel().performTouchInput {
            down(points.first())
            points.drop(1).forEach { moveTo(it, delayMillis = 16) }
        }
        repeat(30) { mainClock.advanceTimeByFrame() }
    }

    private fun ComposeUiTest.wheel() = motionTag("wheel")

    private fun ComposeUiTest.points(count: Int): List<Offset> {
        val origin = wheel().fetchSemanticsNode().boundsInRoot.topLeft
        return (0 until count).map { motionTag("letter:$it").fetchSemanticsNode().boundsInRoot.center - origin }
    }

    private fun ComposeUiTest.selected(letters: String) = letters.indices.filter {
        motionTag("letter:$it").fetchSemanticsNode().config[SemanticsProperties.Selected]
    }

    private fun ComposeUiTest.bitmap() = onRoot().captureToImage().asAndroidBitmap()

    private fun ComposeUiTest.bitmapAfterFrame(): Bitmap {
        mainClock.advanceTimeByFrame()
        return bitmap()
    }

    private fun ComposeUiTest.drawFrame(): List<F56WheelPath.Circle> {
        bitmapAfterFrame()
        return runOnUiThread { F56WheelPath.latest() }
    }

    private fun discRadius(point: Offset, circles: List<F56WheelPath.Circle>) = circles
        .filter { it.kind == "disc" && (Offset(it.x, it.y) - point).getDistance() < 2f }
        .maxOfOrNull { it.r } ?: 0f

    private fun Bitmap.pixel(point: Offset) = getPixel(point.x.toInt(), point.y.toInt())

    private fun colorDelta(a: Int, b: Int) = listOf(0, 8, 16).maxOf {
        abs((a shr it and 255) - (b shr it and 255))
    }
}
