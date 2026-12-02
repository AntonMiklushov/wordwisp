package com.miklushov.wordwisp.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
import kotlin.math.roundToInt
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
class F68WheelScopeTest {
    @Test fun capStaysContinuousWhenPassingThroughAnEarlierSelection() = withBoard {
        val wheel = motionTag("wheel")
        val points = points(5)
        var finger = points[0]
        fun move(position: Offset) {
            wheel.performTouchInput { moveTo(position, delayMillis = 0) }
            mainClock.advanceTimeByFrame()
            onRoot().captureToImage()
            finger = position
        }
        fun glide(to: Offset) {
            val from = finger
            for (frame in 1..6) move(from + (to - from) * (frame / 6f))
        }
        wheel.performTouchInput { down(finger) }
        mainClock.advanceTimeBy(112)
        glide(points[1])
        glide(points[2])
        mainClock.advanceTimeBy(112)
        val towardStart = (points[0] - points[2]).let { it / it.getDistance() }
        glide(points[0] - towardStart * 8f)
        val samples = (-7..8).map { dx ->
            move(points[0] + towardStart * dx.toFloat())
            runOnUiThread {
                val cap = F56WheelPath.latest().single { it.kind == "tail" }
                Offset(cap.x, cap.y)
            }
        }
        val selection = (0..4).filter {
            motionTag("letter:$it").fetchSemanticsNode().config[SemanticsProperties.Selected]
        }
        wheel.performTouchInput { up() }
        assertEquals(listOf(0, 1, 2), selection)
        val jumps = samples.zipWithNext { from, to -> (from - to).getDistance() }
        assertTrue("With 1 px finger steps across the first letter, cap steps were $jumps", jumps.max() <= 8f)
    }

    @Test fun quickGridFlightDoesNotShrinkThenSwellAgain() {
        val failures = mutableListOf<String>()
        for (step in listOf(16L, 8L)) withBoard(step = step) {
            val wheel = motionTag("wheel")
            val points = points(5)
            val board = motionTag("grid").fetchSemanticsNode().layoutInfo.parentInfo!!
            wheel.performTouchInput { down(points.first()) }
            mainClock.advanceTimeBy(112)
            for (point in points.drop(1)) {
                wheel.performTouchInput { moveTo(point, delayMillis = 0) }
                mainClock.advanceTimeByFrame()
                onRoot().captureToImage()
            }
            wheel.performTouchInput { up() }
            val diameters = mutableListOf<Float>()
            var previousY = Float.POSITIVE_INFINITY
            repeat((416L / step).toInt()) {
                mainClock.advanceTimeByFrame()
                onRoot().captureToImage()
                runOnUiThread {
                    val flights = board.children().filter { item -> item.layers().any { it.translationX != 0f } }
                    if (flights.size != 5 && previousY.isInfinite()) return@runOnUiThread
                    val last = flights.lastOrNull() ?: return@runOnUiThread
                    val layer = last.layers().first { it.translationX != 0f }
                    val y = last.coordinates.localToRoot(Offset(last.width / 2f, last.height / 2f)).y
                    if (layer.alpha > .99f && y < previousY - .05f) {
                        diameters += last.width * layer.scaleX
                        previousY = y
                    }
                }
            }
            check(diameters.size >= 10) { "Expected to observe the last letter in motion, got $diameters" }
            var peak = 0f
            var trough = Float.POSITIVE_INFINITY
            var rebound = 0f
            for (diameter in diameters) {
                if (diameter > peak && trough.isInfinite()) peak = diameter
                if (peak - diameter >= 4f) trough = minOf(trough, diameter)
                rebound = maxOf(rebound, diameter - trough)
            }
            if (rebound > 4f) failures += "${step}ms rebound $rebound px, visible diameters $diameters"
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun theFirstBonusLetterIsReadableAsItLeavesTheWheel() {
        val failures = mutableListOf<String>()
        for (step in listOf(16L, 8L)) withBoard(step = step) {
            val wheel = motionTag("wheel")
            val points = points(5)
            val at = motionTag("letter:1").fetchSemanticsNode().boundsInRoot.center
            fun darkStrokePixels(): Int {
                val frame = onRoot().captureToImage().asAndroidBitmap()
                val x = at.x.roundToInt()
                val y = at.y.roundToInt()
                return (x - 8..x + 8).sumOf { col ->
                    (y - 11..y + 11).count { row -> android.graphics.Color.green(frame.getPixel(col, row)) < 100 }
                }
            }
            wheel.performTouchInput { down(points[1]) }
            for (slot in listOf(2, 3)) {
                mainClock.advanceTimeBy(112)
                wheel.performTouchInput { moveTo(points[slot], delayMillis = 0) }
            }
            mainClock.advanceTimeBy(128)
            val before = darkStrokePixels()
            check(before >= 80) { "Missing settled T glyph before release: $before dark pixels" }
            wheel.performTouchInput { up() }
            val departure = List((48 / step).toInt()) {
                mainClock.advanceTimeByFrame()
                darkStrokePixels()
            }
            if (departure.any { it < before / 2 }) {
                failures += "${step}ms, first bonus letter dark pixels: $before before release, $departure at departure"
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun tapSubmitAffordanceDoesNotFadeOutAfterASuccess() = withBoard(tapMode = true) {
        val wheel = motionTag("wheel")
        val submit = motionTag("submit")
        val idleText = submit.fetchSemanticsNode().config[SemanticsProperties.Text].single().text
        points(5).forEach { position ->
            wheel.performTouchInput { down(position); up() }
            mainClock.advanceTimeByFrame()
        }
        assertEquals("STONE", submit.fetchSemanticsNode().config[SemanticsProperties.Text].single().text)
        submit.performTouchInput { down(center); up() }
        mainClock.advanceTimeBy(144)
        onRoot().captureToImage()
        val node = submit.fetchSemanticsNode()
        val text = node.config[SemanticsProperties.Text].single().text
        val opacity = runOnUiThread { node.layoutInfo.layers().fold(1f) { a, b -> a * b.alpha } }
        assertTrue("The $idleText control has faded to $opacity alpha and still says $text",
            text == idleText || opacity >= .35f)
    }

    @Test fun aRecedingSwipeDoesNotAppendTheNeighbourOnLift() = runAndroidComposeUiTest<ComponentActivity> {
        val submitted = mutableListOf<String>()
        setContent {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                PlayArea("KEYBOARD", 319.dp, 390.dp, 48.dp, false, 0, rememberPalette(1),
                    { _, _ -> }, Modifier, null, {}) { word, _, reply ->
                    submitted += word
                    reply(Trace.None)
                }
            }
        }
        val wheel = motionTag("wheel")
        val start = points(8)[1]
        mainClock.autoAdvance = false
        // The Y on this wheel is on the right of the horizontal diameter.
        wheel.performTouchInput {
            down(start)
            moveTo(Offset(294f, 109.5f), delayMillis = 0)
            moveTo(Offset(294f, 159.5f), delayMillis = 0)
            moveTo(Offset(294f, 172.9f), delayMillis = 0)
        }
        mainClock.advanceTimeByFrame()
        assertEquals(false, motionTag("letter:2").fetchSemanticsNode().config[SemanticsProperties.Selected])
        wheel.performTouchInput { up() }
        mainClock.advanceTimeByFrame()
        assertTrue("The receding swipe unexpectedly submitted $submitted", submitted.none { 'Y' in it })
    }

    private fun withBoard(step: Long = 16, tapMode: Boolean = false, check: ComposeUiTest.() -> Unit) =
        runAndroidComposeUiTest<ComponentActivity> {
            runOnUiThread {
                WindowCompat.setDecorFitsSystemWindows(requireNotNull(activity).window, false)
                val environment = ReflectionHelpers.getField<Any>(this, "this\$0")
                val clock = ReflectionHelpers.getField<Any>(environment, "frameClock")
                ReflectionHelpers.setField(clock, "frameDelayNanos", step * 1_000_000L)
                ReflectionHelpers.setField(mainClock, "frameDelayMillis", step)
                F56WheelPath.reset()
            }
            val level = Level(Tier.MEDIUM, "stone", "stone",
                listOf(Placed("stone", 0, 0, 0), Placed("note", 0, 3, 1)),
                emptyList(), emptyList(), 0.0, 0, 0)
            setContent {
                CompositionLocalProvider(LocalGameSettings provides GameSettings(theme = "light", tapMode = tapMode,
                    sound = false, haptics = false)) {
                    GameScreen(level, { word, _ ->
                        when (word) {
                            "STONE" -> Trace.Grid(0)
                            "TON" -> Trace.Bonus
                            else -> Trace.None
                        }
                    }, {})
                }
            }
            mainClock.autoAdvance = false
            check()
        }

    private fun ComposeUiTest.points(count: Int): List<Offset> {
        val origin = motionTag("wheel").fetchSemanticsNode().boundsInRoot.topLeft
        return List(count) { motionTag("letter:$it").fetchSemanticsNode().boundsInRoot.center - origin }
    }

    @Suppress("UNCHECKED_CAST")
    private fun LayoutInfo.children(): List<LayoutInfo> =
        javaClass.methods.first { it.name.startsWith("getChildren\$") }.invoke(this) as List<LayoutInfo>

    private fun LayoutInfo.layers(): List<GraphicsLayer> = getModifierInfo().mapNotNull { entry ->
        val owner = entry.extra ?: return@mapNotNull null
        owner.javaClass.declaredFields.firstOrNull { it.type == GraphicsLayer::class.java }
            ?.apply { isAccessible = true }?.get(owner) as? GraphicsLayer
    }.distinct()
}
