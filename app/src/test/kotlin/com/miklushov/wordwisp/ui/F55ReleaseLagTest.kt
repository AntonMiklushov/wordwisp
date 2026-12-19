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
    @Test fun releaseAfterSettledUndo() = exercise(undoDelays, hold = 160)
    @Test fun releaseAfterGrowingUndo() = exercise(undoDelays, hold = 64)
    @Test fun releaseAfterRetake() = exercise(listOf(32, 96, 160), hold = 160, retake = true)

    private val undoDelays = listOf(16, 48, 96, 160, 240, 320)

    private fun exercise(
        delays: List<Int>, undo: Boolean = false, hold: Int = 0, retake: Boolean = false
    ) = F80TrailContinuityTest().play(letters) { trace ->
        fun field(name: String) = trace.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(trace)
        val ui = field("ui") as ComposeUiTest
        @Suppress("UNCHECKED_CAST")
        val points = field("points") as List<Offset>
        val clock = ui.mainClock
        val wheel = ui.motionTag("wheel")
        val failures = mutableListOf<String>()
        val afterUndo = hold > 0
        val words = if (afterUndo) listOf("слваик", "савик") else listOf("слваик", "савик", "слв")
        for (word in words) for (delay in delays) {
            val slots = word.map { letters.indexOf(it) }
            val route = slots.map { points[it] }
            trace.select(slots.dropLast(1))
            trace.move(route.last())
            clock.advanceTimeBy((if (afterUndo) hold else delay).toLong())
            ui.onRoot().captureToImage()
            fun selected() = ui.motionTag("letter:${slots.last()}").fetchSemanticsNode().config[SemanticsProperties.Selected]
            check(selected())
            fun discs() = F56WheelPath.latest().filter { it.kind == "disc" }
            var radius = discs().getOrNull(route.lastIndex)?.r ?: 0f
            val start = clock.currentTime
            if (undo || afterUndo) trace.move(route[route.lastIndex - 1])
            val lift = if (afterUndo) delay / 16 + (if (retake) 3 else 0) else 0
            var worst = 0f
            var offFrames = 0
            val errors = linkedMapOf<String, String>()
            var seen = false
            for (frame in 1..(lift + 60)) {
                if (retake && frame == 4) {
                    check(!selected())
                    trace.move(route.last())
                }
                if (!undo && frame == lift + 1) {
                    if (retake) check(selected())
                    wheel.performTouchInput { up() }
                }
                clock.advanceTimeByFrame()
                ui.onRoot().captureToImage()
                val circles = discs()
                if (circles.isEmpty()) break
                seen = true
                val path = checkNotNull(F56WheelPath.latestPath())
                fun fail(kind: String, detail: String) {
                    errors.putIfAbsent(kind, "$kind +${clock.currentTime - start}ms $detail")
                }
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
                    if (distance > 2f) {
                        off = true
                        worst = maxOf(worst, distance)
                        fail("jump", "$p is $distance px off route")
                        if (distance > 40f) System.getenv("F55_RECORD")?.let { save(path, route, File(it)) }
                    }
                }
                if (off) offFrames++
                if (undo) {
                    val r = circles.getOrNull(route.lastIndex)?.r ?: 0f
                    if (frame > 1 && r > radius) fail("growth", "$radius -> $r")
                    radius = r
                    if (r == 0f) break
                } else if ("barb" !in errors) barb(path)?.let { fail("barb", "$it") }
            }
            check(seen && if (undo) radius == 0f else discs().isEmpty()) { "$word did not rewind" }
            if (undo) trace.up() else clock.advanceTimeBy(600)
            if (offFrames > 0) errors["jump"] = "${errors["jump"]}, worst $worst px in $offFrames frames"
            val report = "$word ${delay}ms " + errors.values.joinToString().ifEmpty { "OK" }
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
