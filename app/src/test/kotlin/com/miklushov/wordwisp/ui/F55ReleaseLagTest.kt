package com.miklushov.wordwisp.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Region
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ru-rRU-w320dp-h640dp-port-night-mdpi", shadows = [F56WheelPath::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F55ReleaseLagTest {
    private val letters = "ивлкса"

    // A growing tip must not lag behind, jump off the route or sprout barbs on release.
    @Test fun rewindFromGrowingTip() = exercise(listOf(16, 32, 48, 64, 96, 112))
    @Test fun settledControl() = exercise(listOf(192))
    @Test fun undoGrowingTip() = exercise(listOf(16, 32, 48, 64, 96, 112), undo = true)

    // A still-retracting undo must not ride its parent off route when the finger lifts.
    @Test fun releaseAfterSettledUndo() = exercise(listOf(16, 48, 160, 240, 320), hold = 160)
    @Test fun releaseAfterGrowingUndo() = exercise(listOf(16, 96), hold = 64)
    @Test fun releaseAfterRetake() = exercise(listOf(32, 96), hold = 160, retake = true)

    @Test fun releaseAfterDoubleUndo() = exercise(listOf(16, 48), hold = 160, doubleGap = 48)
    @Test fun releaseAfterSpacedDoubleUndo() = exercise(listOf(16, 48), hold = 160, doubleGap = 96)
    @Test fun submitAfterTapUndo() = exercise(listOf(16, 48), hold = 160, tap = true)

    // F80 fixes tap mode to false, so pass it directly to the same F74 fixture.
    private fun play(tap: Boolean, run: (Any) -> Unit) {
        val play = F74GooFalsifierTest::class.java.declaredMethods.single { it.name == "play" }
        play.isAccessible = true
        try {
            play.invoke(F74GooFalsifierTest(), letters, tap, run)
        } catch (error: java.lang.reflect.InvocationTargetException) {
            throw error.targetException
        }
    }

    private fun exercise(
        delays: List<Int>, undo: Boolean = false, hold: Int = 0, retake: Boolean = false,
        doubleGap: Int = 0, tap: Boolean = false
    ) = play(tap) { probe ->
        val trace = F80TrailContinuityTest().Trace(probe)
        fun field(name: String) = probe.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(probe)
        val submitted = field("submitted") as List<*>
        val ui = field("ui") as ComposeUiTest
        @Suppress("UNCHECKED_CAST")
        val points = field("points") as List<Offset>
        val clock = ui.mainClock
        val wheel = ui.motionTag("wheel")
        val failures = mutableListOf<String>()
        val afterUndo = hold > 0
        val double = doubleGap > 0
        val gapFrames = if (retake) 3 else doubleGap / 16
        val controls = mutableMapOf<String, Float>()
        val words = listOf("слваик", "савик", "слв") + if (afterUndo && !double) listOf("сл") else emptyList()
        for (word in words) for (delay in (if (double) listOf(0) + delays else delays)) {
            val control = double && delay == 0
            val slots = word.map { letters.indexOf(it) }
            val route = slots.map { points[it] }
            fun touch(point: Offset) {
                if (tap) wheel.performTouchInput { down(point); up() } else trace.move(point)
            }
            if (tap) route.dropLast(1).forEach { touch(it); clock.advanceTimeBy(160) }
            else trace.select(slots.dropLast(1))
            touch(route.last())
            clock.advanceTimeBy((if (afterUndo) hold else delay).toLong())
            ui.onRoot().captureToImage()
            fun selected() = ui.motionTag("letter:${slots.last()}").fetchSemanticsNode().config[SemanticsProperties.Selected]
            check(selected())
            fun discs() = F56WheelPath.latest().filter { it.kind == "disc" }
            var radius = discs().getOrNull(route.lastIndex)?.r ?: 0f
            val start = clock.currentTime
            if (undo || afterUndo) touch(if (tap) route.last() else route[route.lastIndex - 1])
            val lift = if (afterUndo) delay / 16 + gapFrames else 0
            val submissions = submitted.size
            val prefix = word.dropLast(if (double) 2 else if (retake) 0 else 1)
            val stubs = if (!afterUndo || control) 0 else if (double) 2 else 1
            val initial = FloatArray(stubs)
            val previous = FloatArray(stubs)
            var before = 0f
            var first = 0f
            var worst = 0f
            var offFrames = 0
            val errors = linkedMapOf<String, String>()
            var seen = false
            for (frame in 1..(lift + 60)) {
                if (gapFrames > 0 && frame == gapFrames + 1) {
                    check(!selected())
                    trace.move(if (double) route[route.lastIndex - 2] else route.last())
                }
                if (!undo && !control && frame == lift + 1) {
                    if (retake) check(selected())
                    if (afterUndo) check(clock.currentTime - start == lift * 16L)
                    if (tap) ui.motionTag("submit").performTouchInput { down(center); up() }
                    else wheel.performTouchInput { up() }
                }
                clock.advanceTimeByFrame()
                ui.onRoot().captureToImage()
                val circles = discs()
                fun fail(kind: String, detail: String) {
                    errors.putIfAbsent(kind, "$kind +${clock.currentTime - start}ms $detail")
                }
                // Retaken stubs precede the new tip at the same depth.
                if (frame >= lift) for (j in initial.indices) {
                    val i = route.lastIndex - j
                    val b = if (retake && circles.size <= route.size) null else circles.getOrNull(i)
                    val offset = if (b == null) 0f else {
                        val a = circles[i - 1]
                        Offset(b.x - a.x, b.y - a.y).getDistance()
                    }
                    if (frame == lift) initial[j] = offset
                    else if (b != null && b.r >= 2f && previous[j] > 2f && (previous[j] - offset > initial[j] * .5f ||
                            !double && frame == lift + 1 && offset < initial[j] * .7f))
                        fail("snap$j", "lift ${initial[j]}: ${previous[j]} -> $offset")
                    previous[j] = offset
                }
                if (circles.isEmpty()) break
                seen = true
                val path = checkNotNull(F56WheelPath.latestPath())
                var off = false
                for ((i, disc) in circles.withIndex()) {
                    val p = Offset(disc.x, disc.y)
                    if (!afterUndo && i < circles.lastIndex && route.none { (p - it).getDistance() <= 1.5f })
                        fail("early", "$p moved before the tip")
                    val distance = route.zipWithNext().minOf { (a, b) ->
                        val v = b - a
                        val d = p - a
                        val t = ((d.x * v.x + d.y * v.y) / v.getDistanceSquared()).coerceIn(0f, 1f)
                        (d - v * t).getDistance()
                    }
                    if (double && frame <= lift) before = maxOf(before, distance)
                    if (frame == lift + 1) first = maxOf(first, distance)
                    if (double && !control && frame <= lift) continue
                    worst = maxOf(worst, distance)
                    if (distance > 2f) off = true
                    if (!control && distance > (controls[word] ?: 0f) + 2f) {
                        fail("jump", "$p is $distance px off route")
                        if (distance > 40f) System.getenv("F55_RECORD")?.let { save(path, route, File(it)) }
                    }
                }
                if (off) offFrames++
                if (control && frame > gapFrames && circles.size == prefix.length) break
                if (undo) {
                    val r = circles.getOrNull(route.lastIndex)?.r ?: 0f
                    if (frame > 1 && r > radius) fail("growth", "$radius -> $r")
                    radius = r
                    if (r == 0f) break
                } else if ("barb" !in errors) barb(path)?.let { fail("barb", "$it") }
            }
            if (control) {
                check(discs().size == prefix.length && !selected())
                controls[word] = worst
                trace.up()
            } else {
                check(seen && if (undo) radius == 0f else discs().isEmpty()) { "$word did not rewind" }
                if (undo) trace.up() else clock.advanceTimeBy(600)
            }
            if ("jump" in errors) errors["jump"] = "${errors["jump"]}, worst $worst px in $offFrames frames"
            if (afterUndo && !control) {
                if (submitted.size != submissions + 1 || submitted.last().toString().lowercase() != prefix)
                    errors["selection"] = "expected $prefix, submitted ${submitted.drop(submissions)}"
                if (delay < 320 && initial.any { it <= 2f }) errors["missing"] = "no stub ${initial.toList()}"
            }
            val info = when {
                control -> "gap=$doubleGap control=$worst px in $offFrames frames "
                double -> "gap=$doubleGap pre=$before first=$first worst=$worst control=${controls.getValue(word)} "
                else -> ""
            }
            val report = "$word ${delay}ms " + info + errors.values.joinToString().ifEmpty {
                if (initial.any { it <= 2f }) "no stub" else "OK"
            }
            println(report)
            if (errors.isNotEmpty()) failures += report
        }
        check(failures.isEmpty()) { failures.joinToString("\n") }
    }

    private val ring = List(32) {
        val angle = it * PI / 16
        Offset(cos(angle).toFloat(), sin(angle).toFloat()) * 16f
    }

    private fun barb(path: Path): Offset? {
        val scaled = Path()
        path.transform(Matrix().apply { setScale(8f, 8f) }, scaled)
        val fill = Region()
        fill.setPath(scaled, Region(-4096, -4096, 8192, 8192))
        val circles = F56WheelPath.latest()
        val samples = scaled.approximate(1f)
        for (i in samples.indices step 3) {
            val p = Offset(samples[i + 1], samples[i + 2])
            if (circles.any { (p / 8f - Offset(it.x, it.y)).getDistance() <= it.r + .5f }) continue
            fun coverage(scale: Float) = ring.count { d ->
                fill.contains((p.x + d.x * scale).toInt(), (p.y + d.y * scale).toInt())
            }
            if (coverage(1f) in 1..6 && coverage(.4f) in 1..7 && coverage(2f) >= 3) return p / 8f
        }
        return null
    }

    private fun save(path: Path, route: List<Offset>, file: File) {
        if (file.exists()) return
        val bitmap = Bitmap.createBitmap(500, 550, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawColor(0xff16191f.toInt())
            translate(100f, 50f)
            val guide = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xff555e6d.toInt() }
            route.zipWithNext { a, b -> drawLine(a.x, a.y, b.x, b.y, guide) }
            route.forEach { drawCircle(it.x, it.y, 4f, guide) }
            drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xff97bdee.toInt() })
        }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
