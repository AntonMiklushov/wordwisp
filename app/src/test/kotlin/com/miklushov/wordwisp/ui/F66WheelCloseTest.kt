package com.miklushov.wordwisp.ui

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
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
import kotlin.math.roundToInt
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
class F66WheelCloseTest {
    @Test fun liftKeepsTheDraftAfterRecedingFromAPassedLetter() = checkOuterStop(dwell = false, receding = true)

    @Test fun dwellKeepsTheDraftAfterRecedingFromAPassedLetter() = checkOuterStop(dwell = true, receding = true)

    @Test fun liftSelectsAfterApproachingTheOuterRing() = checkOuterStop(dwell = false, receding = false)

    @Test fun dwellSelectsAfterApproachingTheOuterRing() = checkOuterStop(dwell = true, receding = false)

    private fun checkOuterStop(dwell: Boolean, receding: Boolean) {
        val misses = mutableListOf<String>()
        for (step in listOf(16L, 8L)) withWheel(step) { points, submissions ->
            val target = points[1]
            val outward = (target - Offset(159.5f, 159.5f)).let { it / it.getDistance() }
            val tangent = Offset(-outward.y, outward.x)
            val radius = 25.5f * 319 / 300
            val closest = target + outward * (1.07f * radius)
            val stop = closest + tangent * (if (receding) 18f else -18f)
            val stopDistance = (stop - target).getDistance()
            check(stopDistance in radius..1.3f * radius)

            val wheel = motionTag("wheel")
            wheel.performTouchInput {
                down(points[0])
                moveTo(closest - tangent * 50f, delayMillis = step)
                if (receding) moveTo(closest, delayMillis = step)
                moveTo(stop, delayMillis = step)
            }
            mainClock.advanceTimeByFrame()
            check(selected() == "S") { "Outside sweep selected ${selected()}" }
            if (dwell) mainClock.advanceTimeBy(144)
            val held = selected()
            wheel.performTouchInput { up() }
            mainClock.advanceTimeByFrame()
            val result = if (dwell) held else submissions.single()
            val expected = if (receding) "S" else "ST"
            if (result != expected) misses += "${step}ms, stopped %.2fpx from T (limit %.2fpx), expected %s, submitted %s"
                .format(stopDistance, 1.3f * radius, expected, result)
        }
        assertTrue(misses.joinToString("\n"), misses.isEmpty())
    }

    @Test fun fingerCapDoesNotJumpAcrossAnEarlierLetterWhenTheFingerMovesOnePixel() {
        val jumps = mutableListOf<String>()
        for (step in listOf(16L, 8L)) withWheel(step) { points, _ ->
            val wheel = motionTag("wheel")
            wheel.performTouchInput {
                down(points[0])
                moveTo(points[1], delayMillis = step)
                moveTo(points[2], delayMillis = step)
            }
            mainClock.advanceTimeBy(208)
            check(selected() == "STO")
            val direction = (points[0] - points[2]).let { it / it.getDistance() }
            val caps = (40..59).map { distance ->
                val finger = points[0] + direction * distance.toFloat()
                wheel.performTouchInput { moveTo(finger, delayMillis = step) }
                mainClock.advanceTimeByFrame()
                onRoot().captureToImage()
                val cap = runOnUiThread { F56WheelPath.latest().single { it.kind == "tail" } }
                distance to Offset(cap.x, cap.y)
            }
            check(selected() == "STO")
            wheel.performTouchInput { up() }
            caps.zipWithNext().forEach { (a, b) ->
                val jump = (b.second - a.second).getDistance()
                if (jump > 8f) jumps += "${step}ms, finger ${a.first} -> ${b.first}px past S, cap ${a.second} -> ${b.second} (%.1fpx)"
                    .format(jump)
            }
        }
        assertTrue(jumps.joinToString("\n"), jumps.isEmpty())
    }

    @Test fun aCapEmergingFromTheStartDiscGrowsFromSmallOverThreeFrames() {
        val failures = mutableListOf<String>()
        for (step in listOf(16L, 8L)) withWheel(step) { points, _ ->
            val wheel = motionTag("wheel")
            wheel.performTouchInput { down(points[0]) }
            mainClock.advanceTimeBy(160)
            onRoot().captureToImage()
            wheel.performTouchInput { moveTo(points[0] + Offset(0f, 24f), delayMillis = step) }
            val radii = List((96 / step).toInt()) {
                mainClock.advanceTimeByFrame()
                onRoot().captureToImage()
                runOnUiThread { F56WheelPath.latest().singleOrNull { it.kind == "tail" }?.r ?: 0f }
            }
            wheel.performTouchInput { up() }
            val visible = radii.dropWhile { it == 0f }
            val settled = radii.last()
            if (visible.indexOfFirst { it >= settled } < 2 || visible.first() > .1f * settled ||
                visible.zipWithNext().any { (a, b) -> b < a }
            ) failures += "${step}ms, cap radii " + radii.map { "%.2f".format(it) }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun aRevealedGlyphStaysReadableWhenTapSubmitSolvesItsWordInDarkTheme() {
        val failures = mutableListOf<String>()
        for (step in listOf(16L, 8L)) withBoard(step, tap = true) { points, _, _ ->
            val cell = motionTag("cell:0:0").fetchSemanticsNode().boundsInRoot.center
            val wheel = motionTag("wheel")
            for (point in points) {
                wheel.performTouchInput { down(point); up() }
                mainClock.advanceTimeBy(128)
            }
            check(selected() == "STONE")
            val before = bitmap().greenRange(cell)
            check(before > 128) { "Revealed glyph contrast before submit: $before" }
            motionTag("submit").performClick()
            val contrasts = List((96 / step).toInt()) {
                mainClock.advanceTimeByFrame()
                bitmap().greenRange(cell)
            }
            if (contrasts.any { it < 32 }) failures += "${step}ms, contrast $before -> $contrasts"
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun aFlyingBonusDiscRemainsVisibleWhenPassingOverShuffle() {
        val failures = mutableListOf<String>()
        for (step in listOf(16L, 8L)) withBoard(step) { points, accent, _ ->
            val wheel = motionTag("wheel")
            val controls = wheel.fetchSemanticsNode().layoutInfo.parentInfo!!
            val shuffle = motionTag("shuffle").fetchSemanticsNode().boundsInRoot.center
            wheel.performTouchInput {
                down(points[1])
                moveTo(points[2], delayMillis = step)
                moveTo(points[3], delayMillis = step)
            }
            mainClock.advanceTimeBy(208)
            check(selected() == "TON")
            bitmap()
            wheel.performTouchInput { up() }
            var crossingFrames = 0
            repeat((208 / step).toInt()) { frame ->
                mainClock.advanceTimeByFrame()
                val shot = bitmap()
                val disc = runOnUiThread { controls.flyingDiscs().firstOrNull() }
                if (disc != null && disc.alpha > .99f && disc.radius > 16f &&
                    (disc.center - shuffle).getDistance() < 31f
                ) {
                    crossingFrames++
                    val probes = (-18..18).flatMap { x ->
                        (-18..18).map { y -> shuffle + Offset(x.toFloat(), y.toFloat()) }
                    }.filter {
                        (it - shuffle).getDistance() < 18f &&
                            (it - disc.center).getDistance() < .72f * disc.radius
                    }
                    val accentPixels = probes.count { abs(shot.green(it) - green(accent)) < 12 }
                    if (accentPixels < probes.size / 2)
                        failures += "${step}ms, frame ${frame + 1}: $accentPixels/${probes.size} bright disc pixels over Shuffle"
                }
            }
            check(crossingFrames > 0) { "The bonus flight must pass over Shuffle" }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun theFirstWheelGlyphStaysReadableAsItsDiscEntersInDarkTheme() {
        val failures = mutableListOf<String>()
        for (step in listOf(16L, 8L)) withBoard(step) { points, _, _ ->
            val wheel = motionTag("wheel")
            val center = motionTag("letter:0").fetchSemanticsNode().boundsInRoot.center
            val before = bitmap().greenRange(center)
            check(before > 128) { "Wheel glyph contrast before down: $before" }
            wheel.performTouchInput { down(points[0]) }
            val contrasts = List((64 / step).toInt()) {
                mainClock.advanceTimeByFrame()
                bitmap().greenRange(center)
            }
            wheel.performTouchInput { up() }
            if (contrasts.any { it < 32 }) failures += "${step}ms, press contrast $before -> $contrasts"
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun theLastLetterOfAQuickDarkTraceKeepsItsStrokesOnTheWayToTheGrid() {
        val failures = mutableListOf<String>()
        for (step in listOf(16L, 8L)) withBoard(step) { points, accent, ink ->
            val wheel = motionTag("wheel")
            val wheelTop = wheel.fetchSemanticsNode().boundsInRoot.top
            val board = motionTag("grid").fetchSemanticsNode().layoutInfo.parentInfo!!
            wheel.performTouchInput {
                down(points.first())
                points.slice(1..3).forEach { moveTo(it, delayMillis = step) }
            }
            mainClock.advanceTimeBy(160)
            check(selected() == "STON")
            wheel.performTouchInput { moveTo(points.last(), delayMillis = step) }
            mainClock.advanceTimeByFrame()
            bitmap()
            check(selected() == "STONE")
            wheel.performTouchInput { up() }

            val visibleRows = mutableListOf<Int>()
            repeat((272 / step).toInt()) {
                mainClock.advanceTimeByFrame()
                val shot = bitmap()
                val flight = runOnUiThread { board.flyingDiscs().lastOrNull() }
                if (flight != null && flight.center.y in (wheelTop - 125f)..(wheelTop - 22f)) {
                    visibleRows += (-15..15).count { y ->
                        val row = (-15..15).map { x ->
                            shot.green(flight.center + Offset(x.toFloat(), y.toFloat()))
                        }
                        row.count { abs(it - green(ink)) <= 1 } >= 2 &&
                            row.count { abs(it - green(accent)) < 12 } >= 2
                    }
                }
            }
            check(visibleRows.isNotEmpty()) { "The last letter must enter the gap above the wheel" }
            if (visibleRows.any { it < 16 }) failures += "${step}ms, readable E rows in the gap: $visibleRows"
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    private fun withBoard(
        step: Long, tap: Boolean = false, check: ComposeUiTest.(List<Offset>, Int, Int) -> Unit,
    ) =
        runAndroidComposeUiTest<ComponentActivity> {
            runOnUiThread {
                WindowCompat.setDecorFitsSystemWindows(requireNotNull(activity).window, false)
                f66SetFrameStep(step)
            }
            val level = Level(Tier.MEDIUM, "stone", "stone",
                listOf(Placed("stone", 0, 0, 0), Placed("note", 0, 3, 1)),
                if (tap) listOf(Cell(0, 0)) else emptyList(), emptyList(), 0.0, 0, 0)
            var accent = 0
            var ink = 0
            setContent {
                CompositionLocalProvider(LocalGameSettings provides GameSettings(theme = "dark",
                    tapMode = tap, sound = false, haptics = false)) {
                    val palette = rememberPalette(level.tier.ordinal)
                    accent = palette.accent.toArgb()
                    ink = palette.onAccent.toArgb()
                    GameScreen(level, { word, _ ->
                        when (word) { "STONE" -> Trace.Grid(0); "TON" -> Trace.Bonus; else -> Trace.None }
                    }, {})
                }
            }
            val points = points()
            mainClock.autoAdvance = false
            check(points, accent, ink)
        }

    private fun ComposeUiTest.bitmap() = onRoot().captureToImage().asAndroidBitmap()

    private fun green(argb: Int) = (argb shr 8) and 255

    private fun Bitmap.green(point: Offset) = green(getPixel(point.x.roundToInt(), point.y.roundToInt()))

    private fun Bitmap.greenRange(center: Offset): Int {
        val pixels = (-10..10).flatMap { dx ->
            (-10..10).map { dy -> green(center + Offset(dx.toFloat(), dy.toFloat())) }
        }
        return pixels.max() - pixels.min()
    }

    private data class Disc(val center: Offset, val radius: Float, val alpha: Float)

    @Suppress("UNCHECKED_CAST")
    private fun LayoutInfo.flyingDiscs(): List<Disc> {
        val children = javaClass.methods.first { it.name.startsWith("getChildren\$") }
            .invoke(this) as List<LayoutInfo>
        return children.mapNotNull { node ->
            val layer = node.getModifierInfo().firstNotNullOfOrNull { entry ->
                val owner = entry.extra ?: return@firstNotNullOfOrNull null
                owner.javaClass.declaredFields.firstOrNull { it.type == GraphicsLayer::class.java }
                    ?.apply { isAccessible = true }?.get(owner) as? GraphicsLayer
            } ?: return@mapNotNull null
            if (layer.translationX == 0f) return@mapNotNull null
            val center = node.coordinates.localToRoot(Offset(node.width / 2f, node.height / 2f))
            Disc(center, node.width * layer.scaleX / 2f, layer.alpha)
        }
    }

    private fun ComposeUiTest.points(): List<Offset> {
        val origin = motionTag("wheel").fetchSemanticsNode().boundsInRoot.topLeft
        return "STONE".indices.map {
            motionTag("letter:$it").fetchSemanticsNode().boundsInRoot.center - origin
        }
    }

    private fun ComposeUiTest.selected() = "STONE".filterIndexed { slot, _ ->
        motionTag("letter:$slot").fetchSemanticsNode().config[SemanticsProperties.Selected]
    }

    private fun withWheel(step: Long, check: ComposeUiTest.(List<Offset>, List<String>) -> Unit) =
        runAndroidComposeUiTest<ComponentActivity> {
            runOnUiThread {
                F56WheelPath.reset()
                f66SetFrameStep(step)
            }
            val submitted = mutableListOf<String>()
            setContent {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    PlayArea("STONE", 319.dp, 390.dp, 48.dp, false, 0, rememberPalette(1),
                        { _, _ -> }, Modifier, null, {}) { word, _, respond ->
                        submitted += word
                        respond(Trace.None)
                    }
                }
            }
            val points = points()
            mainClock.autoAdvance = false
            check(points, submitted)
        }
}

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.f66SetFrameStep(step: Long) {
    val environment = ReflectionHelpers.getField<Any>(this, "this\$0")
    val clock = ReflectionHelpers.getField<Any>(environment, "frameClock")
    ReflectionHelpers.setField(clock, "frameDelayNanos", step * 1_000_000L)
    ReflectionHelpers.setField(mainClock, "frameDelayMillis", step)
}
