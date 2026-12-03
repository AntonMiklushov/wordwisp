package com.miklushov.wordwisp.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.nativeruntime.BaseCanvasNatives
import org.robolectric.nativeruntime.BaseRecordingCanvasNatives
import org.robolectric.nativeruntime.PathNatives
import org.robolectric.shadows.ShadowNativeBaseCanvas
import org.robolectric.shadows.ShadowNativeBaseRecordingCanvas
import org.robolectric.shadows.ShadowNativePath
import org.robolectric.util.ReflectionHelpers

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ru-rRU-w320dp-h640dp-port-night-mdpi", shadows = [F81WheelPath::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F81TrailHoldoutTest {
    private val oracle = F80TrailContinuityTest()

    @Test fun holdout() = checkSweeps(listOf(
        Sweep("fold", "река", listOf(1, 3), horizontal(-43..66, 18)),
        Sweep("crossing", "словар", listOf(2, 5, 1, 4), horizontal(-57..46, -31)),
        Sweep("star", "парус", listOf(0, 2, 4, 1, 3), horizontal(-48..43, 8)),
        Sweep("eight", "листопад", listOf(7, 3, 0, 4, 1, 5), horizontal(-48..49, 28)),
    ))

    @Test
    @Config(qualifiers = "ru-rRU-w390dp-h844dp-port-night-mdpi")
    fun widerWheel() = checkSweeps(listOf(
        Sweep("wide", "костери", listOf(1, 4, 0, 5), horizontal(-41..50, -27)),
    ))

    @Test fun claimedBareWitnesses() {
        val reports = listOf(
            claimed("claimed-fold", listOf(0, 3), Offset(34f, -108f),
                listOf(Offset(42f, -71f), Offset(33f, -96f))),
            claimed("claimed-crossing", listOf(0, 3, 1, 4), Offset(72f, -12f)),
        ).flatten()
        assertTrue(reports.joinToString("\n") { it.describe }, reports.none { it.excess })
    }

    @Test
    @Config(shadows = [F81WheelPath::class, F81SoftwareCanvas::class, F81RecordingCanvas::class])
    fun captureGuardControls() = oracle.play("словар") { trace ->
        val screen = Screen(trace, 6)
        val cases = mapOf(
            F81DrawControl.ADD_PATH to "captured",
            F81DrawControl.OP to "captured",
            F81DrawControl.OTHER_HELPER to "captured",
            F81DrawControl.SECOND_PATH to "unobserved",
            F81DrawControl.NO_FILL to "proven no-fill",
        )
        val failures = mutableListOf<String>()
        for ((control, expected) in cases) {
            trace.select(listOf(2, 5, 1, 4))
            try {
                F81WheelPath.control = control
                val observation = screen.observe(trace.at(Offset(-33f, -31f)), 4)
                val state = when {
                    observation.bare == null -> "unobserved"
                    observation.withFill -> "captured"
                    else -> "proven no-fill"
                }
                val report = "F81 control $control: $state ${observation.problem.orEmpty()}"
                println(report)
                if (state != expected) failures += "$report (expected $expected)"
                if (control == F81DrawControl.SECOND_PATH &&
                    observation.problem?.contains("screen accent differs") != true) {
                    failures += "$report (expected a screenshot mismatch)"
                }
            } finally {
                F81WheelPath.control = null
                trace.up()
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    private fun claimed(name: String, route: List<Int>, center: Offset,
                        approach: List<Offset> = emptyList()): List<Claim> = buildList {
        oracle.play("олбнал") { trace ->
            val screen = Screen(trace, 6)
            fun observe(frame: F80TrailContinuityTest.Frame): F80TrailContinuityTest.Frame {
                val observed = screen.observe(frame, route.size)
                return observed.bare ?: throw AssertionError(observed.problem)
            }

            fun settle(finger: Offset): F80TrailContinuityTest.Frame {
                for (point in approach) trace.move(trace.center + point * trace.unit)
                return observe(trace.at(finger))
            }

            fun compare(a: F80TrailContinuityTest.Frame, b: F80TrailContinuityTest.Frame, label: String): Claim {
                val jump = trace.capTravel(a, b)
                val witness = oracle.measure(a, b, trace.unit, jump)
                val excess = jump <= LIMIT && witness.depth > LIMIT
                if (excess) save(witness, "$label-${b.finger.x.toInt()}-${b.finger.y.toInt()}")
                return Claim("$label ${witness.describe(trace)}${if (jump > LIMIT) " (cap jump)" else ""}", excess)
            }

            for (delta in listOf(Offset(-1f, 0f), Offset(1f, 0f), Offset(0f, -1f), Offset(0f, 1f))) {
                trace.select(route)
                val end = center + delta
                var before: F80TrailContinuityTest.Frame? = null
                try {
                    before = settle(center)
                    add(compare(before, observe(trace.at(end)), name))
                    continue
                } catch (error: AssertionError) {
                    if (!error.selectionChanged()) throw error
                    add(Claim("$name $center → $end unreachable: ${error.message}", false))
                } finally {
                    trace.up()
                }

                // A neighbour that backtracks on a short move can still hold the route after a longer approach.
                if (before != null && approach.isNotEmpty()) {
                    trace.select(route)
                    try {
                        add(compare(before, settle(end), "$name-independent"))
                    } catch (error: AssertionError) {
                        if (!error.selectionChanged()) throw error
                        add(Claim("$name-independent $end unreachable: ${error.message}", false))
                    } finally {
                        trace.up()
                    }
                }
            }
        }
    }.also { it.forEach { claim -> println("F81 ${claim.describe}") } }

    private fun checkSweeps(sweeps: List<Sweep>) {
        val reports = sweeps.map(::measureSweep)
        assertTrue(reports.mapNotNull { it.problem }.joinToString("\n"), reports.all { it.problem == null })
        assertTrue(reports.joinToString("\n") { it.bare }, reports.all { it.bareDepth <= LIMIT })
        println("F81 bare continuity control passed (${sweeps.joinToString { it.name }})")
        assertTrue(reports.joinToString("\n") { it.fill }, reports.all { it.fillDepth <= LIMIT })
    }

    private fun measureSweep(sweep: Sweep): Report {
        lateinit var report: Report
        oracle.play(sweep.letters) { trace ->
            val screen = Screen(trace, sweep.letters.length)
            trace.select(sweep.route)
            var filled: F80TrailContinuityTest.Frame? = null
            var raw: Observation? = null
            val fills = Peaks()
            val shapes = Peaks()
            val capturedShapes = Peaks()
            var captured = 0
            var noFill = 0
            var unobserved = 0
            var problem: String? = null
            for (finger in sweep.line) {
                val next = try {
                    trace.at(finger)
                } catch (error: AssertionError) {
                    if (filled == null || !error.selectionChanged()) throw error
                    println("F81 ${sweep.name} stopped: ${error.message}")
                    break
                }
                val nextRaw = screen.observe(next, sweep.route.size)
                when {
                    nextRaw.bare == null -> {
                        unobserved++
                        val rejection = checkNotNull(nextRaw.problem)
                        println("F81 ${sweep.name}: $rejection")
                        if (problem == null) problem = rejection
                    }
                    nextRaw.withFill -> captured++
                    else -> noFill++
                }
                if (filled != null) {
                    val jump = trace.capTravel(filled, next)
                    fills.add(oracle.measure(filled, next, trace.unit, jump))
                    val a = raw?.bare
                    val b = nextRaw.bare
                    if (a != null && b != null) {
                        val step = oracle.measure(a, b, trace.unit, jump)
                        shapes.add(step)
                        if (raw.withFill && nextRaw.withFill) capturedShapes.add(step)
                    }
                }
                filled = next
                raw = nextRaw
            }
            trace.up()
            println("F81 ${sweep.name} frames: captured with fill=$captured, proven no-fill=$noFill, unobserved=$unobserved")
            val fill = fills.report(sweep.name, trace, "fill").also(::println)
            var bare = ""
            if (unobserved == 0) {
                bare = shapes.report(sweep.name, trace, "bare").also(::println)
                println(capturedShapes.report(sweep.name, trace, "bare (both frames captured with fill)"))
                shapes.peak?.takeIf { it.depth > LIMIT }?.let { save(it, "${sweep.name}-bare") }
            }
            fills.peak?.takeIf { it.depth > LIMIT }?.let { save(it, "${sweep.name}-fill") }
            report = Report(fill, fills.peak?.depth ?: 0f, bare, shapes.peak?.depth ?: 0f,
                problem?.let { "F81 ${sweep.name}: $it" })
        }
        return report
    }

    private data class Observation(val bare: F80TrailContinuityTest.Frame?, val withFill: Boolean = false,
                                   val problem: String? = null)

    private class Screen(trace: F80TrailContinuityTest.Trace, letters: Int) {
        private val ui = F80TrailContinuityTest.Trace::class.java.getDeclaredField("ui")
            .apply { isAccessible = true }.get(trace) as ComposeUiTest
        private val wheel = ui.motionTag("wheel").fetchSemanticsNode().boundsInRoot
        private val origin = wheel.topLeft
        private val shuffle = ui.motionTag("shuffle").fetchSemanticsNode().boundsInRoot
        private val bonus = ui.motionTag("bonus words").fetchSemanticsNode().boundsInRoot
        private val glyphs = (0 until letters).map {
            ui.motionTag("letter:$it").fetchSemanticsNode().boundsInRoot.center
        }
        private val glyphRadius = 17f * trace.unit + 2f
        // F74's fixture selects Tier.HARD and the dark palette.
        private fun paletteColor(lightness: Float, chroma: Float) =
            androidx.compose.ui.graphics.Color(lightness, chroma * cos(7 * Math.PI / 4).toFloat(),
                chroma * sin(7 * Math.PI / 4).toFloat(), colorSpace = ColorSpaces.Oklab).toArgb()

        private val accent = paletteColor(.8f, .065f)
        private val surface = paletteColor(.215f, .011f)

        fun observe(frame: F80TrailContinuityTest.Frame, selected: Int): Observation {
            val path = ui.runOnUiThread { F81WheelPath.bareOutline(selected, frame.cap != null) }
                ?: return missing(frame, "raw circles or closed strands were not fully recorded")
            val bare = raster(frame, path)
            val shot = ui.onRoot().captureToImage().asAndroidBitmap()
            val mismatch = try {
                checkScreen(frame, shot)
            } finally {
                shot.recycle()
            }
            if (mismatch != null) return missing(frame, mismatch)
            // Equality uses the full raster, independently of the screenshot's occlusion mask.
            return Observation(bare, withFill = !bare.mask.contentEquals(frame.mask))
        }

        private fun missing(frame: F80TrailContinuityTest.Frame, reason: String) =
            Observation(null, problem = "rejected as unobserved at ${frame.finger}: $reason")

        private fun checkScreen(frame: F80TrailContinuityTest.Frame, shot: Bitmap): String? {
            val size = frame.size
            val left = origin.x.roundToInt() - F80TrailContinuityTest.PAD.toInt()
            val top = origin.y.roundToInt() - F80TrailContinuityTest.PAD.toInt()
            if (left < 0 || top < 0 || left + size > shot.width || top + size > shot.height)
                return "padded wheel is outside the root screenshot"
            val pixels = IntArray(size * size)
            shot.getPixels(pixels, 0, size, left, top, size, size)
            var inside = 0
            var outside = 0
            for (y in 1 until size - 1) for (x in 1 until size - 1) {
                val i = y * size + x
                val alpha = frame.mask[i].ushr(24)
                if (alpha != 0 && alpha != 255) continue
                // Ignore the one-pixel fringe around the recorded path's antialiasing.
                if ((-1..1).any { dy -> (-1..1).any { dx -> frame.mask[i + dy * size + dx].ushr(24) != alpha } })
                    continue
                val px = left + x + .5f
                val py = top + y + .5f
                if (py < wheel.top) continue // The selected-word chip ends above the wheel.
                if (px in bonus.left - 1f..bonus.left + 23f && py in bonus.top - 5f..bonus.top + 19f) continue
                if (glyphs.any { abs(px - it.x) <= glyphRadius && abs(py - it.y) <= glyphRadius }) continue
                val dx = px - shuffle.center.x
                val dy = py - shuffle.center.y
                val radius = shuffle.width / 2 + 1f
                if (dx * dx + dy * dy <= radius * radius) continue
                val color = pixels[i]
                val center = wheel.center
                val radiusFromCenter = (Offset(px, py) - center).getDistanceSquared()
                val surfaceRadius = wheel.width * (146f / 300f) - 2f
                val agrees = when {
                    alpha == 255 -> near(color, accent)
                    radiusFromCenter < surfaceRadius * surfaceRadius -> near(color, surface)
                    else -> !near(color, accent)
                }
                if (!agrees) {
                    return "screen accent differs from measured path at ($px,$py), " +
                        "recorded alpha=$alpha, screen=#${color.toUInt().toString(16)}, accent=#${accent.toUInt().toString(16)}"
                }
                if (alpha == 255) inside++ else outside++
            }
            return if (inside >= 100 && outside >= 100) null else "too few visible accent or background pixels"
        }

        private fun near(actual: Int, expected: Int) =
            abs(Color.red(actual) - Color.red(expected)) <= 6 &&
                abs(Color.green(actual) - Color.green(expected)) <= 6 &&
                abs(Color.blue(actual) - Color.blue(expected)) <= 6
    }

    private companion object {
        const val LIMIT = 4f

        fun raster(frame: F80TrailContinuityTest.Frame, path: Path): F80TrailContinuityTest.Frame {
            val image = Bitmap.createBitmap(frame.size, frame.size, Bitmap.Config.ARGB_8888)
            Canvas(image).apply {
                translate(F80TrailContinuityTest.PAD, F80TrailContinuityTest.PAD)
                drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE })
            }
            val mask = IntArray(frame.mask.size)
            image.getPixels(mask, 0, frame.size, 0, 0, frame.size, frame.size)
            image.recycle()
            return F80TrailContinuityTest.Frame(frame.finger, path, frame.cap, frame.size, mask)
        }
    }

    private fun save(witness: F80TrailContinuityTest.Witness, name: String) {
        System.getenv("F81_RECORD_FRAMES")?.let { witness.save(File(it, "$name.png")) }
    }

    private class Peaks {
        var peak: F80TrailContinuityTest.Witness? = null
            private set
        private var jumpPeak: F80TrailContinuityTest.Witness? = null
        private var steps = 0
        private var jumps = 0
        private var maxJump = 0f

        fun add(step: F80TrailContinuityTest.Witness) {
            steps++
            if (step.capMove > LIMIT) {
                jumps++
                maxJump = maxOf(maxJump, step.capMove)
                if (step.depth > (jumpPeak?.depth ?: -1f)) jumpPeak = step
            } else if (step.depth > (peak?.depth ?: -1f)) {
                peak = step
            }
        }

        fun report(name: String, trace: F80TrailContinuityTest.Trace, kind: String): String =
            "F81 $name $kind: $steps steps, ${peak?.describe(trace) ?: "no eligible pair"}; " +
                "$jumps cap jumps (max ${F80TrailContinuityTest.fmt(maxJump)}u), " +
                "their peak ${jumpPeak?.describe(trace)}"
    }

    private fun AssertionError.selectionChanged() = message?.startsWith("Fixed selection at") == true

    private data class Claim(val describe: String, val excess: Boolean)
    private data class Report(val fill: String, val fillDepth: Float, val bare: String,
                              val bareDepth: Float, val problem: String?)
    private data class Sweep(val name: String, val letters: String, val route: List<Int>, val line: List<Offset>)

    private fun horizontal(xs: IntRange, y: Int) = xs.map { x -> Offset(x.toFloat(), y.toFloat()) }

}

@Implements(value = Path::class, minSdk = 26, isInAndroidSdk = false, callNativeMethodsByDefault = true)
class F81WheelPath : ShadowNativePath() {
    private class Capture {
        val outline = Path()
        val native = ReflectionHelpers.callInstanceMethod<Long>(outline, "readOnlyNI")
        var circles = 0
        var strands = 0
    }

    companion object {
        private var source = 0L
        private var capture: Capture? = null
        var control: F81DrawControl? = null

        fun injectAtDraw(path: Long, draw: (Long) -> Unit) {
            val injection = control
            val bare = capture
            if (injection == null || path != source || bare == null) {
                draw(path)
                return
            }

            // Replace the original fill so each control exercises only its own drawing route.
            PathNatives.nSet(path, bare.native)
            val patch = Path().apply { addCircle(21f, 112f, 8f, Path.Direction.CCW) }
            val extra = ReflectionHelpers.callInstanceMethod<Long>(patch, "readOnlyNI")
            when (injection) {
                F81DrawControl.ADD_PATH -> PathNatives.nAddPath(path, extra)
                F81DrawControl.OP -> check(PathNatives.nOp(path, extra, Path.Op.UNION.ordinal, path))
                F81DrawControl.OTHER_HELPER -> appendAccent(path)
                F81DrawControl.SECOND_PATH, F81DrawControl.NO_FILL -> Unit
            }
            draw(path)
            if (injection == F81DrawControl.SECOND_PATH) draw(extra)
            java.lang.ref.Reference.reachabilityFence(patch)
        }

        private fun appendAccent(path: Long) {
            PathNatives.nAddCircle(path, 21f, 112f, 8f, 1)
        }

        fun bareOutline(selected: Int, cap: Boolean): Path? {
            val circles = selected + if (cap) 1 else 0
            val bare = capture ?: return null
            return bare.outline.takeIf { bare.circles == circles && bare.strands == circles - 1 }
        }

        private fun primitive(path: Long, name: String): Boolean =
            (name == "circlePath" || path == source) && Thread.currentThread().stackTrace.any {
                it.className == "com.miklushov.wordwisp.ui.WheelKt" &&
                    (it.methodName == name || it.methodName.startsWith("$name-") || it.methodName.startsWith("$name$"))
            }

        @JvmStatic
        @Implementation(methodName = "nRewind")
        fun captureRewind(path: Long) {
            if (path == source) {
                capture = null
                source = 0L
            }
            F56WheelPath.captureRewind(path)
        }

        @JvmStatic
        @Implementation(methodName = "nAddCircle")
        fun captureCircle(path: Long, x: Float, y: Float, r: Float, direction: Int) {
            if (primitive(path, "circlePath")) {
                if (capture == null || path != source) {
                    source = path
                    capture = Capture()
                }
                val bare = checkNotNull(capture)
                PathNatives.nAddCircle(bare.native, x, y, r, direction)
                bare.circles++
            }
            F56WheelPath.captureCircle(path, x, y, r, direction)
        }

        @JvmStatic
        @Implementation(methodName = "nMoveTo")
        fun captureMove(path: Long, x: Float, y: Float) {
            PathNatives.nMoveTo(path, x, y)
            if (primitive(path, "strand")) capture?.let { PathNatives.nMoveTo(it.native, x, y) }
        }

        @JvmStatic
        @Implementation(methodName = "nLineTo")
        fun captureLine(path: Long, x: Float, y: Float) {
            PathNatives.nLineTo(path, x, y)
            if (primitive(path, "strand")) capture?.let { PathNatives.nLineTo(it.native, x, y) }
        }

        @JvmStatic
        @Implementation(methodName = "nCubicTo")
        fun captureCubic(path: Long, x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
            PathNatives.nCubicTo(path, x1, y1, x2, y2, x3, y3)
            if (primitive(path, "strand")) capture?.let { PathNatives.nCubicTo(it.native, x1, y1, x2, y2, x3, y3) }
        }

        @JvmStatic
        @Implementation(methodName = "nArcTo")
        fun captureArc(path: Long, l: Float, t: Float, r: Float, b: Float, start: Float, sweep: Float, move: Boolean) {
            PathNatives.nArcTo(path, l, t, r, b, start, sweep, move)
            if (primitive(path, "strand")) capture?.let { PathNatives.nArcTo(it.native, l, t, r, b, start, sweep, move) }
        }

        @JvmStatic
        @Implementation(methodName = "nClose")
        fun captureClose(path: Long) {
            PathNatives.nClose(path)
            if (primitive(path, "strand")) capture?.let {
                PathNatives.nClose(it.native)
                it.strands++
            }
        }
    }
}

enum class F81DrawControl { ADD_PATH, OP, OTHER_HELPER, SECOND_PATH, NO_FILL }

@Implements(className = "android.graphics.BaseCanvas", isInAndroidSdk = false, callNativeMethodsByDefault = true)
class F81SoftwareCanvas : ShadowNativeBaseCanvas() {
    companion object {
        @JvmStatic
        @Implementation(methodName = "nDrawPath")
        fun drawWithControl(canvas: Long, path: Long, paint: Long) {
            F81WheelPath.injectAtDraw(path) { BaseCanvasNatives.nDrawPath(canvas, it, paint) }
        }
    }
}

@Implements(className = "android.graphics.BaseRecordingCanvas", isInAndroidSdk = false, callNativeMethodsByDefault = true)
class F81RecordingCanvas : ShadowNativeBaseRecordingCanvas() {
    companion object {
        @JvmStatic
        @Implementation(methodName = "nDrawPath")
        fun drawWithControl(canvas: Long, path: Long, paint: Long) {
            F81WheelPath.injectAtDraw(path) { BaseRecordingCanvasNatives.nDrawPath(canvas, it, paint) }
        }
    }
}
