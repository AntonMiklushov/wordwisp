package com.miklushov.wordwisp.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import kotlin.math.ceil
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
class F100TailThroughUsedTest {
    @Test fun trailFollowsTheFingerThroughUsedLetters() {
        val uncovered = mutableListOf<String>()
        val jumps = mutableListOf<String>()
        val releaseFailures = mutableListOf<String>()
        var checked = 0
        for (letters in listOf("слово", "строки", "строчки", "ьслепрее")) {
            F80TrailContinuityTest().play(letters) { trace ->
                val probe = trace.field<Any>("probe")
                val ui = probe.field<ComposeUiTest>("ui")
                val points = probe.field<List<Offset>>("points")
                val wheel = probe.field<SemanticsNodeInteraction>("wheel")
                val glyphs = probe.field<List<SemanticsNodeInteraction>>("glyphs")
                val route = if (letters.length == 8) listOf(1, 3, 6) else listOf(0, 2, letters.length - 2)
                val used = points[route.first()]
                val fromTip = used - points[route.last()]
                val straight = fromTip / fromTip.getDistance()
                val outward = used - trace.center
                val angled = if (letters.length == 8) Offset(1f, -.25f)
                    else straight + outward / outward.getDistance()
                for (oblique in listOf(false, true)) for (step in listOf(2f, 18f)) {
                    val direction = if (oblique) angled / angled.getDistance() else straight
                    val count = ceil(88f / step).toInt()
                    trace.select(route)
                    val start = used - direction * (42f * trace.unit)
                    trace.at(trace.units(start - direction * trace.unit))
                    var previousFinger = start
                    var previousCap: Offset? = null
                    for (frame in 0..count) {
                        val finger = start + direction * (88f * trace.unit * frame / count)
                        val label = "${letters.length} letters, oblique=$oblique, step=$step, frame=$frame/$count at $finger"
                        ui.runOnUiThread { F56WheelPath.reset() }
                        wheel.performTouchInput { moveTo(finger, delayMillis = 16) }
                        ui.mainClock.advanceTimeByFrame()
                        ui.onRoot().captureToImage().asAndroidBitmap().recycle()
                        val (path, circles) = ui.runOnUiThread { F56WheelPath.latestPath() to F56WheelPath.latest() }
                        checkNotNull(path) { "$label: no fresh trail capture" }
                        val selected = glyphs.indices.filter {
                            glyphs[it].fetchSemanticsNode().config[SemanticsProperties.Selected]
                        }
                        assertEquals("$label: selection", route.sorted(), selected)
                        val cap = checkNotNull(circles.lastOrNull { it.kind == "tail" }) { "$label: no observed tail cap" }
                        val end = Offset(cap.x, cap.y)
                        if (!covers(path, finger)) uncovered += "$label: finger outside drawn trail, cap=$end"
                        if (previousCap != null) {
                            val travel = (end - previousCap).getDistance()
                            val limit = (finger - previousFinger).getDistance() + .95f * 20.4f * trace.unit
                            if (travel > limit + .01f) jumps += "$label: cap moved $travel px (limit $limit px)"
                        }
                        previousCap = end
                        previousFinger = finger
                        checked++
                    }
                    if (letters.length == 8 && oblique && step == 18f) {
                        val submitted = probe.field<List<String>>("submitted")
                        val submissionsBeforeRelease = submitted.size
                        val active = ui.runOnUiThread { F56WheelPath.latest().last { it.kind == "tail" } }
                        release(ui, wheel, active, "beyond С")?.let(releaseFailures::add)

                        trace.select(route)
                        val over = checkNotNull(trace.at(trace.units(used)).cap)
                        release(ui, wheel, over, "over С")?.let(releaseFailures::add)
                        assertEquals("Releases beyond and over С", listOf("СЕЕ", "СЕЕ"),
                            submitted.drop(submissionsBeforeRelease))
                    } else {
                        trace.up()
                    }
                }
            }
        }
        val report = "$checked captured frames, ${uncovered.size} uncovered, ${jumps.size} over travel limit, " +
            "${releaseFailures.size}/2 owner releases failed. " +
            (uncovered.take(3) + jumps.take(3) + releaseFailures).joinToString()
        println("F100 $report")
        assertTrue(report, uncovered.isEmpty() && jumps.isEmpty() && releaseFailures.isEmpty())
    }

    private fun release(
        ui: ComposeUiTest, wheel: SemanticsNodeInteraction, active: F56WheelPath.Circle, label: String,
    ): String? {
        wheel.performTouchInput { up() }
        val radii = List(25) {
            ui.mainClock.advanceTimeByFrame()
            ui.onRoot().captureToImage().asAndroidBitmap().recycle()
            ui.runOnUiThread { F56WheelPath.latest().lastOrNull { it.kind == "tail" }?.r ?: 0f }
        }
        val shrinking = radii.zipWithNext().count { (before, after) -> after > 1f && after < before }
        return "Release $label, cap radius ${active.r} px before lift and $radii after"
            .takeUnless { radii.first() >= .8f * active.r && shrinking >= 2 && radii.last() == 0f }
    }

    @Test fun unobstructedCapFollowsTheStraightRetractionLine() = F80TrailContinuityTest().play("слово") { trace ->
        val probe = trace.field<Any>("probe")
        val ui = probe.field<ComposeUiTest>("ui")
        val wheel = probe.field<SemanticsNodeInteraction>("wheel")
        val start = probe.field<List<Offset>>("points").first()
        val finger = start + Offset(76f * trace.unit, 0f)

        trace.select(listOf(0))
        trace.at(trace.units(start + Offset(36f * trace.unit, 0f)))
        for (distance in 44..68 step 8) {
            wheel.performTouchInput { moveTo(start + Offset(distance * trace.unit, 0f), delayMillis = 16) }
            ui.mainClock.advanceTimeByFrame()
            ui.onRoot().captureToImage().asAndroidBitmap().recycle()
        }
        val held = trace.at(trace.units(finger))
        val cap = checkNotNull(held.cap) { "Unobstructed drag must draw a cap" }
        val tip = ui.runOnUiThread { F56WheelPath.latest().first { it.kind == "disc" }.center }
        assertTrue("Unobstructed cap at ${cap.center}, finger at $finger", (cap.center - finger).getDistance() < 1f)
        assertTrue("The dragged cap must be visible", cap.r.isFinite() && cap.r > 0f && covers(held.path, finger))

        wheel.performTouchInput { up() }
        val retraction = List(25) {
            ui.mainClock.advanceTimeByFrame()
            ui.onRoot().captureToImage().asAndroidBitmap().recycle()
            ui.runOnUiThread { F56WheelPath.latest().lastOrNull { it.kind == "tail" } }
        }
        val visible = retraction.filterNotNull()
        assertTrue("Must observe retraction through half reach: $retraction",
            visible.any { it.r / cap.r in 0.35f..0.65f } && retraction.first() != null && retraction.last() == null)
        for (sample in visible) {
            val reach = sample.r / cap.r
            val expected = tip + (cap.center - tip) * reach
            assertTrue("At reach $reach, drawn cap ${sample.center}, expected $expected",
                reach.isFinite() && reach > 0f && (sample.center - expected).getDistance() < 1f)
        }
    }

    @Test fun exactLetterCentersKeepTheDrawnPathFinite() = F80TrailContinuityTest().play("ьслепрее") { trace ->
        val probe = trace.field<Any>("probe")
        val ui = probe.field<ComposeUiTest>("ui")
        val wheel = probe.field<SemanticsNodeInteraction>("wheel")
        val points = probe.field<List<Offset>>("points")
        val route = listOf(1, 3, 6)

        trace.select(route)
        trace.at(trace.units(points[route.last()]))
        val discs = ui.runOnUiThread { F56WheelPath.latest().filter { it.kind == "disc" } }
        assertEquals("Selected discs", route.size, discs.size)
        val tip = discs.last().center
        val used = discs.first().center
        fun at(center: Offset): Path {
            trace.move(center + Offset(2f, 0f))
            ui.mainClock.advanceTimeByFrame()
            ui.runOnUiThread { F56WheelPath.reset() }
            wheel.performTouchInput { moveTo(center, delayMillis = 16) }
            return finitePath(ui, "Finger on $center")
        }
        assertTrue("Used center must still be painted", covers(at(used), used))
        assertTrue("Tip center must still be painted", covers(at(tip), tip))
        ui.runOnUiThread { F56WheelPath.reset() }
        wheel.performTouchInput { up() }
        finitePath(ui, "Release exactly on the tip")
    }

    private fun finitePath(ui: ComposeUiTest, label: String): Path {
        ui.mainClock.advanceTimeByFrame()
        ui.onRoot().captureToImage().asAndroidBitmap().recycle()
        val path = checkNotNull(ui.runOnUiThread { F56WheelPath.latestPath() }) { "$label: no fresh path" }
        val outline = path.approximate(.25f)
        assertTrue("$label: path must have finite, visible geometry",
            !path.isEmpty && outline.isNotEmpty() && outline.all { it.isFinite() })
        return path
    }

    private val F56WheelPath.Circle.center get() = Offset(x, y)

    private fun covers(path: Path, finger: Offset): Boolean {
        val pixel = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        try {
            Canvas(pixel).apply {
                translate(.5f, .5f)
                scale(4f, 4f)
                translate(-finger.x, -finger.y)
                drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG))
            }
            return pixel.getPixel(0, 0).ushr(24) >= 128
        } finally {
            pixel.recycle()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> Any.field(name: String): T =
        javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this) as T
}
