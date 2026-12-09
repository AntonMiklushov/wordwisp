package com.miklushov.wordwisp.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.toPixelMap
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
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt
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
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
class F59WheelVerifyTest {
    @Test fun aFastTurnOutsideTheNextDiscDoesNotSelectIt() = withWheel(188, "KEYBOARD") { points ->
        val chord = points[1] - points[0]
        val along = chord / chord.getDistance()
        val turn = points[1] - along * 22f
        val awayFromWheel = Offset(along.y, -along.x)
        val wheel = motionTag("wheel")
        wheel.performTouchInput {
            down(points[0])
            moveTo(turn, delayMillis = 8)
            moveTo(turn + awayFromWheel * 50f, delayMillis = 8)
        }
        val selection = selected("KEYBOARD")
        wheel.performTouchInput { up() }
        assertEquals("Fast right-angle turn stays 22 px from E", "K", selection)
    }

    @Test fun aDeliberateStopAfterCurvingAroundALetterSelectsIt() = withWheel(300, "STONE") { points ->
        val chord = points[1] - points[0]
        val along = chord / chord.getDistance()
        val outward = Offset(along.y, -along.x)
        val stop = points[1] + along * 8f + outward * 32f
        val approach = points[1] - along * 8f + outward * 32f
        val wheel = motionTag("wheel")
        wheel.performTouchInput {
            down(points[0])
            moveTo(points[0] + outward * 32f, delayMillis = 16)
            moveTo(approach, delayMillis = 48)
        }
        mainClock.autoAdvance = false
        wheel.performTouchInput { moveTo(stop, delayMillis = 16) }
        mainClock.advanceTimeBy(128)
        val selection = selected("STONE")
        wheel.performTouchInput { up() }
        assertEquals("Stopped for 128 ms, 33 px from T after a tangent approach", "ST", selection)
    }

    @Test fun dragDwellUsesTheVisibleDiscAllowance() = deliberateDragSelection(dwell = true)

    @Test fun dragLiftUsesTheVisibleDiscAllowance() = deliberateDragSelection(dwell = false)

    private fun deliberateDragSelection(dwell: Boolean) {
        val submitted = mutableListOf<String>()
        withWheel(319, "STONE", onSubmit = { submitted += it }) { points ->
            val radius = 27.115f
            val chord = points[1] - points[0]
            val along = chord / chord.getDistance()
            val wheel = motionTag("wheel")
            mainClock.autoAdvance = false
            val results = listOf(1.2f, 1.45f).map { factor ->
                val distance = factor * radius
                val stop = points[1] - along * distance
                wheel.performTouchInput { down(points[0]); moveTo(stop, delayMillis = 16) }
                mainClock.advanceTimeByFrame()
                assertEquals("Sweep at ${distance}px must leave only S selected", "S", selected("STONE"))
                if (dwell) mainClock.advanceTimeBy(128)
                val beforeLift = selected("STONE")
                wheel.performTouchInput { up() }
                mainClock.advanceTimeByFrame()
                distance to if (dwell) beforeLift else submitted.lastOrNull()
            }
            if (!dwell) {
                val generousDown = points[1] - along * (1.45f * radius)
                wheel.performTouchInput { down(generousDown) }
                mainClock.advanceTimeByFrame()
                assertEquals("Initial down keeps the generous target", "T", selected("STONE"))
                wheel.performTouchInput { up() }
            }
            assertEquals("${if (dwell) "128 ms dwell" else "Lift"}, distance in px and selected word: $results",
                listOf("ST", "S"), results.map { it.second })
        }
    }

    @Test fun aFastBacktrackThroughTheExpandedStartDiscDeselectsTheLastLetter() =
        withWheel(319, "STONE") { points ->
            val chord = points[0] - points[1]
            val length = chord.getDistance()
            val along = chord / length
            val outward = Offset(-along.y, along.x)
            val clearance = 31f
            val sine = clearance / length
            val cosine = sqrt(1f - sine * sine)
            val end = points[1] + (along * cosine + outward * sine) * (length * cosine + 60f)
            val wheel = motionTag("wheel")
            wheel.performTouchInput {
                down(points[0])
                moveTo(points[1])
            }
            assertEquals("ST", selected("STONE"))
            wheel.performTouchInput { moveTo(end, delayMillis = 8) }
            val selection = selected("STONE")
            wheel.performTouchInput { up() }
            assertEquals("Backtrack passes within 31 px of the 34 px start disc", "S", selection)
        }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun glyphHandoffKeepsItsSizeAndVisibilityAtBothFrameSteps() {
        val failures = mutableListOf<String>()
        for (stepMs in listOf(16L, 8L)) runAndroidComposeUiTest<ComponentActivity> {
            runOnUiThread {
                WindowCompat.setDecorFitsSystemWindows(requireNotNull(activity).window, false)
                // The Compose test clock otherwise emits a frame every 16 ms even when advanced by 8 ms.
                val environment = ReflectionHelpers.getField<Any>(this, "this\$0")
                val clock = ReflectionHelpers.getField<Any>(environment, "frameClock")
                ReflectionHelpers.setField(clock, "frameDelayNanos", stepMs * 1_000_000L)
                ReflectionHelpers.setField(mainClock, "frameDelayMillis", stepMs)
            }
            val level = Level(Tier.MEDIUM, "STONE", "STONE",
                listOf(Placed("STONE", 0, 0, 0), Placed("NOTE", 0, 3, 1)),
                emptyList(), emptyList(), 0.0, 0, 0)
            var ink = Color.Unspecified
            setContent {
                ink = rememberPalette(level.tier.ordinal).onAccent
                GameScreen(level, { word, _ -> if (word == "STONE") Trace.Grid(0) else Trace.None }, {})
            }
            val wheel = motionTag("wheel")
            val points = letterPoints(5)
            wheel.performTouchInput {
                down(points.first())
                points.drop(1).forEach { moveTo(it) }
            }
            assertEquals("STONE", selected("STONE"))
            mainClock.autoAdvance = false
            wheel.performTouchInput { up() }

            val grid = motionTag("grid").fetchSemanticsNode().layoutInfo
            val cells = (0..4).map { motionTag("cell:0:$it").fetchSemanticsNode().layoutInfo }
            val previous = IntArray(5)
            val landed = BooleanArray(5)
            val overlap = IntArray(5)
            var flightIds = emptyList<Int>()
            repeat((480 / stepMs).toInt()) {
                val time = mainClock.currentTime
                mainClock.advanceTimeByFrame()
                assertEquals(stepMs, mainClock.currentTime - time)
                val pixels = onRoot().captureToImage().toPixelMap()
                runOnUiThread {
                    val flights = grid.parentInfo!!.children().filter { node ->
                        node.layers().any { layer -> layer.translationX != 0f }
                    }
                    if (flightIds.isEmpty() && flights.size == 5) flightIds = flights.map { it.semanticsId }
                    flightIds.forEachIndexed { i, id ->
                        val flight = flights.find { it.semanticsId == id }
                        val layer = flight?.layers()?.last()
                        val inAir = layer != null && layer.alpha > .05f
                        val cell = cells[i]
                        val visible = cell.layers().all { it.alpha > .05f }
                        if (inAir && visible) overlap[i]++
                        if (flight != null && layer != null && inAir) {
                            previous[i] = pixels.inkHeight(flight.center(), ink)
                        } else if (previous[i] > 0 && !landed[i]) {
                            if (!visible) {
                                failures += "${stepMs}ms ${"STONE"[i]} blank at +${it * stepMs}ms"
                            } else {
                                val height = pixels.inkHeight(cell.center(), ink)
                                if (abs(height - previous[i]) > .20f * previous[i])
                                    failures += "${stepMs}ms ${"STONE"[i]} glyph ${previous[i]} -> ${height}px"
                                landed[i] = true
                            }
                        }
                    }
                }
            }
            assertTrue("${stepMs}ms all five letters must fly and land: ${landed.toList()}", landed.all { it })
            assertTrue("${stepMs}ms overlap by cell: ${overlap.toList()}", overlap.all { it <= 1 })
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    private fun withWheel(
        side: Int, letters: String, onSubmit: (String) -> Unit = {}, check: ComposeUiTest.(List<Offset>) -> Unit,
    ) =
        runAndroidComposeUiTest<ComponentActivity> {
            setContent {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    PlayArea(letters, side.dp, 390.dp, 48.dp, false, 0, rememberPalette(1),
                        { _, _ -> }, Modifier, null, {}) { word, _, reply ->
                        onSubmit(word)
                        reply(Trace.None)
                    }
                }
            }
            check(letterPoints(letters.length))
        }

    private fun ComposeUiTest.letterPoints(count: Int): List<Offset> {
        val origin = motionTag("wheel").fetchSemanticsNode().boundsInRoot.topLeft
        return (0 until count).map {
            motionTag("letter:$it").fetchSemanticsNode().boundsInRoot.center - origin
        }
    }

    private fun ComposeUiTest.selected(letters: String) = letters.filterIndexed { i, _ ->
        motionTag("letter:$i").fetchSemanticsNode().config[SemanticsProperties.Selected]
    }

    private fun LayoutInfo.center() = coordinates.localToRoot(Offset(width / 2f, height / 2f))

    // The glyph must show solid ink (a pixel within .09 of the ink colour, as for Lexend), or it is blank or faded
    // and measures 0. Rows then count as ink within .2 of it: wide enough for the antialiased thin bars of Golos
    // Text (the E top bar is .137), far below the background (.77 and more).
    private fun PixelMap.inkHeight(center: Offset, ink: Color): Int {
        val x = center.x.roundToInt()
        val y = center.y.roundToInt()
        fun distance(col: Int, row: Int) = this[col, row].let {
            maxOf(abs(it.red - ink.red), abs(it.green - ink.green), abs(it.blue - ink.blue))
        }
        val best = (y - 15..y + 15).associateWith { row -> (x - 15..x + 15).minOf { col -> distance(col, row) } }
        if (best.values.none { it < .09f }) return 0
        val rows = best.filterValues { it <= .2f }.keys
        return if (rows.isEmpty()) 0 else rows.max() - rows.min() + 1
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
