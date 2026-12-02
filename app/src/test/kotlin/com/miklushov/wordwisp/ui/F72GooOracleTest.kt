package com.miklushov.wordwisp.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.floor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi", shadows = [F56WheelPath::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F72GooOracleTest {
    @Test fun crossSectionsMeetTheMinimumWidth() {
        val worst = linkedMapOf<String, Pair<Float, String>>()
        val measured = mutableSetOf<Pair<String, String>>()
        captureTraces { frame ->
            frame.measure(minGrowth = .5f) { segment, profile, cap, distance ->
                val required = .8f * 2 * minOf(cap, segment.from.r, segment.to.r)
                val narrowest = profile.indices.filter {
                    axis(it) in segment.from.r..(distance - segment.to.r)
                }.minByOrNull { profile[it] } ?: return@measure
                measured += frame.event to segment.name
                val actual = profile[narrowest]
                val shortfall = required - actual
                val group = "${frame.event}/${segment.name}"
                // Each raster edge can vary by one 0.25 px sample.
                if (shortfall > .5f && shortfall > (worst[group]?.first ?: 0f)) {
                    worst[group] = shortfall to ("$frame ${segment.name}, x=${px(axis(narrowest))} px: " +
                        "${px(actual)} px wide vs ${px(required)} px required " +
                        "(r_cap=${px(cap)}, r_a=${px(segment.from.r)}, r_b=${px(segment.to.r)} px)")
                }
            }
        }
        for (witness in listOf("toward-T" to "S→cap", "toward-O" to "S→T",
            "backtrack-curve" to "O→cap", "release" to "T→cap", "fast-E" to "N→E")) {
            assertTrue("No eligible width sample for $witness; measured $measured", witness in measured)
        }
        assertTrue(worst.values.joinToString("\n") { it.second }, worst.isEmpty())
    }

    @Test fun crossSectionsHaveNoWaistAtTheJoins() {
        val worst = linkedMapOf<String, Pair<Float, String>>()
        captureTraces { frame ->
            frame.measure { segment, profile, cap, distance ->
                val boundaries = listOf(segment.from.r, distance - segment.to.r)
                for (i in 1 until profile.lastIndex) {
                    val gap = boundaries.minOf { abs(axis(i) - it) }
                    if (gap > cap) continue
                    val left = shoulder(profile, i, -1, cap) ?: continue
                    val right = shoulder(profile, i, 1, cap) ?: continue
                    val depth = minOf(profile[left], profile[right]) - profile[i]
                    val group = "${frame.event}/${segment.name}"
                    if (depth > (worst[group]?.first ?: 0f)) {
                        worst[group] = depth to ("$frame ${segment.name}, x=${px(axis(i))} px: " +
                            "${px(profile[left])} → ${px(profile[i])} → ${px(profile[right])} px " +
                            "within ${px(gap)} px of circle boundary (limit ${px(cap)} px)")
                    }
                }
            }
        }
        assertTrue(worst.values.joinToString("\n") { it.second }, worst.isEmpty())
    }

    @Test fun noBackgroundSlitBetweenOpposingAccentPixels() {
        val witnesses = linkedMapOf<String, String>()
        val directions = listOf(Triple(1, 0, 2), Triple(0, 1, 2), Triple(1, 1, 1), Triple(1, -1, 1))
        captureTraces { frame ->
            val mask = frame.mask() ?: return@captureTraces
            var count = 0
            var first = ""
            for (y in 0 until mask.height) for (x in 0 until mask.width) {
                if (mask[x, y]) continue
                for ((dx, dy, steps) in directions) {
                    val before = (1..steps).firstOrNull { mask[x - dx * it, y - dy * it] } ?: continue
                    val after = (1..steps).firstOrNull { mask[x + dx * it, y + dy * it] } ?: continue
                    if (count++ == 0) first = "${mask.point(x, y)} between " +
                        "${mask.point(x - dx * before, y - dy * before)} and ${mask.point(x + dx * after, y + dy * after)}"
                    break
                }
            }
            if (count > 0) {
                val key = if (frame.trace == "slow" && frame.number == 45) "reference-045" else frame.event
                witnesses.putIfAbsent(key, "$frame: $count slit pixels, e.g. $first")
            }
        }
        assertTrue(witnesses.values.joinToString("\n"), witnesses.isEmpty())
    }

    @Test fun visibleSelectionIsOneEightConnectedComponent() {
        val failures = mutableListOf<String>()
        var visible = 0
        captureTraces { frame ->
            val parts = frame.mask()?.components().orEmpty()
            if (parts.isNotEmpty()) visible++
            if (parts.size > 1) failures += "$frame: ${parts.size} components $parts"
        }
        assertTrue("No visible selection sampled", visible > 0)
        println("Checked $visible frames with visible selection for 8-connectivity")
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun exportLightAndDarkFrames() {
        assumeTrue("Set F72_RECORD_FRAMES=1 to export PNGs", System.getenv("F72_RECORD_FRAMES") == "1")
        val base = File("/srv/ai-kit/word tracer/.omnigent/shots/goo-base")
        for (theme in listOf("light", "dark")) {
            val dir = File(base, theme)
            check(dir.mkdirs() || dir.isDirectory)
            captureTraces(theme, dir) {}
            println("Exported slow and fast $theme traces to $dir")
        }
    }

    private fun captureTraces(theme: String = "light", dir: File? = null, verify: (Frame) -> Unit) {
        for (trace in listOf("slow", "fast")) runAndroidComposeUiTest<ComponentActivity> {
            val host = requireNotNull(activity)
            runOnUiThread {
                WindowCompat.setDecorFitsSystemWindows(host.window, false)
                F56WheelPath.reset()
            }
            val level = Level(Tier.MEDIUM, "stone", "stone",
                listOf(Placed("stone", 0, 0, 0), Placed("note", 0, 3, 1)),
                emptyList(), emptyList(), 0.0, 0, 0)
            setContent {
                CompositionLocalProvider(LocalGameSettings provides GameSettings(
                    theme = theme, sound = false, haptics = false,
                )) {
                    GameScreen(level, { _, _ -> Trace.None }, {})
                }
            }
            val wheel = motionTag("wheel")
            val bounds = wheel.fetchSemanticsNode().boundsInRoot
            val glyphs = "STONE".indices.map { motionTag("letter:$it") }
            val points = glyphs.map { it.fetchSemanticsNode().boundsInRoot.center - bounds.topLeft }
            val zero = mainClock.currentTime
            mainClock.autoAdvance = false
            var number = 0
            var finger = points.first()
            var selectedCount = 0
            var released = false
            fun record(event: String) {
                val shot = onRoot().captureToImage().asAndroidBitmap()
                assertEquals("Frame time for $trace f$number", number * 16L, mainClock.currentTime - zero)
                val selected = glyphs.map { it.fetchSemanticsNode().config[SemanticsProperties.Selected] }
                assertEquals("Selection order at $trace f$number", selected.sortedDescending(), selected)
                if (!released) selectedCount = selected.count { it }
                val frame = runOnUiThread {
                    Frame(trace, number, event, F56WheelPath.latestPath(), F56WheelPath.latest(),
                        selectedCount, bounds.topLeft, bounds.width / 300f)
                }
                if (dir != null) File(dir, "%s-%03d.png".format(Locale.ROOT, trace, number)).outputStream().use {
                    check(shot.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
                shot.recycle()
                verify(frame)
                number++
            }
            fun tick(event: String) {
                mainClock.advanceTimeByFrame()
                record(event)
            }
            fun slide(to: Offset, event: String, steps: Int) {
                val from = finger
                for (step in 1..steps) {
                    finger = from + (to - from) * (step.toFloat() / steps)
                    wheel.performTouchInput { moveTo(finger, delayMillis = 0) }
                    tick(event)
                }
            }
            record("idle")
            wheel.performTouchInput { down(finger) }
            tick("down")
            repeat(8) { tick("hold") }
            if (trace == "slow") {
                // Match F56 sequence A through the retreat to T.
                val t = points[1]
                val o = points[2]
                slide(t, "toward-T", 10)
                slide(o, "toward-O", 10)
                repeat(8) { tick("hold") }
                val along = o - t
                slide(t + along * .38f + Offset(-along.y, along.x) * .40f, "backtrack-curve", 8)
                slide(t, "backtrack-T", 8)
                repeat(12) { tick("hold") }
                assertEquals("Slow trace must backtrack to ST", 2, selectedCount)
                val center = points.reduce(Offset::plus) / points.size.toFloat()
                slide(t + (center - t) * .75f, "away-from-T", 10)
                repeat(4) { tick("away-from-T") }
            } else {
                for (i in 1..4) slide(points[i], "fast-${"STONE"[i]}", 2)
                repeat(12) { tick("fast-E") }
                assertEquals("Fast trace must select STONE", 5, selectedCount)
            }
            wheel.performTouchInput { up() }
            released = true
            repeat(24) { tick("release") }
        }
    }

    private fun Frame.measure(minGrowth: Float = 0f, verify: (Segment, FloatArray, Float, Float) -> Unit) {
        val outline = path ?: return
        val cap = circles.lastOrNull { it.kind == "tail" }
        val discs = circles.filter { it.kind == "disc" }
        val segments = discs.zipWithNext().mapIndexed { i, (from, to) ->
            Segment("${"STONE"[i]}→${"STONE"[i + 1]}", from, to, i == 0, false)
        }.toMutableList()
        val tip = discs.getOrNull(selectedCount - 1)
        if (tip != null && cap != null) {
            segments += Segment("${"STONE"[selectedCount - 1]}→cap", tip, cap, selectedCount == 1, true)
        }
        // When the finger cap is hidden, the settled cap is the reference width for links.
        val capRadius = cap?.r ?: 20.4f * unit
        for (segment in segments) {
            val (_, from, to, start, tail) = segment
            val firstRadius = (if (start) 25.5f * 1.25f else 25.5f) * unit
            val targetRadius = (if (tail) 20.4f else 25.5f) * unit
            if (from.r < minGrowth * firstRadius || to.r < minGrowth * targetRadius) continue
            val delta = Offset(to.x - from.x, to.y - from.y)
            val distance = delta.getDistance()
            if (distance <= abs(from.r - to.r)) continue
            val width = ceil(distance * samples).toInt()
            val half = ceil(maxOf(from.r, to.r, capRadius) * 2 * samples).toInt()
            val mask = raster(width, half * 2, outline) {
                translate(0f, half.toFloat())
                scale(samples, samples)
                rotate(Math.toDegrees(atan2(-delta.y, delta.x).toDouble()).toFloat())
                translate(-from.x, -from.y)
            }
            val profile = FloatArray(width) { x ->
                if (!mask[x, half - 1] && !mask[x, half]) 0f else {
                    var top = half
                    while (mask[x, top - 1]) top--
                    var bottom = half
                    while (mask[x, bottom]) bottom++
                    (bottom - top) / samples
                }
            }
            verify(segment, profile, capRadius, distance)
        }
    }

    private fun shoulder(profile: FloatArray, base: Int, direction: Int, cap: Float): Int? {
        var peak: Int? = null
        for (step in 1..(cap * samples).toInt()) {
            val index = base + direction * step
            if (index !in profile.indices || profile[index] < profile[base] - .5f) break
            if (profile[index] >= profile[base] + 1f && (peak == null || profile[index] > profile[peak])) peak = index
        }
        return peak
    }

    private fun Frame.mask(): Mask? {
        val outline = path ?: return null
        val bounds = RectF()
        @Suppress("DEPRECATION")
        outline.computeBounds(bounds, true)
        val x = floor(bounds.left + origin.x).toInt() - 2
        val y = floor(bounds.top + origin.y).toInt() - 2
        val width = ceil(bounds.right + origin.x).toInt() - x + 2
        val height = ceil(bounds.bottom + origin.y).toInt() - y + 2
        return raster(width, height, outline, x, y) { translate(origin.x - x, origin.y - y) }
    }

    private fun raster(width: Int, height: Int, path: Path, x: Int = 0, y: Int = 0,
                       transform: Canvas.() -> Unit): Mask {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            transform()
            drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
        }
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        bitmap.recycle()
        return Mask(width, height, pixels, x, y)
    }

    private class Mask(val width: Int, val height: Int, val pixels: IntArray, val x0: Int, val y0: Int) {
        operator fun get(x: Int, y: Int) = x in 0 until width && y in 0 until height && ink(y * width + x)
        fun point(x: Int, y: Int) = "(${x + x0},${y + y0})"
        private fun ink(i: Int) = Color.alpha(pixels[i]) >= 128

        fun components(): List<String> {
            val visited = BooleanArray(pixels.size)
            val queue = IntArray(pixels.size)
            val components = mutableListOf<String>()
            for (i in pixels.indices) {
                if (visited[i] || !ink(i)) continue
                visited[i] = true
                queue[0] = i
                var head = 0
                var end = 1
                while (head < end) {
                    val next = queue[head++]
                    val x = next % width
                    val y = next / width
                    for (ny in maxOf(0, y - 1)..minOf(height - 1, y + 1)) {
                        for (nx in maxOf(0, x - 1)..minOf(width - 1, x + 1)) {
                            val neighbor = ny * width + nx
                            if (visited[neighbor] || !ink(neighbor)) continue
                            visited[neighbor] = true
                            queue[end++] = neighbor
                        }
                    }
                }
                components += "$end px at ${point(i % width, i / width)}"
            }
            return components
        }
    }

    private data class Frame(
        val trace: String, val number: Int, val event: String, val path: Path?,
        val circles: List<F56WheelPath.Circle>, val selectedCount: Int, val origin: Offset, val unit: Float,
    ) {
        override fun toString() = "$trace f$number ($event)"
    }

    private data class Segment(
        val name: String, val from: F56WheelPath.Circle, val to: F56WheelPath.Circle,
        val start: Boolean, val tail: Boolean,
    )

    private fun px(value: Float) = "%.2f".format(Locale.ROOT, value)
    private fun axis(i: Int) = (i + .5f) / samples
    private val samples = 4f
}
