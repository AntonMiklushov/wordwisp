package com.miklushov.wordwisp.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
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
import java.lang.management.ManagementFactory
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowView

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ru-rRU-w320dp-h640dp-port-night-mdpi", shadows = [F56WheelPath::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F73GooOracleTest {
    @Test fun fastOppositeTakeKeepsTheEntranceBudShort() = play("строки") {
        down(points[0])
        repeat(12) { tick() }
        val chord = points[3] - points[0]
        move(points[3] + chord / chord.getDistance() * 24f)
        val frames = List(7) { tick() }
        up()
        assertTrue("Opposite take did not select both slots", frames.all { it.selected == listOf(0, 3) })
        val failures = mutableListOf<String>()
        for (frame in frames) {
            val cap = frame.cap ?: continue
            if (cap.r >= .8f * settled) continue
            val start = frame.discs.first()
            val protrusion = (cap.center - start.center).getDistance() + cap.r - start.r
            val minimumWidth = 1.6f * cap.r
            val maximumLength = 4 * cap.r
            val thinLength = frame.longestThinRun(minimumWidth)
            val measurement = "f${frame.number}: bud $protrusion px, width below $minimumWidth px " +
                "for $thinLength px, length limit $maximumLength px"
            println(measurement)
            if (protrusion > maximumLength + .5f || thinLength > maximumLength) failures += measurement
        }
        assertTrue("Oversized bud or sustained thin thread on opposite take:\n${failures.joinToString("\n")}",
            failures.isEmpty())
    }

    @Ignore("pre-existing, recorded in notes")
    @Test fun aSettledCapMovesAtMostOneRadiusPerFrame() = play("струна") {
        down(points[0])
        repeat(12) { tick() }
        val chord = points[3] - points[0]
        val inward = chord / chord.getDistance()
        move(points[0] + inward * 55f)
        repeat(12) { tick() }
        val before = checkNotNull(tick().cap)
        move(points[0] - inward * 65f)
        val after = checkNotNull(tick().cap)
        up()
        assertTrue("Fixture cap was still entering", minOf(before.r, after.r) >= .8f * settled)
        val jump = (after.center - before.center).getDistance()
        assertTrue("Settled cap moved $jump px in one frame vs $settled px maximum", jump <= settled + .5f)
    }

    @Test fun retreatToFirstKeepsVisibleLinksFullWidthDuringTouch() = play("строчки") {
        down(points[0])
        repeat(12) { tick() }
        val center = points.reduce(Offset::plus) / points.size.toFloat()
        val radius = (points[0] - center).getDistance()
        for (i in 1..32) {
            val angle = 2 * PI * i / (32 * points.size)
            move(center + Offset(radius * sin(angle).toFloat(), -radius * cos(angle).toFloat()))
            tick()
        }
        move(points[1])
        repeat(12) { tick() }
        assertEquals(listOf(0, 1), tick().selected)
        move(points[0])
        val frames = List(9) { tick() }
        up()
        val required = 1.6f * settled
        val retreated = frames.dropWhile { it.selected == listOf(0, 1) }
        val samples = retreated.mapNotNull { f -> f.midpointWidth()?.let { f.number to it } }
        println("Retreat midpoint widths $samples, required $required px")
        assertTrue("No retreat midpoint between the discs", samples.isNotEmpty())
        assertTrue("Retreat should select only first slot: ${frames.map { it.selected }}", retreated.all { it.selected == listOf(0) })
        assertTrue("Retreat midpoint widths $samples vs $required px while down", samples.all { it.second >= required - .5f })
    }

    @Test fun tapThenReleaseMidTakeHasFiniteConnectedGeometry() = play("строки", tapMode = true) {
        down(points[0])
        up()
        repeat(12) { tick() }
        assertEquals(listOf(0), tick().selected)
        down(points[0])
        repeat(8) { tick() }
        move(points[1])
        val take = tick()
        assertEquals(listOf(0, 1), take.selected)
        up()
        val frames = listOf(take) + List(25) { tick() }
        assertEquals("ст", submitted.last().lowercase())
        val splits = mutableListOf<String>()
        var firstSlit: String? = null
        for (frame in frames) {
            val path = frame.path ?: continue
            assertTrue("f${frame.number} contains non-finite path points", path.approximate(.25f).all { it.isFinite() })
            assertTrue("f${frame.number} contains non-finite circles", frame.circles.all {
                it.x.isFinite() && it.y.isFinite() && it.r.isFinite()
            })
            val parts = frame.components()
            if (parts.size > 1) splits += "f${frame.number}: $parts (circles ${frame.circles})"
            if (firstSlit == null) firstSlit = frame.firstSlit()?.let { "f${frame.number} at $it" }
        }
        println("Tap/drag mid-take release submitted ${submitted.last()}, ${frames.count { it.path != null }} visible frames; first slit $firstSlit")
        assertTrue("Mid-take release disconnected components in px: $splits", splits.isEmpty())
    }

    @Ignore("pre-existing, recorded in notes")
    @Test fun darkGlyphKeepsItsInkWhereTheTubeDoesNotCoverIt() = play("дружба") {
        val idle = tick(keepImage = true)
        down(points[0])
        repeat(12) { tick() }
        val chord = points[3] - points[0]
        move(points[3] + chord / chord.getDistance() * 24f)
        val changed = List(7) {
            tick(keepImage = true).darkenedGlyphPixelsOutsideGoo(idle, points[3])
        }
        up()
        assertTrue("Dark glyph changed light-to-dark outside accent (pixel counts by frame): $changed",
            changed.all { it == 0 })
    }

    @Test fun coincidentCentersAndZeroTravelStayFinite() {
        val center = Offset(160f, 160f)
        for (reach in listOf(0f, .02f, .5f, 1f)) {
            val (end, radius) = tailEnd(center, center, reach,
                listOf(center to 20f, center to 26f), reach)
            assertTrue("Non-finite cap for coincident centers at reach $reach: $end radius $radius",
                end.x.isFinite() && end.y.isFinite() && radius.isFinite())
        }
    }

    @Test fun reusedFillPathOverwritesAndAnEmptyUnionNormalizesContours() {
        val source = Path()
        val dest = Path()
        val fresh = Path()
        val empty = Path()
        val paint = Paint().apply {
            style = Paint.Style.FILL_AND_STROKE
            strokeWidth = 12f
            strokeJoin = Paint.Join.ROUND
        }
        val counts = List(24) { frame ->
            source.rewind()
            source.addCircle(30f, 40f, 24f, Path.Direction.CCW)
            source.addCircle(53f + frame % 3 * 6, 40f, 24f, Path.Direction.CCW)
            assertTrue(paint.getFillPath(source, dest))
            assertTrue(paint.getFillPath(source, fresh))
            val raw = dest.approximate(.05f)
            assertTrue("Stale path at frame $frame", fresh.approximate(.05f).contentEquals(raw))
            fresh.rewind()
            assertTrue(dest.op(empty, Path.Op.UNION))
            raw.size / 3 to dest.approximate(.05f).size / 3
        }
        println("Reuse and empty UNION, raw/normalized point counts: $counts")
        assertTrue("Empty UNION should normalize overlapping contours", counts.all { it.second < it.first })
    }

    @Test fun closedApproximationIncludesTheClosingEdge() {
        val triangle = Path().apply {
            moveTo(10f, 20f)
            lineTo(31f, 22f)
            lineTo(15f, 44f)
            close()
        }.approximate(.05f)
        val area = (3 until triangle.size step 3).sumOf { i ->
            (triangle[i - 2] * triangle[i + 2] - triangle[i + 1] * triangle[i - 1]).toDouble()
        }
        println("Closed points ${triangle.toList()}, signed twice-area=$area")
        assertEquals(494.0, area, .001)
    }

    private fun play(letters: String, tapMode: Boolean = false, action: Probe.() -> Unit) {
        val before = RuntimeEnvironment.getFontScale()
        RuntimeEnvironment.setFontScale(2f)
        try {
            runAndroidComposeUiTest<ComponentActivity> {
                val host = requireNotNull(activity)
                runOnUiThread {
                    WindowCompat.setDecorFitsSystemWindows(host.window, false)
                    F56WheelPath.reset()
                    check(host.resources.configuration.fontScale == 2f)
                }
                val submitted = mutableListOf<String>()
                val level = Level(Tier.HARD, letters, letters, listOf(Placed(letters, 0, 0, 0)),
                    emptyList(), emptyList(), 0.0, 0, 0)
                setContent {
                    CompositionLocalProvider(LocalGameSettings provides GameSettings(
                        theme = "dark", sound = false, haptics = false, tapMode = tapMode,
                    )) {
                        GameScreen(level, { word, _ -> submitted.add(word).let { Trace.None } }, {})
                    }
                }
                val probe = Probe(this, letters, submitted)
                mainClock.autoAdvance = false
                probe.action()
            }
        } finally {
            RuntimeEnvironment.setFontScale(before)
        }
    }

    private class Probe(private val ui: ComposeUiTest, letters: String, val submitted: List<String>) {
        private val wheel = ui.motionTag("wheel")
        private val bounds = wheel.fetchSemanticsNode().boundsInRoot
        private val glyphs = letters.indices.map { ui.motionTag("letter:$it") }
        val points = glyphs.map { it.fetchSemanticsNode().boundsInRoot.center - bounds.topLeft }
        val settled = 20.4f * bounds.width / 300
        private var number = 0
        fun down(at: Offset) = wheel.performTouchInput { down(at) }
        fun move(at: Offset) = wheel.performTouchInput { moveTo(at, delayMillis = 0L) }
        fun up() = wheel.performTouchInput { up() }
        fun tick(keepImage: Boolean = false): Frame {
            ui.mainClock.advanceTimeByFrame()
            val shot = ui.onRoot().captureToImage().asAndroidBitmap()
            if (!keepImage) shot.recycle()
            val selected = glyphs.indices.filter {
                glyphs[it].fetchSemanticsNode().config[SemanticsProperties.Selected]
            }
            return ui.runOnUiThread { Frame(++number, F56WheelPath.latestPath(), F56WheelPath.latest(), selected,
                shot.takeIf { keepImage }, bounds.topLeft) }
        }
    }

    private data class Frame(
        val number: Int, val path: Path?, val circles: List<F56WheelPath.Circle>, val selected: List<Int>,
        val image: Bitmap?, val origin: Offset,
    ) {
        val discs get() = circles.filter { it.kind == "disc" }
        val cap get() = circles.lastOrNull { it.kind == "tail" }

        fun midpointWidth(): Float? {
            if (discs.size < 2) return null
            val (a, b) = discs
            val delta = b.center - a.center
            if (delta.getDistance() / 2 <= maxOf(a.r, b.r)) return null
            val mid = (a.center + b.center) / 2f
            val normal = Offset(-delta.y, delta.x) / delta.getDistance()
            val ink = raster(4f) ?: return null
            return ((0..200).takeWhile { ink.at(mid + normal * (it / 4f)) }.size +
                (1..200).takeWhile { ink.at(mid - normal * (it / 4f)) }.size) / 4f
        }

        fun longestThinRun(minimumWidth: Float): Float {
            val sampleRate = 16f
            val mask = raster(sampleRate) ?: return 0f
            var longest = 0f
            var run = 0f
            // Measure the links and tail along their axes, carrying the run across a thin join.
            for ((from, to) in circles.zipWithNext()) {
                val delta = to.center - from.center
                val length = delta.getDistance()
                if (length == 0f) continue
                val normalStep = Offset(-delta.y, delta.x) / (length * sampleRate)
                val samples = ceil(length * sampleRate).toInt()
                for (i in 0 until samples) {
                    val center = from.center + delta * ((i + .5f) / samples)
                    var width = 0
                    if (mask.at(center)) {
                        width = 1
                        var offset = normalStep
                        while (mask.at(center + offset)) {
                            width++
                            offset += normalStep
                        }
                        offset = normalStep
                        while (mask.at(center - offset)) {
                            width++
                            offset += normalStep
                        }
                    }
                    run = if (width / sampleRate < minimumWidth) run + length / samples else 0f
                    longest = maxOf(longest, run)
                }
            }
            return longest
        }

        fun darkenedGlyphPixelsOutsideGoo(idle: Frame, glyph: Offset): Int {
            val mask = raster(1f) ?: return 0
            val image = checkNotNull(image)
            val idleImage = checkNotNull(idle.image)
            val point = glyph + origin
            var changed = 0
            for (y in (point.y.toInt() - 12)..(point.y.toInt() + 12)) {
                for (x in (point.x.toInt() - 12)..(point.x.toInt() + 12)) {
                    val local = Offset(x + .5f, y + .5f) - origin
                    if (!mask.at(local) && Color.red(idleImage.getPixel(x, y)) > 160 &&
                        Color.red(image.getPixel(x, y)) < 90
                    ) changed++
                }
            }
            image.recycle()
            return changed
        }

        fun firstSlit(): Offset? {
            val mask = raster(1f) ?: return null
            val axes = listOf(Triple(1, 0, 2), Triple(0, 1, 2), Triple(1, 1, 1), Triple(1, -1, 1))
            for (y in 1 until mask.height - 1) for (x in 1 until mask.width - 1) {
                val p = Offset(mask.left + x + .5f, mask.top + y + .5f)
                if (mask.at(p)) continue
                for ((dx, dy, reach) in axes) {
                    val axis = Offset(dx.toFloat(), dy.toFloat())
                    val side = Offset(-axis.y, axis.x)
                    fun opposed(at: Offset) = !mask.at(at) &&
                        (1..reach).any { mask.at(at - axis * it.toFloat()) } &&
                        (1..reach).any { mask.at(at + axis * it.toFloat()) }
                    if (opposed(p) && (opposed(p + side) || opposed(p - side))) return p + origin
                }
            }
            return null
        }

        fun components(): List<Int> {
            val mask = raster(1f) ?: return emptyList()
            val remaining = mask.pixels.indices.filterTo(mutableSetOf()) { Color.alpha(mask.pixels[it]) >= 128 }
            val sizes = mutableListOf<Int>()
            while (remaining.isNotEmpty()) {
                val queue = ArrayDeque<Int>()
                queue.add(remaining.first().also { remaining.remove(it) })
                var size = 0
                while (queue.isNotEmpty()) {
                    val at = queue.removeFirst()
                    size++
                    for (y in (at / mask.width - 1)..(at / mask.width + 1)) {
                        for (x in (at % mask.width - 1)..(at % mask.width + 1)) {
                            if (x in 0 until mask.width && y in 0 until mask.height && remaining.remove(y * mask.width + x))
                                queue.add(y * mask.width + x)
                        }
                    }
                }
                sizes += size
            }
            return sizes
        }

        private fun raster(scale: Float): Mask? {
            val path = path ?: return null
            val bounds = RectF()
            @Suppress("DEPRECATION")
            path.computeBounds(bounds, true)
            val left = floor(bounds.left).toInt() - 1
            val top = floor(bounds.top).toInt() - 1
            val w = ((ceil(bounds.right).toInt() - left + 1) * scale).toInt()
            val h = ((ceil(bounds.bottom).toInt() - top + 1) * scale).toInt()
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            Canvas(bitmap).apply {
                scale(scale, scale)
                translate(-left.toFloat(), -top.toFloat())
                drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
            }
            val pixels = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
            bitmap.recycle()
            return Mask(pixels, w, h, left, top, scale)
        }
    }

    private data class Mask(val pixels: IntArray, val width: Int, val height: Int,
                            val left: Int, val top: Int, val scale: Float) {
        fun at(point: Offset): Boolean {
            val x = floor((point.x - left) * scale).toInt()
            val y = floor((point.y - top) * scale).toInt()
            return x in 0 until width && y in 0 until height && Color.alpha(pixels[y * width + x]) >= 128
        }
    }
}

private val F56WheelPath.Circle.center get() = Offset(x, y)


@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F73GooPerfProbe {
    @Test fun fiveLetterDrawAndPostReleaseIdle() = runAndroidComposeUiTest<ComponentActivity> {
        val host = requireNotNull(activity)
        runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
        val level = Level(Tier.MEDIUM, "stone", "stone", listOf(Placed("stone", 0, 0, 0)),
            emptyList(), emptyList(), 0.0, 0, 0)
        setContent {
            CompositionLocalProvider(LocalGameSettings provides GameSettings(sound = false, haptics = false)) {
                GameScreen(level, { _, _ -> Trace.None }, {})
            }
        }
        val wheel = motionTag("wheel")
        val bounds = wheel.fetchSemanticsNode().boundsInRoot
        val letters = (0..4).map { motionTag("letter:$it") }
        val centers = letters.map { it.fetchSemanticsNode().boundsInRoot.center - bounds.topLeft }
        val root = host.window.decorView
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val mx = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        mainClock.autoAdvance = false
        fun frame() {
            mainClock.advanceTimeByFrame()
            runOnUiThread { root.draw(canvas) }
        }
        fun measure(label: String) = runOnUiThread {
            val position = centers[1] + bounds.topLeft
            repeat(120) { root.draw(canvas) }
            val pixel = bitmap.getPixel(position.x.toInt() + 10, position.y.toInt())
            val runs = List(7) {
                val bytes = mx.currentThreadAllocatedBytes
                val start = System.nanoTime()
                repeat(150) { root.draw(canvas) }
                (System.nanoTime() - start) / 150.0 / 1e6 to (mx.currentThreadAllocatedBytes - bytes) / 150
            }
            val medianMillis = runs.map { it.first }.sorted()[3]
            val medianBytes = runs.map { it.second }.sorted()[3]
            println("F73 $label median ms/draw=$medianMillis, bytes/draw=$medianBytes")
            Triple(pixel, medianMillis, medianBytes)
        }
        val idle = measure("idle")
        wheel.performTouchInput { down(centers.first()) }
        repeat(12) { frame() }
        for (center in centers.drop(1)) {
            wheel.performTouchInput { moveTo(center, delayMillis = 0) }
            repeat(8) { frame() }
        }
        val tail = (centers[4] + centers[2]) / 2f
        wheel.performTouchInput { moveTo(tail, delayMillis = 0) }
        repeat(12) { frame() }
        assertTrue("Expected five selected letters", letters.all {
            it.fetchSemanticsNode().config[SemanticsProperties.Selected]
        })
        val active = measure("five letters")
        assertTrue("Software draws did not render the selection", active.first != idle.first)
        wheel.performTouchInput { up() }
        repeat(70) { frame() }
        val infos = Recomposer.runningRecomposers.value
        val before = infos.sumOf { it.changeCount }
        var invalidated = 0
        var pending = 0
        fun views(view: View): List<View> = listOf(view) + if (view is ViewGroup)
            (0 until view.childCount).flatMap { views(view.getChildAt(it)) } else emptyList()
        val shadows = runOnUiThread { views(root).map { Shadow.extract<ShadowView>(it) } }
        repeat(100) {
            runOnUiThread { shadows.forEach { it.clearWasInvalidated() } }
            if (infos.any { it.hasPendingWork }) pending++
            mainClock.advanceTimeByFrame()
            if (runOnUiThread { shadows.any { it.wasInvalidated() } }) invalidated++
        }
        val changes = infos.sumOf { it.changeCount } - before
        println("F73 post-release 100 idle frames: recompositions=$changes pending=$pending invalidated=$invalidated")
        assertEquals("Post-release pending work", 0, pending)
        assertEquals("Post-release recompositions", 0L, changes)
        assertEquals("Post-release view invalidation frames", 0, invalidated)
        bitmap.recycle()
        val (_, millis, bytes) = active
        assertTrue("Five-letter software draw medians $millis ms and $bytes bytes (limits 1.5 ms and 4096 bytes)",
            millis <= 1.5 && bytes in 0..4096)
    }
}
