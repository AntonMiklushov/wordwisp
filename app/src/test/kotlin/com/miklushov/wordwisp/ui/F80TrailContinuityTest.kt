package com.miklushov.wordwisp.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.PathMeasure
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ru-rRU-w320dp-h640dp-port-night-mdpi", shadows = [F56WheelPath::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F80TrailContinuityTest {
    private val owner = listOf(1, 0, 3, 2)
    private val ink = F72GooOracleTest()

    @Test fun oneUnitMovesKeepTheSettledFillContinuous() {
        val reports = listOf(
            sweep("owner", "олбнал", owner,
                horizontal(0..78, -20, 0, 20, 40) + horizontal(35..110, 64, 90) +
                    vertical(-20..90, 40, 62)),
            sweep("zigzag", "строчки", listOf(0, 3, 1, 5, 2, 6, 4),
                horizontal(-85..25, -10, 15, 40, 65) + vertical(-45..70, -45)),
            sweep("triangle", "строки", listOf(0, 2, 4),
                horizontal(-90..10, -5, 20, 45, 58) + vertical(-55..65, -40)),
        )
        assertTrue(reports.joinToString("\n") { it.first }, reports.all { it.second <= 4f })
    }

    @Test fun settledPictureIsIndependentOfApproach() = play("олбнал") { trace ->
        trace.select(owner)
        val differences = listOf(Offset(38f, 3f), Offset(73f, -20f), Offset(40f, -18f)).map { target ->
            trace.at(target - Offset(18f, 0f))
            val left = trace.at(target)
            trace.at(target + Offset(0f, 18f))
            val below = trace.at(target)
            val changed = left.mask.indices.count { left.mask[it] != below.mask[it] }
            "$target: $changed different alpha pixels" to changed
        }
        val report = "F80 history: " + differences.joinToString { it.first }
        println(report)
        assertTrue(report, differences.all { it.second == 0 })
    }

    @Test fun settledOwnerFoldHasNoSharpInnerCorner() = play("олбнал") { trace ->
        trace.select(owner)
        var worst = Corner()
        var location = ""
        var checked = 0
        var fallbackFrames = 0
        val positions = horizontal(40..78, -20) + horizontal(20..70, 0, 20, 40)
        for (position in positions.flatten()) {
            val frame = trace.at(position)
            val reading = ownerCorner(frame.path, trace.unit, "F80 finger $position",
                { frame.cap?.covers(it) == true }, frame::inkAt)
            checked += reading.checked
            if (reading.raster) fallbackFrames++
            if (reading.excess > worst.excess) {
                worst = reading
                val method = if (reading.raster) "raster" else "native"
                location = "finger $position, corner ${trace.units(reading.point)}, ${fmt(abs(reading.turn))}° $method turn"
            }
        }
        val report = "F80 owner inner corner: ${fmt(worst.excess)}° excess vs ${fmt(cornerLimit)}° " +
            "($location, $checked turns, $fallbackFrames raster frames)"
        println(report)
        assertTrue(report, worst.excess <= cornerLimit)
    }

    @Test fun cornerControlsWithAndWithoutNativeUnion() {
        for (forceFailure in listOf(false, true)) for (sharp in listOf(false, true)) {
            val path = Path().apply {
                addCircle(28f, 28f, 25f, Path.Direction.CW)
                if (sharp) addRect(19f, 19f, 37f, 37f, Path.Direction.CCW)
                else addCircle(28f, 28f, 9f, Path.Direction.CCW)
            }
            val label = "F80 control ${if (sharp) "square hole" else "round hole"}, forced UNION failure=$forceFailure"
            val bitmap = Bitmap.createBitmap(56, 56, Bitmap.Config.ARGB_8888)
            try {
                Canvas(bitmap).drawPath(path, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG))
                val reading = ownerCorner(path, 1f, label, { false },
                    { bitmap.getPixel(it.x.toInt(), it.y.toInt()).ushr(24) >= 128 },
                    { !forceFailure && it.op(Path(), Path.Op.UNION) })
                println("$label: ${fmt(reading.excess)}° excess, ${reading.checked} turns, raster=${reading.raster}")
                assertEquals(label, forceFailure, reading.raster)
                assertEquals(label, sharp, reading.excess > cornerLimit)
            } finally {
                bitmap.recycle()
            }
        }
        val empty = org.junit.Assert.assertThrows(IllegalStateException::class.java) {
            ownerCorner(Path(), 1f, "F80 empty control", { false }, { false }, { false })
        }
        assertTrue(empty.message, empty.message?.contains("unmeasured") == true)
        println(empty.message)
    }

    private val cornerLimit = 12.0
    private data class Corner(val excess: Double = 0.0, val turn: Double = 0.0,
                              val point: Offset = Offset.Zero, val checked: Int = 0, val raster: Boolean = false)

    private fun ownerCorner(
        path: Path, unit: Float, label: String, ignored: (Offset) -> Boolean, inkAt: (Offset) -> Boolean,
        union: (Path) -> Boolean = { it.op(Path(), Path.Op.UNION) },
    ): Corner {
        var worst = Corner()
        val outline = Path(path)
        if (!union(outline)) {
            val checked = measureRenderedTrailTurns(path, label, unit) { turn, excess, point ->
                if (turn < 0 && excess > worst.excess && !ignored(point)) worst = Corner(excess, turn, point)
            }
            return worst.copy(checked = checked, raster = true)
        }
        var checked = 0
        val edgePixel = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(edgePixel)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        fun onEdge(point: Offset): Boolean {
            edgePixel.eraseColor(0)
            canvas.save()
            canvas.translate(.5f, .5f)
            canvas.scale(4f, 4f)
            canvas.translate(-point.x, -point.y)
            canvas.drawPath(path, paint)
            canvas.restore()
            return edgePixel.getPixel(0, 0).ushr(24) in 8..247
        }
        val span = .125f * unit
        val measure = PathMeasure(outline, true)
        val tangents = Array(4) { FloatArray(2) }
        val p = FloatArray(2)
        val q = FloatArray(2)
        try {
            do {
                val length = measure.length
                if (length < 4 * span) continue
                var distance = 0f
                while (distance < length) {
                    for (i in tangents.indices) {
                        val at = (distance + i * span) % length
                        check(measure.getPosTan(at, null, tangents[i])) { "$label unmeasured: no native tangent" }
                    }
                    val turn = angle(tangents[1], tangents[2])
                    // A round hole turns at a steady rate even when its radius is small.
                    val excess = abs(turn) - maxOf(abs(angle(tangents[0], tangents[1])),
                        abs(angle(tangents[2], tangents[3])))
                    if (excess > worst.excess) {
                        check(measure.getPosTan((distance + span) % length, p, null)) { "$label unmeasured: no native position" }
                        check(measure.getPosTan((distance + 2 * span) % length, q, null)) { "$label unmeasured: no native position" }
                        val point = Offset(p[0], p[1])
                        val normal = Offset(-tangents[1][1], tangents[1][0]) * (1.5f * unit)
                        val plus = inkAt(point + normal)
                        val minus = inkAt(point - normal)
                        // A turn toward the empty side is concave. Require an actual edge on both sides.
                        if (!ignored(point) && plus != minus && (if (plus) turn < 0 else turn > 0) &&
                            onEdge(point) && onEdge(Offset(q[0], q[1]))) {
                            worst = Corner(excess, turn, point)
                        }
                    }
                    checked++
                    distance += span / 2
                }
            } while (measure.nextContour())
        } finally {
            edgePixel.recycle()
        }
        check(checked > 0) { "$label unmeasured: no native outline" }
        return worst.copy(checked = checked)
    }

    private fun angle(a: FloatArray, b: FloatArray) = Math.toDegrees(
        atan2(a[0] * b[1] - a[1] * b[0], a[0] * b[0] + a[1] * b[1]).toDouble(),
    )

    private fun sweep(name: String, letters: String, route: List<Int>, lines: List<List<Offset>>): Pair<String, Float> {
        var result: Pair<String, Float>? = null
        play(letters) { trace ->
            var worst: Witness? = null
            var jumpWorst: Witness? = null
            val jumps = mutableListOf<String>()
            var greatestJump = 0f
            var steps = 0
            for (line in lines) {
                trace.select(route)
                var previous = trace.at(line.first())
                for (finger in line.drop(1)) {
                    val next = trace.at(finger)
                    val capMove = trace.capTravel(previous, next)
                    val witness = measure(previous, next, trace.unit, capMove)
                    steps++
                    if (capMove > 4f) {
                        jumps += "${previous.finger} → ${next.finger}: ${fmt(capMove)}u"
                        greatestJump = maxOf(greatestJump, capMove)
                        if (witness.depth > (jumpWorst?.depth ?: -1f)) jumpWorst = witness
                    } else if (witness.depth > (worst?.depth ?: -1f)) {
                        worst = witness
                    }
                    previous = next
                }
                trace.up()
            }
            val peak = checkNotNull(worst)
            val report = "F80 $name: $steps steps, fill ${peak.describe(trace)}; " +
                "${jumps.size} cap jumps (max ${fmt(greatestJump)}u), their fill ${jumpWorst?.describe(trace)}"
            println(report)
            if (jumps.isNotEmpty()) println("F80 $name cap jump steps: " + jumps.joinToString())
            System.getenv("F80_RECORD_FRAMES")?.let { path ->
                peak.save(File(path, "$name.png"))
                jumpWorst?.save(File(path, "$name-cap-jump.png"))
            }
            result = report to peak.depth
        }
        return checkNotNull(result)
    }

    private fun horizontal(xs: IntRange, vararg ys: Int) =
        ys.map { y -> xs.map { x -> Offset(x.toFloat(), y.toFloat()) } }

    private fun vertical(ys: IntRange, vararg xs: Int) =
        xs.map { x -> ys.map { y -> Offset(x.toFloat(), y.toFloat()) } }

    internal fun play(letters: String, action: (Trace) -> Unit) {
        val handler: (Any) -> Unit = { action(Trace(it)) }
        try {
            F74GooFalsifierTest().call("play", letters, false, handler)
        } catch (error: InvocationTargetException) {
            throw error.targetException
        }
    }

    // Reuse the private F74 gesture fixture and F72 rasterizer without changing their oracles.
    internal inner class Trace(private val probe: Any) {
        private val ui = probe.field("ui") as ComposeUiTest
        @Suppress("UNCHECKED_CAST")
        private val glyphs = probe.field("glyphs") as List<SemanticsNodeInteraction>
        @Suppress("UNCHECKED_CAST")
        private val points = probe.call("getPoints") as List<Offset>
        val unit = (probe.field("bounds") as Rect).width / 300f
        internal val center = points.reduce(Offset::plus) / points.size.toFloat()
        private val size = ceil(unit * 300f).toInt() + 16
        private var route = emptyList<Int>()

        fun units(point: Offset) = (point - center) / unit

        fun select(slots: List<Int>) {
            route = slots
            probe.call("down", slots.first())
            ui.mainClock.advanceTimeBy(180)
            assertEquals("Start slot", slots.take(1), selected())
            for ((index, slot) in slots.drop(1).withIndex()) {
                move(points[slot])
                ui.mainClock.advanceTimeBy(160)
                assertEquals("Selection prefix at slot $slot", slots.take(index + 2).sorted(), selected())
            }
        }

        internal fun move(point: Offset) {
            // Offset is an inline class and the JVM form of F74's move takes a packed long.
            probe.call("move", point.packedValue)
        }

        fun up() {
            probe.call("up")
            ui.mainClock.advanceTimeBy(600)
        }

        fun at(finger: Offset): Frame {
            move(center + finger * unit)
            ui.mainClock.advanceTimeByFrame()
            ui.onRoot().captureToImage().asAndroidBitmap().recycle()
            ui.mainClock.advanceTimeBy(400)
            assertEquals("Fixed selection at $finger", route.sorted(), selected())
            ui.onRoot().captureToImage().asAndroidBitmap().recycle()
            val (path, circles) = ui.runOnUiThread { F56WheelPath.latestPath() to F56WheelPath.latest() }
            val drawn = checkNotNull(path) { "No drawn trace at $finger" }
            val translate: Canvas.() -> Unit = { translate(PAD, PAD) }
            val mask = checkNotNull(ink.call("raster", size, size, drawn, 0, 0, translate))
                .field("pixels") as IntArray
            return Frame(finger, drawn, circles.lastOrNull { it.kind == "tail" }, size, mask)
        }

        private fun selected() = glyphs.indices.filter {
            glyphs[it].fetchSemanticsNode().config[SemanticsProperties.Selected]
        }

        fun capTravel(a: Frame, b: Frame): Float {
            val before = a.cap
            val after = b.cap
            if (before != null && after != null) {
                return (Offset(before.x - after.x, before.y - after.y).getDistance() +
                    abs(before.r - after.r)) / unit
            }
            val visible = before ?: after ?: return 0f
            // The cap disappears normally when its circle becomes contained in the last disc.
            return ((Offset(visible.x, visible.y) - points[route.last()]).getDistance() + visible.r) / unit - 25.5f
        }
    }

    private fun Any.call(name: String, vararg arguments: Any): Any? =
        javaClass.declaredMethods.single { it.name == name || it.name.startsWith("$name-") }
            .apply { isAccessible = true }.invoke(this, *arguments)

    private fun Any.field(name: String): Any =
        checkNotNull(javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this))

    private fun F56WheelPath.Circle.covers(point: Offset) =
        (point.x - x) * (point.x - x) + (point.y - y) * (point.y - y) <= r * r

    internal class Frame(val finger: Offset, val path: Path, val cap: F56WheelPath.Circle?,
                        val size: Int, val mask: IntArray) {
        fun ink(i: Int) = mask[i].ushr(24) >= 128
        fun inkAt(point: Offset): Boolean {
            val x = (point.x + PAD).toInt()
            val y = (point.y + PAD).toInt()
            return x in 0 until size && y in 0 until size && ink(y * size + x)
        }
    }

    internal data class Witness(val before: Frame, val after: Frame, val index: Int,
                               val depth: Float, val capMove: Float) {
        private val point get() = Offset(index % before.size + .5f - PAD, index / before.size + .5f - PAD)
        fun describe(trace: F80TrailContinuityTest.Trace) =
            "${fmt(depth)}u ${if (index < 0) "unchanged" else if (after.ink(index)) "added" else "cleared"} " +
                "at ${trace.units(point)}, finger ${before.finger} → ${after.finger}, cap Δ ${fmt(capMove)}u"

        fun save(file: File) {
            val parent = checkNotNull(file.parentFile)
            check(parent.mkdirs() || parent.isDirectory)
            val size = before.size
            val bitmap = Bitmap.createBitmap(size * 2, size, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(0xff18221f.toInt())
            val canvas = Canvas(bitmap)
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            for ((panel, frame) in listOf(before, after).withIndex()) {
                val image = Bitmap.createBitmap(frame.mask, size, size, Bitmap.Config.ARGB_8888)
                canvas.drawBitmap(image, (panel * size).toFloat(), 0f, null)
                image.recycle()
                if (index >= 0) {
                    paint.color = 0xffff6655.toInt()
                    paint.style = android.graphics.Paint.Style.STROKE
                    paint.strokeWidth = 1.5f
                    canvas.drawCircle(point.x + PAD + panel * size, point.y + PAD, 4f, paint)
                }
            }
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
        }
    }

    internal fun measure(a: Frame, b: Frame, unit: Float, capMove: Float): Witness {
        val size = a.size
        var worst = 0
        var index = -1
        // Use both outlines so a new hole can start small even far from the old outline.
        val edges = buildList {
            for (frame in listOf(a, b)) {
                for (y in 0 until size - 1) for (x in 0 until size - 1) {
                    val i = y * size + x
                    if (frame.ink(i) != frame.ink(i + 1)) add(Edge(2 * x + 2, 2 * y + 1, true))
                    if (frame.ink(i) != frame.ink(i + size)) add(Edge(2 * x + 1, 2 * y + 2, false))
                }
            }
        }
        check(edges.isNotEmpty())
        for (i in a.mask.indices) {
            if (a.ink(i) == b.ink(i)) continue
            val x = i % size
            val y = i / size
            val point = Offset(x + .5f - PAD, y + .5f - PAD)
            if (a.cap?.covers(point) == true || b.cap?.covers(point) == true) continue
            var nearest = Int.MAX_VALUE
            for (edge in edges) {
                var dx = abs(2 * x + 1 - edge.x)
                var dy = abs(2 * y + 1 - edge.y)
                if (edge.vertical) dy = (dy - 1).coerceAtLeast(0)
                else dx = (dx - 1).coerceAtLeast(0)
                nearest = minOf(nearest, dx * dx + dy * dy)
                if (nearest <= worst) break
            }
            if (nearest > worst) {
                worst = nearest
                index = i
            }
        }
        return Witness(a, b, index, sqrt(worst.toFloat()) / (2 * unit), capMove)
    }

    private data class Edge(val x: Int, val y: Int, val vertical: Boolean)

    internal companion object {
        const val PAD = 8f
        fun fmt(value: Number) = String.format(Locale.ROOT, "%.2f", value.toDouble())
    }
}
