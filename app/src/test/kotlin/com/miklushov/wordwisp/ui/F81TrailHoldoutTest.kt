package com.miklushov.wordwisp.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.ui.geometry.Offset
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.nativeruntime.PathNatives
import org.robolectric.shadows.ShadowNativePath
import org.robolectric.util.ReflectionHelpers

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

    private fun claimed(name: String, route: List<Int>, center: Offset,
                        approach: List<Offset> = emptyList()): List<Claim> = buildList {
        oracle.play("олбнал") { trace ->
            fun settle(finger: Offset): F80TrailContinuityTest.Frame {
                for (point in approach) trace.move(trace.center + point * trace.unit)
                return bare(trace.at(finger))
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
                    add(compare(before, bare(trace.at(end)), name))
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
        assertTrue(reports.joinToString("\n") { it.bare }, reports.all { it.bareDepth <= LIMIT })
        println("F81 bare continuity control passed (${sweeps.joinToString { it.name }})")
        assertTrue(reports.joinToString("\n") { it.fill }, reports.all { it.fillDepth <= LIMIT })
    }

    private fun measureSweep(sweep: Sweep): Report {
        lateinit var report: Report
        oracle.play(sweep.letters) { trace ->
            trace.select(sweep.route)
            var filled = trace.at(sweep.line.first())
            var raw = bare(filled)
            val fills = Peaks()
            val shapes = Peaks()
            for (finger in sweep.line.drop(1)) {
                val next = try {
                    trace.at(finger)
                } catch (error: AssertionError) {
                    if (!error.selectionChanged()) throw error
                    println("F81 ${sweep.name} stopped: ${error.message}")
                    break
                }
                val nextRaw = bare(next)
                val jump = trace.capTravel(filled, next)
                fills.add(oracle.measure(filled, next, trace.unit, jump))
                shapes.add(oracle.measure(raw, nextRaw, trace.unit, jump))
                filled = next
                raw = nextRaw
            }
            trace.up()
            val fill = fills.report(sweep.name, trace, "fill").also(::println)
            val bare = shapes.report(sweep.name, trace, "bare").also(::println)
            if (fills.peak.depth > LIMIT) save(fills.peak, "${sweep.name}-fill")
            if (shapes.peak.depth > LIMIT) save(shapes.peak, "${sweep.name}-bare")
            report = Report(fill, fills.peak.depth, bare, shapes.peak.depth)
        }
        return report
    }

    private fun bare(frame: F80TrailContinuityTest.Frame): F80TrailContinuityTest.Frame {
        val path = F81WheelPath.barePath ?: return frame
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

    private fun save(witness: F80TrailContinuityTest.Witness, name: String) {
        System.getenv("F81_RECORD_FRAMES")?.let { witness.save(File(it, "$name.png")) }
    }

    private class Peaks {
        lateinit var peak: F80TrailContinuityTest.Witness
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
            } else if (!::peak.isInitialized || step.depth > peak.depth) {
                peak = step
            }
        }

        fun report(name: String, trace: F80TrailContinuityTest.Trace, kind: String): String =
            "F81 $name $kind: $steps steps, ${peak.describe(trace)}; " +
                "$jumps cap jumps (max ${F80TrailContinuityTest.fmt(maxJump)}u), " +
                "their peak ${jumpPeak?.describe(trace)}"
    }

    private fun AssertionError.selectionChanged() = message?.startsWith("Fixed selection at") == true

    private data class Claim(val describe: String, val excess: Boolean)
    private data class Report(val fill: String, val fillDepth: Float, val bare: String, val bareDepth: Float)
    private data class Sweep(val name: String, val letters: String, val route: List<Int>, val line: List<Offset>)

    private fun horizontal(xs: IntRange, y: Int) = xs.map { x -> Offset(x.toFloat(), y.toFloat()) }

    private companion object {
        const val LIMIT = 4f
    }
}

@Implements(value = Path::class, minSdk = 26, isInAndroidSdk = false, callNativeMethodsByDefault = true)
class F81WheelPath : ShadowNativePath() {
    companion object {
        var barePath: Path? = null
            private set
        private var capturedFrom = 0L

        @JvmStatic
        @Implementation(methodName = "nRewind")
        fun captureRewind(path: Long) {
            if (path == capturedFrom) {
                barePath = null
                capturedFrom = 0L
            }
            F56WheelPath.captureRewind(path)
        }

        @JvmStatic
        @Implementation(methodName = "nAddCircle")
        fun captureCircle(path: Long, x: Float, y: Float, r: Float, direction: Int) {
            F56WheelPath.captureCircle(path, x, y, r, direction)
        }

        @JvmStatic
        @Implementation(methodName = "nMoveTo")
        fun captureMove(path: Long, x: Float, y: Float) {
            // Copy the real native path before joinPath appends its first contour.
            if (path != capturedFrom && Thread.currentThread().stackTrace.any {
                    it.className == "com.miklushov.wordwisp.ui.WheelKt" && it.methodName.startsWith("joinPath")
                }) {
                capturedFrom = path
                barePath = Path().also {
                    val destination = ReflectionHelpers.callInstanceMethod<Long>(it, "readOnlyNI")
                    PathNatives.nSet(destination, path)
                }
            }
            F56WheelPath.captureMove(path, x, y)
        }
    }
}
