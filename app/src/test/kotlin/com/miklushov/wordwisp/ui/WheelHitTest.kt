package com.miklushov.wordwisp.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class WheelHitTest {
    @Test fun straightDragsSelectOnlyTheirEndpoints() = checkNonAdjacentDrags(0f)

    @Test fun bowedDragsStayWithinThePathClearance() = checkNonAdjacentDrags(-8f, 8f)

    private fun checkNonAdjacentDrags(vararg bows: Float) {
        val failures = mutableMapOf<String, MutableList<String>>()
        var checked = 0
        withWheels {
            for (from in points.indices) for (step in 2..points.size - 2) {
                val to = (from + step) % points.size
                for (bow in bows) {
                    val start = points[from]
                    val chord = points[to] - start
                    val midpoint = start + chord / 2f
                    val normal = Offset(-chord.y, chord.x) / chord.getDistance()
                    val inward = if (normal.dot(center - midpoint) >= 0f) normal else -normal
                    val path = List(13) { sample ->
                        val t = sample / 12f
                        start + chord * t + inward * (bow * 4f * t * (1f - t))
                    }
                    val actual = drag(path)
                    val endpoints = "${letters[from]}${letters[to]}"
                    val traced = actual.singleOrNull().orEmpty()
                    // Half a spacing is the midpoint between neighbors. Allow another 5% for centre rounding and touch variation.
                    val far = traced.filter { letter ->
                        val slot = letters.indexOf(letter)
                        slot < 0 || path.zipWithNext().minOf { (a, b) ->
                            distanceToSegment(points[slot], a, b)
                        } > .55f * spacing(slot)
                    }
                    val passed = if (bow == 0f) actual == listOf(endpoints)
                        else traced.startsWith(endpoints.first()) && traced.endsWith(endpoints.last()) && far.isEmpty()
                    if (!passed) failures.getOrPut(description) { mutableListOf() }
                        .add("$from→$to ($endpoints), bow=$bow dp, submitted=$actual, outside 55%=$far")
                    checked++
                }
            }
        }
        assertTrue("${failures.values.sumOf { it.size }}/$checked drags failed\n" +
            failures.entries.joinToString("\n") { (wheel, cases) -> "$wheel: ${cases.size}, e.g. ${cases.first()}" },
            failures.isEmpty())
    }

    @Test fun deliberateNearPassesSelectTheLetter() = withWheels {
        for (from in points.indices) {
            val to = (from + 1) % points.size
            val start = points[from]
            val spacing = spacing(from)
            val along = (points[to] - start) / spacing
            val outward = Offset(along.y, -along.x)
            val clearance = (.60f * baseDiscRadius - 1f) / spacing
            val projection = sqrt(1f - clearance * clearance)
            val direction = along * projection + outward * clearance
            // The far endpoint is past the target, so the segment itself must register the near pass.
            val end = start + direction * (spacing * (projection + .40f))
            assertEquals("$description $from→$to with a pass inside 60% of the visible radius",
                listOf("${letters[from]}${letters[to]}"), drag(listOf(start, end)))
        }
    }

    @Test fun singleFastMoveBetweenNeighborsSelectsBoth() = withWheels {
        for (from in points.indices) {
            val to = (from + 1) % points.size
            assertEquals("$description $from→$to in one 8 ms move",
                listOf("${letters[from]}${letters[to]}"), drag(listOf(points[from], points[to])))
        }
    }

    @Test fun returningToThePreviousLetterBacktracks() = withWheels {
        wheel.performTouchInput {
            down(points[0])
            moveTo(points[1])
            moveTo(points[2])
        }
        test.onNodeWithText(letters.take(3)).assertExists()
        wheel.performTouchInput {
            moveTo(points[1])
            up()
        }
        assertEquals(description, listOf(letters.take(2)), takeSubmissions())
    }

    @Test fun tapModeKeeps48DpLetterTargets() = withWheels(tapMode = true) {
        for (slot in points.indices) {
            val bounds = letter(slot).getUnclippedBoundsInRoot()
            assertTrue("$description slot $slot bounds: $bounds",
                bounds.right - bounds.left >= 48.dp && bounds.bottom - bounds.top >= 48.dp)
        }
        // Probe just inside the 24 dp radius at mdpi, allowing for the rounded rendered centre.
        for (edge in listOf(Offset(23.5f, 0f), Offset(-23.5f, 0f), Offset(0f, 23.5f), Offset(0f, -23.5f))) {
            wheel.performTouchInput { points.forEach { click(it + edge) } }
            test.onNodeWithTag("submit").performTouchInput { click() }
            assertEquals("$description taps offset by $edge", listOf(letters), takeSubmissions())
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun tailKeepsA35PercentNeckAtScreenEdgeDistances() {
        val failures = mutableListOf<String>()
        withWheels(sizes = 5..5, clearShuffle = true) {
            val from = points.first()
            wheel.performTouchInput { down(from) }
            val initial = frame()
            val diameter = initial.discDiameter(from, spacing(0).roundToInt())
            assertTrue("$description selected disc is visible", diameter > 0)
            val toEdge = initial.pixels.height - origin.y - from.y - 2f
            assertTrue("$description needs room for a long tail", toEdge > 3 * diameter)
            for (distance in listOf(.5f * toEdge, .75f * toEdge, toEdge)) {
                wheel.performTouchInput { moveTo(from + Offset(0f, distance)) }
                assertEquals("$description selected slots at $distance dp", listOf(0), selectedSlots())
                val shot = frame()
                val widths = (35..90 step 5).map { percent ->
                    val station = from + Offset(0f, distance * percent / 100)
                    shot.neckWidth(station, Offset(1f, 0f), diameter)
                }
                if (widths.min() < .35f * diameter)
                    failures += "$description at ${distance.roundToInt()} dp: widths=$widths, disc=$diameter px"
            }
            wheel.performTouchInput { up() }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun tailPaintsAroundTheFingerOutsideTheWheel() {
        val failures = mutableListOf<String>()
        withWheels(sizes = 5..5) {
            val finger = Offset(points.first().x, -90f)
            val before = frame()
            assertTrue("$description finger must be on screen", origin.y + finger.y in 5f..before.pixels.height - 5f)
            wheel.performTouchInput {
                down(points.first())
                moveTo(finger)
            }
            assertEquals("$description selected slots outside the wheel", listOf(0), selectedSlots())
            val after = frame()
            val newAccent = (-5..5).sumOf { y ->
                (-5..5).count { x ->
                    val at = finger + Offset(x.toFloat(), y.toFloat())
                    after.accent(at) && !before.accent(at)
                }
            }
            wheel.performTouchInput { up() }
            if (newAccent == 0) failures += "$description found 0 accent pixels around a finger 90 dp above the wheel"
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun everyBridgeKeepsA35PercentNeckIncludingOppositeLetters() {
        val failures = mutableListOf<String>()
        var checked = 0
        withWheels(tapMode = true, clearShuffle = true, hideGlyphs = true) {
            val diameters = points.indices.map { slot ->
                tap(slot)
                val diameter = frame().discDiameter(points[slot], spacing(slot).roundToInt())
                tap(slot)
                assertTrue("$description slot $slot selected disc is visible", diameter > 0)
                diameter
            }
            var narrowest = Float.POSITIVE_INFINITY
            var example = ""
            var failed = 0
            for (a in points.indices) for (b in a + 1..points.lastIndex) {
                tap(a, b)
                val shot = frame()
                val chord = points[b] - points[a]
                val normal = Offset(-chord.y, chord.x) / chord.getDistance()
                val diameter = maxOf(diameters[a], diameters[b])
                val steps = chord.getDistance().roundToInt()
                val width = (steps / 5..4 * steps / 5).minOf { step ->
                    shot.neckWidth(points[a] + chord * (step.toFloat() / steps), normal, diameter)
                }
                val ratio = width.toFloat() / diameter
                if (ratio < .35f) failed++
                if (ratio < narrowest) {
                    narrowest = ratio
                    example = "$a→$b neck=$width px, disc=$diameter px"
                }
                tap(b, a)
                checked++
            }
            if (failed > 0) failures += "$description: $failed narrow bridges, worst $example"
        }
        assertTrue("Measured $checked bridges\n${failures.joinToString("\n")}", failures.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun discDiameterFitsTheSpacingAndCoversTheGlyph() {
        val failures = mutableListOf<String>()
        var checked = 0
        withWheels(tapMode = true, sizes = 7..8) {
            var oversized = 0
            var illegible = 0
            var example = ""
            for (slot in points.indices) {
                tap(slot)
                val shot = frame()
                val at = points[slot]
                val spacing = minOf(spacing(slot), spacing((slot + points.lastIndex) % points.size))
                val diameter = shot.discDiameter(at, spacing.roundToInt())
                val glyph = shot.glyphHeight(at)
                // A single selected letter is the start disc. Allow its 25% growth and raster rounding.
                val limit = maxOf(.70f * spacing, 2.5f * baseDiscRadius + 2f)
                if (diameter > limit) oversized++
                if (glyph == 0 || diameter < glyph) illegible++
                if (slot == 0 || glyph == 0 || diameter < glyph)
                    example = "slot $slot disc=$diameter px, limit=$limit px, glyph=$glyph px"
                tap(slot)
                checked++
            }
            if (oversized > 0 || illegible > 0)
                failures += "$description: $oversized oversized, $illegible glyph-height failures, $example"
        }
        assertTrue("Measured $checked discs\n${failures.joinToString("\n")}", failures.isEmpty())
    }

    private fun withWheels(
        tapMode: Boolean = false, sizes: IntRange = 5..8, clearShuffle: Boolean = false,
        hideGlyphs: Boolean = false, check: Wheel.() -> Unit,
    ) {
        for ((width, height) in listOf(390 to 844, 360 to 640)) {
            for ((tier, letters) in Tier.entries.zip(listOf("STONE", "PLANET", "JOURNEY", "KEYBOARD"))) {
                if (letters.length !in sizes) continue
                RuntimeEnvironment.setQualifiers("en-rUS-w${width}dp-h${height}dp-port-notnight-mdpi")
                runAndroidComposeUiTest<ComponentActivity> {
                    runOnUiThread { WindowCompat.setDecorFitsSystemWindows(requireNotNull(activity).window, false) }
                    val submitted = mutableListOf<String>()
                    var palette: Palette? = null
                    val level = Level(tier, letters, letters, listOf(Placed(letters, 0, 0, 0)),
                        emptyList(), emptyList(), 0.0, 0, 0)
                    setContent {
                        CompositionLocalProvider(LocalGameSettings provides GameSettings(tapMode, sound = false, haptics = false)) {
                            val colors = rememberPalette(tier.ordinal)
                            palette = colors
                            if (clearShuffle) {
                                // Keep the shuffle control transparent so it cannot cover a measured cross-section.
                                val side = if (width == 390) 300.dp else 230.dp
                                Box(Modifier.fillMaxSize().background(colors.bg), contentAlignment = Alignment.BottomCenter) {
                                    PlayArea(letters, side, width.dp, 48.dp, false, 0,
                                        colors.copy(bg = Color.Transparent, ink = Color.Transparent,
                                            onAccent = if (hideGlyphs) Color.Transparent else colors.onAccent), { _, _ -> },
                                        Modifier, null, {}) { word, _, reply -> submitted += word; reply(Trace.None) }
                                }
                            } else GameScreen(level, { word, _ -> submitted += word; Trace.None }, {})
                        }
                    }
                    val colors = runOnIdle { requireNotNull(palette) }
                    Wheel(this, letters, "${width}×$height ${letters.length} letters", submitted, colors).check()
                }
            }
        }
    }

    private class Wheel(
        val test: ComposeUiTest, val letters: String, val description: String, val submitted: MutableList<String>,
        private val colors: Palette,
    ) {
        val wheel = test.onNodeWithTag("wheel")
        private val bounds = wheel.fetchSemanticsNode().boundsInRoot
        val baseDiscRadius = 25.5f * bounds.width / 300f
        val origin = bounds.topLeft
        val center = bounds.center - origin
        val points = letters.indices.map {
            letter(it).fetchSemanticsNode().boundsInRoot.center - origin
        }

        fun letter(slot: Int) = test.onNodeWithTag("letter:$slot", useUnmergedTree = true)

        fun selectedSlots() = points.indices.filter { letter(it).fetchSemanticsNode().config[SemanticsProperties.Selected] }

        fun spacing(slot: Int) = (points[(slot + 1) % points.size] - points[slot]).getDistance()

        fun frame() = Frame(test.onRoot().captureToImage().toPixelMap(), origin, colors)

        fun tap(vararg slots: Int) = wheel.performTouchInput { slots.forEach { click(points[it]) } }

        fun takeSubmissions() = test.runOnIdle { submitted.toList().also { submitted.clear() } }

        fun drag(path: List<Offset>): List<String> {
            wheel.performTouchInput {
                down(path.first())
                for (i in 1..path.lastIndex) moveTo(path[i], delayMillis = 8)
                up()
            }
            return takeSubmissions()
        }
    }

    private class Frame(val pixels: PixelMap, val origin: Offset, val colors: Palette) {
        fun accent(at: Offset) = matches(at, colors.accent)

        fun neckWidth(at: Offset, normal: Offset, limit: Int): Int {
            var width = 0
            var run = 0
            for (step in -limit..limit) {
                val sample = at + normal * step.toFloat()
                run = if (accent(sample)) run + 1 else 0
                width = maxOf(width, run)
            }
            return width
        }

        fun discDiameter(at: Offset, limit: Int) = (-3..3).maxOf { y ->
            val edge = (-limit..limit).filter { x -> accent(at + Offset(x.toFloat(), y.toFloat())) }
            if (edge.isEmpty()) 0 else edge.last() - edge.first() + 1
        }

        fun glyphHeight(at: Offset): Int {
            val rows = (-24..24).filter { y ->
                (-24..24).any { x -> matches(at + Offset(x.toFloat(), y.toFloat()), colors.onAccent) }
            }
            return if (rows.isEmpty()) 0 else rows.last() - rows.first() + 1
        }

        private fun matches(at: Offset, expected: Color): Boolean {
            val (x, y) = at + origin
            if (x < 0f || x >= pixels.width || y < 0f || y >= pixels.height) return false
            val actual = pixels[x.toInt(), y.toInt()]
            return maxOf(abs(actual.red - expected.red), abs(actual.green - expected.green),
                abs(actual.blue - expected.blue)) < .015f
        }
    }

    private fun Offset.dot(other: Offset) = x * other.x + y * other.y

    private fun distanceToSegment(point: Offset, start: Offset, end: Offset): Float {
        val delta = end - start
        val t = ((point - start).dot(delta) / delta.getDistanceSquared()).coerceIn(0f, 1f)
        return (point - (start + delta * t)).getDistance()
    }
}
