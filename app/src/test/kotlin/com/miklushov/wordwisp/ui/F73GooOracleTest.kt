package com.miklushov.wordwisp.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Region
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.GEN_VERSION
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
import com.miklushov.wordwisp.launchDate
import java.lang.management.ManagementFactory
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
        val visible = frames.count { it.cap != null }
        val entering = frames.count { it.cap?.let { cap -> cap.r < .8f * settled } == true }
        assertTrue("No visible cap after the opposite take", visible > 0)
        println("Opposite take: $visible visible caps over ${frames.size} frames, $entering below 80% of settled radius")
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

    @Test fun aSettledCapFollowsTheFingerWithinTheMovementLimit() = play("струна") {
        down(points[0])
        repeat(12) { tick() }
        val chord = points[3] - points[0]
        val inward = chord / chord.getDistance()
        val inside = points[0] + inward * 55f
        val outside = points[0] - inward * 65f
        move(inside)
        repeat(12) { tick() }
        val before = checkNotNull(tick().cap)
        move(outside)
        val after = checkNotNull(tick().cap)
        up()
        assertTrue("Fixture cap was still entering", minOf(before.r, after.r) >= .8f * settled)
        val jump = (after.center - before.center).getDistance()
        val limit = (outside - inside).getDistance() + settled
        assertTrue("Settled cap moved $jump px in one frame vs $limit px maximum", jump <= limit)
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

    @Test fun darkGlyphKeepsItsInkWhereTheTubeDoesNotCoverIt() = play("дружба") {
        val idle = tick(keepImage = true)
        val changed = take(3).map { it.offTubeDark(idle, points[3]).size }
        assertTrue("Dark glyph changed light-to-dark outside accent (pixel counts by frame): $changed",
            changed.all { it == 0 })
    }

    // Prevents: any wheel letter of either alphabet, at the start slot or a taken slot, going dark off the tube.
    // About 2.5 minutes: 118 takes of 7 captured frames each; the app has no slow-test task, so it stays here.
    @Test fun noWheelLetterTurnsDarkOutsideTheTube() {
        val failures = mutableListOf<String>()
        var takes = 0
        for (alphabet in listOf("абвгдеёжзийклмнопрстуфхцчшщъыьэюя", "triangleijklmnopqrstuvwxyz"))
            for (target in listOf(3, 4)) for ((i, first) in alphabet.withIndex()) {
                // Letters at slots 0 and target differ, so each letter meets both slots over the sweep.
                val other = alphabet[(i + target - 1) % alphabet.length]
                val fillers = alphabet.filter { it != first && it != other }.iterator()
                val word = String(CharArray(6) { if (it == 0) first else if (it == target) other else fillers.next() })
                play(word) {
                    val idle = tick(keepImage = true)
                    val frames = take(target)
                    takes++
                    if (!frames.all { it.selected == listOf(0, target) }) failures += "$word: take did not select [0, $target]"
                    for (frame in frames) for ((slot, letter) in listOf(0 to first, target to other)) {
                        val off = frame.offTubeDark(idle, points[slot])
                        if (off.isNotEmpty()) failures += "$word '$letter' slot $slot f${frame.number}: ${off.size} px, " +
                            off.take(3).joinToString { "(${it.x},${it.y} cover ${"%.2f".format(it.cover)})" }
                    }
                    frames.forEach { it.image?.recycle() }
                    idle.image?.recycle()
                }
            }
        println("Swept $takes takes, ${failures.size} off-tube findings")
        assertTrue("Dark glyph pixels off the tube:\n${failures.joinToString("\n")}", failures.isEmpty())
    }

    // Prevents: a fix that drops the dark ink where the tube does cover a letter, the start letter included.
    // Regression guard: green at 1b61a1f. Settled frames only; the tube covers both letters by f5.
    @Test fun lettersCoveredByTheTubeKeepDarkInk() = play("дружба") {
        val idle = tick(keepImage = true)
        val frames = take(3)
        val light = mutableListOf<String>()
        for (frame in frames.drop(4)) for ((slot, letter) in listOf(0 to 'Д', 3 to 'Ж')) {
            val covered = frame.inkPixels(idle, points[slot]).map { it to frame.coverage(it.first, it.second) }
                .filter { it.second >= .5f && Color.red(frame.image!!.getPixel(it.first.first, it.first.second)) >= 160 }
            if (covered.isNotEmpty()) light += "f${frame.number} $letter slot $slot: ${covered.size} covered ink px still light"
        }
        frames.forEach { it.image?.recycle() }
        idle.image?.recycle()
        assertTrue("Tube-covered ink stayed light:\n${light.joinToString("\n")}", light.isEmpty())
    }

    // Prevents: a fix that moves the frame at which a letter turns dark. A frame counts as flipped once at least
    // half of the letter's idle ink pixels are dark. Regression guard: green at 1b61a1f.
    @Test fun lettersTurnDarkAtTheSameFrameAsBefore() = play("дружба") {
        val idle = tick(keepImage = true)
        val frames = take(3)
        val flipped = listOf(0, 3).associateWith { slot ->
            frames.indexOfFirst { frame ->
                val ink = frame.inkPixels(idle, points[slot])
                ink.count { Color.red(frame.image!!.getPixel(it.first, it.second)) < 90 } * 2 >= ink.size
            }.let { if (it < 0) -1 else it + 1 }
        }
        frames.forEach { it.image?.recycle() }
        idle.image?.recycle()
        println("Flip frames by slot: $flipped")
        assertEquals("Flip frame by slot", FLIP_FRAMES, flipped)
    }

    // Prevents: a fix that changes the light theme, where the ink blends instead of flipping. Regression guard:
    // the wheel pixels of the idle frame and of the seven take frames hash to the value taken at 1b61a1f.
    @Test fun lightThemeWheelFramesAreUnchanged() = play("дружба", theme = "light") {
        val digest = MessageDigest.getInstance("SHA-256")
        val idle = tick(keepImage = true)
        for (frame in listOf(idle) + take(3)) {
            val image = checkNotNull(frame.image)
            val pixels = IntArray(box.width.toInt() * box.height.toInt())
            image.getPixels(pixels, 0, box.width.toInt(), box.left.toInt(), box.top.toInt(), box.width.toInt(), box.height.toInt())
            pixels.forEach { digest.update(byteArrayOf((it ushr 24).toByte(), (it shr 16).toByte(), (it shr 8).toByte(), it.toByte())) }
            image.recycle()
        }
        val hex = digest.digest().joinToString("") { "%02x".format(it) }
        println("Light wheel digest $hex")
        assertEquals("Light-theme wheel digest", LIGHT_WHEEL_DIGEST, hex)
    }

    // Prevents: the off-tube predicate going blind. A dark pixel (then a whole dark glyph) injected into a
    // letter far from the tube must be counted; the same frame uninjected counts zero.
    @Test fun offTubePredicateCountsInjectedDarkInkFarFromTheTube() = play("дружба") {
        val idle = tick(keepImage = true)
        val frame = take(3).first()
        val image = checkNotNull(frame.image).copy(Bitmap.Config.ARGB_8888, true)
        val far = frame.copy(image = image)
        val ink = far.inkPixels(idle, points[1])
        val before = far.offTubeDark(idle, points[1]).size
        image.setPixel(ink.first().first, ink.first().second, Color.rgb(25, 25, 25))
        val one = far.offTubeDark(idle, points[1]).size
        ink.forEach { image.setPixel(it.first, it.second, Color.rgb(25, 25, 25)) }
        val all = far.offTubeDark(idle, points[1]).size
        println("Injected: before $before, one pixel $one, whole glyph $all of ${ink.size}")
        assertEquals("Uninjected unselected letter", 0, before)
        assertEquals("One injected pixel", 1, one)
        assertTrue("Whole injected glyph counted $all of ${ink.size} ink pixels", all == ink.size && all >= 30)
    }

    @Test
    @Config(qualifiers = "en-rUS-w390dp-h844dp-port-night-mdpi")
    fun releaseDiscsRetractAlongTheirLinksWithoutSidewaysSteps() {
        val failures = mutableListOf<String>()
        for (tap in listOf(false, true)) {
            val frames = missReleaseFrames(tap)
            val held = frames.first().discs
            for (child in 1..held.lastIndex) {
                val toward = held[child - 1].center - held[child].center
                val length = toward.getDistance()
                val axis = toward / length
                val steps = frames.zipWithNext().mapIndexedNotNull { i, (before, after) ->
                    val a = before.discs.getOrNull(child) ?: return@mapIndexedNotNull null
                    val b = after.discs.getOrNull(child)?.takeIf { it.r >= 2f } ?: return@mapIndexedNotNull null
                    val step = b.center - a.center
                    val lateral = step.x * axis.y - step.y * axis.x
                    (i + 1) to lateral
                }
                val inward = frames.maxOf { frame ->
                    val delta = (frame.discs.getOrNull(child)?.center ?: held[child].center) - held[child].center
                    delta.x * axis.x + delta.y * axis.y
                }
                val label = "${releaseInput(tap)} disc ${child + 1}"
                if (inward < length / 2) failures += "$label traveled only ${releasePx(inward)} px toward its parent"
                val peak = steps.maxByOrNull { (_, lateral) -> abs(lateral) }
                if (peak != null && abs(peak.second) > 2f) {
                    failures += "$label F${peak.first - 1}→F${peak.first}: ${releasePx(abs(peak.second))} px " +
                        "sideways (limit 2.00 px)"
                }
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    @Config(qualifiers = "en-rUS-w390dp-h844dp-port-night-mdpi")
    fun releaseFirstLinkWidensIntoTubeWithoutAWidthJump() {
        val failures = mutableListOf<String>()
        for (tap in listOf(false, true)) {
            val widths = missReleaseFrames(tap, measureWidth = true).map { it.firstLinkWidth }
            val label = releaseInput(tap)
            val peak = widths.drop(1).max()
            if (peak < 48f) failures += "$label reached only ${releasePx(peak)} px (released tube needs 48.00 px)"
            val i = (1..widths.lastIndex).maxBy { abs(widths[it] - widths[it - 1]) }
            if (abs(widths[i] - widths[i - 1]) > 8f) {
                failures += "$label F${i - 1}→F$i: ${releasePx(widths[i - 1])} → ${releasePx(widths[i])} px " +
                    "(limit 8.00 px per frame)"
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    @Config(qualifiers = "en-rUS-w390dp-h844dp-port-night-mdpi")
    fun dragReleaseTailStaysHiddenAfterTuckingIntoTip() {
        val frames = missReleaseFrames(tap = false)
        assertTrue("Drag must draw an exposed tail before release", frames.first().exposedTail != null)
        val hidden = frames.indexOfFirst { it.exposedTail == null }
        assertTrue("Drag tail must tuck away", hidden > 0)
        val returns = ((hidden + 1)..frames.lastIndex).firstOrNull { frames[it].exposedTail != null }
        if (returns != null) {
            val before = checkNotNull(frames[hidden - 1].exposedTail)
            val after = checkNotNull(frames[returns].exposedTail)
            assertTrue("Drag tail hidden at F$hidden reappeared at F$returns, " +
                "${releasePx((after.center - before.center).getDistance())} px away", false)
        }
    }

    @Test
    @Config(qualifiers = "en-rUS-w390dp-h844dp-port-night-mdpi")
    fun rewindingTipRetainsItsRoundEndWithoutCorners() {
        var heldCenter = Offset.Zero
        var checked = 0
        val failures = mutableListOf<String>()
        missReleaseFrames(tap = false) { frame, discs, path ->
            if (discs.size != 3) return@missReleaseFrames
            val tip = discs.last()
            val parent = discs[1]
            if (frame == 0) heldCenter = tip.center
            else if ((tip.center - heldCenter).getDistance() < 2f || tip.r < 10f ||
                (tip.center - parent.center).getDistance() <= tip.r + parent.r) return@missReleaseFrames
            val outline = checkNotNull(path)
            val round = containsTipDisc(outline, tip, .95f)
            var peakTurn = 0.0
            var peakExcess = 0.0
            var sharpest = Offset.Zero
            var samples = 0
            measureRenderedTrailTurns(outline, "F$frame", span = 2f) { turn, excess, point ->
                if ((point - tip.center).getDistance() <= 3f * tip.r) {
                    peakTurn = maxOf(peakTurn, abs(turn))
                    // Adjacent chords distinguish a local corner from steady curvature on a shrinking cap.
                    if (excess > peakExcess) {
                        peakExcess = excess
                        sharpest = point
                    }
                    samples++
                }
            }
            assertTrue("F$frame must expose a measurable tip outline", samples > 0)
            val label = "F$frame: 95% disc contained=$round, peak turn ${releasePx(peakTurn.toFloat())}° " +
                "(limit 20°), excess turn ${releasePx(peakExcess.toFloat())}° (limit 4°) at $sharpest"
            val rounded = round && peakTurn <= 20 && peakExcess <= 4
            if (frame == 0) {
                assertTrue("Held tip control $label", rounded)
                println("Held tip control passed $label")
            } else {
                checked++
                if (!rounded) failures += label
            }
        }
        assertTrue("Must sample the moving tip before it merges into its parent", checked >= 2)
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    @Config(qualifiers = "en-rUS-w390dp-h844dp-port-night-mdpi")
    fun twoLetterReleaseWidensIntoTubeWithoutAWidthJump() {
        val failures = mutableListOf<String>()
        for (tap in listOf(false, true)) {
            val widths = missReleaseFrames(tap, measureWidth = true, word = "ei").map { it.firstLinkWidth }
            val label = releaseInput(tap)
            val peak = widths.drop(1).max()
            if (peak < 48f) failures += "$label reached only ${releasePx(peak)} px (released tube needs 48.00 px)"
            val i = (1..widths.lastIndex).maxBy { abs(widths[it] - widths[it - 1]) }
            if (abs(widths[i] - widths[i - 1]) > 8f) {
                failures += "$label F${i - 1}→F$i: ${releasePx(widths[i - 1])} → ${releasePx(widths[i])} px " +
                    "(limit 8.00 px per frame)"
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    // Prevents a long released stroke from losing most of a visible link in a single redraw.
    @Test fun longReleasedLinksDoNotSkipTheVisibleRewind() {
        val findings = mutableListOf<String>()
        for (slots in listOf(listOf(0, 4), listOf(0, 4, 1), listOf(0, 4, 1, 5),
            listOf(0, 4, 1, 5, 2), listOf(0, 4, 1, 5, 2, 6),
            listOf(0, 4, 1, 5, 2, 6, 3), listOf(0, 4, 1, 5, 2, 6, 3, 7))) {
            for (tap in listOf(false, true)) play("triangle", tapMode = tap) {
                for ((i, slot) in slots.withIndex()) {
                    if (tap) tapAt(points[slot]) else if (i == 0) down(points[slot]) else move(points[slot])
                    repeat(12) { softwareFrame().image?.recycle() }
                }
                val held = softwareFrame()
                assertEquals("Fixture selected slots", slots.sorted(), held.selected)
                assertEquals("Fixture held disc count", slots.size, held.discs.size)
                if (tap) submit() else up()
                val frames = listOf(held) + List(28) { softwareFrame() }
                assertEquals("Fixture submitted word", slots.map { "triangle"[it] }.joinToString("").uppercase(Locale.ROOT),
                    submitted.single().uppercase(Locale.ROOT))
                val name = "${slots.size}-${releaseInput(tap)}"
                val steps = frames.zipWithNext().flatMapIndexed { i, (a, b) ->
                    (1 until minOf(a.discs.size, b.discs.size)).mapNotNull { j ->
                        val before = a.discs[j].center - a.discs[j - 1].center
                        val after = b.discs[j].center - b.discs[j - 1].center
                        val change = before.getDistance() - after.getDistance()
                        if (a.discs[j].r >= 10f && b.discs[j].r >= 10f && change > .45f *
                            (held.discs[j].center - held.discs[j - 1].center).getDistance())
                            "$name F$i→F${i + 1} link $j: ${releasePx(before.getDistance())} → ${releasePx(after.getDistance())} px"
                        else null
                    }
                }
                for (frame in frames) frame.image?.recycle()
                findings += steps
            }
        }
        assertTrue(findings.joinToString("\n"), findings.isEmpty())
    }

    // Prevents the reduced-motion release from cutting straight from solid ink to the idle wheel.
    // Also prevents the fading fill from swallowing its dark-theme letters.
    @Test fun reducedMotionReleasedTrailFades() {
        val failures = mutableListOf<String>()
        for (tap in listOf(false, true)) play("stone", tapMode = tap, reduced = true) {
            val idle = softwareFrame()
            if (tap) tapAt(points[0]) else down(points[0])
            repeat(8) { softwareFrame().image?.recycle() }
            if (tap) tapAt(points[1]) else move(points[1])
            repeat(8) { softwareFrame().image?.recycle() }
            val held = softwareFrame()
            val sample = held.origin + points[0] + Offset(-14f, 0f)
            fun Frame.red() = Color.red(checkNotNull(image).getPixel(sample.x.toInt(), sample.y.toInt()))
            val bright = held.red()
            val dark = idle.red()
            assertTrue("Fixture samples visible trail ink", bright - dark >= 100)
            if (tap) submit() else up()
            val idleImage = checkNotNull(idle.image)
            val glyphs = points.take(2).map { point ->
                held.inkPixels(idle, point).filter { (x, y) -> Color.red(idleImage.getPixel(x, y)) > 210 }
            }
            assertTrue("Fixture must have solid strokes in both glyphs", glyphs.all { it.size >= 8 })
            val frames = (1..12).map { softwareFrame() }
            val shades = frames.map { it.red() }
            val ratios = frames.map { frame ->
                val image = checkNotNull(frame.image)
                glyphs.mapIndexed { slot, ink ->
                    val point = frame.origin + points[slot] + Offset(-14f, 0f)
                    val background = image.getPixel(point.x.toInt(), point.y.toInt())
                    val samples = ink.map { (x, y) -> contrast(image.getPixel(x, y), background) }.sorted()
                    samples[samples.size / 2]
                }.min()
            }
            if (ratios.any { it < 1.5 }) {
                failures += "${releaseInput(tap)}: dark glyph nearly blends into the trail. " +
                    "Median stroke contrast by frame: ${ratios.map { "%.2f".format(Locale.ROOT, it) }}"
            }
            frames.forEach { it.image?.recycle() }
            assertEquals("Fixture must submit the two selected letters", "ST", submitted.single().uppercase(Locale.ROOT))
            assertEquals("Fixture must return to idle", dark, shades.last())
            if (shades.none { it in (dark + 10)..(bright - 10) })
                failures += "${releaseInput(tap)}: solid $bright, idle $dark, release red samples $shades"
            held.image?.recycle()
            idleImage.recycle()
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    // Prevents an undone link from cutting straight from solid ink to the idle wheel.
    @Test fun reducedMotionBacktrackFadesRemovedLink() {
        val failures = mutableListOf<String>()
        for (theme in listOf("light", "dark")) for (tap in listOf(false, true)) {
            play("stone", tapMode = tap, theme = theme, reduced = true) {
                val bridge = (points[0] + points[1]) / 2f
                val idle = softwareFrame().let { frame ->
                    frame.inkAtPixel(bridge).also { frame.image?.recycle() }
                }
                if (tap) tapAt(points[0]) else down(points[0])
                repeat(8) { softwareFrame().image?.recycle() }
                if (tap) tapAt(points[1]) else move(points[1])
                repeat(8) { softwareFrame().image?.recycle() }
                val held = softwareFrame().let { frame ->
                    frame.inkAtPixel(bridge).also { frame.image?.recycle() }
                }
                assertTrue("Visible bridge fixture: $idle -> $held", abs(held - idle) > 50)
                if (tap) tapAt(points[1]) else move(points[0])
                val frames = List(16) { softwareFrame() }
                val shades = frames.map { it.inkAtPixel(bridge) }
                frames.forEach { it.image?.recycle() }
                assertEquals("Backtrack must keep the first letter selected", listOf(0), frames.last().selected)
                assertEquals("Removed bridge must return to idle", idle, shades.last())
                if (shades.none { it in inkBetween(idle, held) })
                    failures += "$theme ${if (tap) "tap" else "drag"} backtrack bridge: $held -> $shades, idle $idle"
                if (!tap) up()
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    private fun inkBetween(a: Int, b: Int) = (minOf(a, b) + 8)..(maxOf(a, b) - 8)

    private fun Frame.inkAtPixel(point: Offset): Int {
        val pixel = origin + point
        val color = checkNotNull(image).getPixel(pixel.x.toInt(), pixel.y.toInt())
        return Color.red(color) + Color.green(color) + Color.blue(color)
    }

    // Prevents a delayed verdict from launching large copies of letters that should have left their slots.
    @Test fun lateVerdictDoesNotRestoreChildDepartureDiscs() {
        val findings = mutableListOf<String>()
        for (verdict in listOf(Trace.Grid(0), Trace.Bonus)) runAndroidComposeUiTest<ComponentActivity> {
            val host = requireNotNull(activity)
            runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
            val letters = "stone"
            val submitted = mutableListOf<String>()
            var departures = emptyList<WheelDeparture>()
            var reply: ((Trace) -> Unit)? = null
            setContent {
                CompositionLocalProvider(LocalGameSettings provides GameSettings(theme = "dark", sound = false, haptics = false)) {
                    PlayArea(letters, 230.dp, 320.dp, 45.dp, false, 0, rememberPalette(), { _, _ -> },
                        Modifier, null, {}) { word, starts, result ->
                        submitted += word
                        departures = starts
                        reply = result
                    }
                }
            }
            mainClock.advanceTimeBy(900)
            waitForIdle()
            val probe = Probe(this, letters, submitted, host.window.decorView)
            mainClock.autoAdvance = false
            for (i in 0..2) {
                if (i == 0) probe.down(probe.points[i]) else probe.move(probe.points[i])
                repeat(12) { probe.softwareFrame().image?.recycle() }
            }
            probe.up()
            repeat(6) { probe.softwareFrame().image?.recycle() }
            val diameters = runOnUiThread {
                assertEquals("Fixture must submit three departure slots", 3, departures.size)
                val sizes = departures.map { it.diameterPx() }
                checkNotNull(reply)(verdict)
                sizes
            }
            if (diameters.drop(1).any { it > 2f }) findings += "$verdict F6 child departure diameters: ${diameters.drop(1).map { releasePx(it) }} px, limit 2 px"
        }
        assertTrue(findings.joinToString("\n"), findings.isEmpty())
    }

    // Reordering slots must not teleport a still-visible released disc.
    @Test fun shuffleDoesNotTeleportReleasedDiscs() = play("stone") {
        val limit = restingShuffleStep()
        for (i in points.indices) {
            if (i == 0) down(points[i]) else move(points[i])
            repeat(12) { softwareFrame().image?.recycle() }
        }
        up()
        fun discs() = softwareFrame().also { it.image?.recycle() }.discs
        repeat(2) { discs() }
        var before = discs()
        assertEquals(5, before.size)
        shuffle()
        repeat(3) { frame ->
            val after = discs()
            assertTrue("Released trail must still be visible", after.isNotEmpty())
            val step = before.zip(after).maxOf { (a, b) -> (a.center - b.center).getDistance() }
            assertTrue("Shuffle F${frame + 3}→F${frame + 4}: ${releasePx(step)} px, rest max ${releasePx(limit)} px",
                step <= limit)
            before = after
        }
    }

    private fun containsTipDisc(outline: Path, tip: F56WheelPath.Circle, fraction: Float): Boolean {
        val radius = 4 * tip.r * fraction
        val x = 4 * tip.x
        val y = 4 * tip.y
        val clip = Region(floor(x - radius).toInt(), floor(y - radius).toInt(),
            ceil(x + radius).toInt(), ceil(y + radius).toInt())
        val scaled = Path(outline).apply { transform(Matrix().apply { setScale(4f, 4f) }) }
        val ink = Region().apply { setPath(scaled, clip) }
        val disc = Path().apply { addCircle(x, y, radius, Path.Direction.CCW) }
        return !Region().apply { setPath(disc, clip) }.op(ink, Region.Op.DIFFERENCE)
    }

    private fun missReleaseFrames(
        tap: Boolean, measureWidth: Boolean = false, word: String = "eip",
        inspectOutline: ((Int, List<F56WheelPath.Circle>, Path?) -> Unit)? = null,
    ): List<ReleaseFrame> {
        val frames = mutableListOf<ReleaseFrame>()
        runAndroidComposeUiTest<ComponentActivity> {
            val host = requireNotNull(activity)
            runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
            val engine = host.motionEngine()
            val run = BloomRun.start(engine, seed = 0, now = 0)
            assertEquals("Fixture must reject the word", Trace.None, run.submit(engine, word, 0).second.trace)
            val prefs = host.getSharedPreferences("goo-release", Context.MODE_PRIVATE)
            check(prefs.edit().clear().putString(LANGUAGE_KEY, "en").putString("active-board", "bloom")
                .putInt("generator", GEN_VERSION).putBoolean("tapMode", tap)
                .putBoolean("sound", false).putBoolean("haptics", false).putString("theme", "dark").commit())
            setContent { App(engine, prefs, today = { launchDate }, now = { 0L }, monotonic = { 0L }, bootCount = { 1 }) }
            waitUntil("Bloom wheel", 10_000) { motionTagExists("wheel") }
            mainClock.advanceTimeBy(900)
            waitForIdle()
            val wheel = motionTag("wheel")
            val bounds = wheel.fetchSemanticsNode().boundsInRoot
            val points = motionTracePoints(word)
            val decor = host.window.decorView
            val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
            val software = Canvas(bitmap)
            var accent: Int? = null
            mainClock.autoAdvance = false

            fun redraw(): List<F56WheelPath.Circle> {
                F56WheelPath.reset()
                bitmap.eraseColor(0)
                decor.draw(software)
                return F56WheelPath.latest()
            }
            fun settleInput() = repeat(12) {
                mainClock.advanceTimeByFrame()
                runOnUiThread { redraw() }
            }
            fun sample() = runOnUiThread {
                val circles = redraw()
                val discs = circles.filter { it.kind == "disc" }
                val width = if (measureWidth && discs.size >= 2) {
                    if (accent == null) {
                        val edge = discs[0].center + bounds.topLeft - Offset(.85f * discs[0].r, 0f)
                        accent = bitmap.getPixel(edge.x.toInt(), edge.y.toInt())
                    }
                    firstLinkWidth(bitmap, bounds.topLeft, checkNotNull(accent), discs[0], discs[1])
                } else 0f
                inspectOutline?.invoke(frames.size, discs, F56WheelPath.latestPath())
                frames += ReleaseFrame(discs, circles.firstOrNull { it.kind == "tail" }, width)
            }

            try {
                if (tap) {
                    for (point in points) {
                        wheel.performTouchInput { click(point) }
                        settleInput()
                    }
                } else {
                    wheel.performTouchInput { down(points.first()) }
                    settleInput()
                    for (point in points.drop(1)) {
                        wheel.performTouchInput { moveTo(point, delayMillis = 0) }
                        settleInput()
                    }
                    val inward = Offset(bounds.width / 2, bounds.height / 2) - points.last()
                    wheel.performTouchInput { moveTo(points.last() + inward / inward.getDistance() * 50f, delayMillis = 0) }
                    settleInput()
                }
                assertTrue("Bloom must display the $word draft",
                    onAllNodesWithText(word.uppercase(Locale.ROOT)).fetchSemanticsNodes().isNotEmpty())
                val feedbackBefore = runOnUiThread { feedbackRequests }
                sample()
                if (tap) motionTag("submit").performTouchInput { click() }
                else wheel.performTouchInput { up() }
                repeat(40) {
                    mainClock.advanceTimeByFrame()
                    sample()
                }
                assertEquals("Bloom must receive the submission and its verdict", 2,
                    runOnUiThread { feedbackRequests } - feedbackBefore)
                assertEquals("Held disc count must match the draft", word.length, frames.first().discs.size)
                assertTrue("Released trail must finish retracting", frames.last().discs.isEmpty())
            } finally {
                bitmap.recycle()
            }
        }
        return frames
    }

    private fun firstLinkWidth(
        bitmap: Bitmap, origin: Offset, accent: Int, from: F56WheelPath.Circle, to: F56WheelPath.Circle,
    ): Float {
        val chord = to.center - from.center
        if (chord == Offset.Zero) return 0f
        val normal = Offset(-chord.y, chord.x) / chord.getDistance()
        val middle = (from.center + to.center) / 2f + origin
        fun edge(direction: Float): Float {
            for (quarter in 0..200) {
                val p = middle + normal * (direction * quarter / 4f)
                val color = bitmap.getPixel(p.x.toInt(), p.y.toInt())
                val difference = abs(Color.red(color) - Color.red(accent)) +
                    abs(Color.green(color) - Color.green(accent)) + abs(Color.blue(color) - Color.blue(accent))
                if (difference >= 85) return quarter / 4f
            }
            return 50f
        }
        return edge(-1f) + edge(1f)
    }

    private data class ReleaseFrame(
        val discs: List<F56WheelPath.Circle>, val tail: F56WheelPath.Circle?, val firstLinkWidth: Float,
    ) {
        val exposedTail get() = tail?.takeIf { cap ->
            val tip = discs.lastOrNull() ?: return@takeIf false
            (cap.center - tip.center).getDistance() + cap.r > tip.r + .5f
        }
    }

    private fun releaseInput(tap: Boolean) = if (tap) "Tap submit" else "Drag release"
    private fun releasePx(pixels: Float) = "%.2f".format(Locale.ROOT, pixels)

    // Prevents: a wheel letter going light on its own still-parked bonus disc when that frame is redrawn, in the dark
    // theme. Each frame is drawn through a software canvas, which holds no display lists, so every draw block runs
    // again against the current tube, as after any invalidation on a device. The verdict arrives 0 to 3 frames after
    // the release, as in Bloom. Only parked frames count: the disc of letter i waits 24 ms * i, which at 16 ms a frame
    // is frames 1 to 2 + 24 * i / 16 after the verdict. The light letter after its disc unparks is older, not checked.
    @Test fun darkThemeParkedBonusDiscKeepsDarkGlyph() {
        val failures = mutableListOf<String>()
        for (late in 0..3) runAndroidComposeUiTest<ComponentActivity> {
            val host = requireNotNull(activity)
            runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
            val letters = "дружба"
            val level = Level(Tier.HARD, letters, letters, listOf(Placed(letters, 0, 0, 0)), emptyList(), emptyList(), 0.0, 0, 0)
            val replies = mutableListOf<(Trace) -> Unit>()
            setContent {
                CompositionLocalProvider(LocalGameSettings provides GameSettings(theme = "dark", sound = false, haptics = false)) {
                    PlayGame(level, Modifier, remember { mutableStateOf(GameProgress(emptySet())) }) { _, _, respond ->
                        replies += respond
                    }
                }
            }
            val wheel = motionTag("wheel")
            val bounds = wheel.fetchSemanticsNode().boundsInRoot
            val centers = letters.indices.map { motionTag("letter:$it").fetchSemanticsNode().boundsInRoot.center }
            val unit = bounds.width / 300f
            val root = host.window.decorView
            mainClock.autoAdvance = false
            fun frame(): Bitmap {
                mainClock.advanceTimeByFrame()
                return runOnUiThread {
                    Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }
                }
            }
            fun Bitmap.near(slot: Int, dx: Float, dy: Float) =
                getPixel((centers[slot].x + dx).toInt(), (centers[slot].y + dy).toInt())
            val idle = frame()
            val ink = letters.indices.map { slot ->
                (-16..16).flatMap { dy -> (-16..16).map { dx -> dx.toFloat() to dy.toFloat() } }
                    .filter { Color.red(idle.near(slot, it.first, it.second)) > 215 }
            }
            wheel.performTouchInput { down(centers[0] - bounds.topLeft) }
            repeat(12) { frame() }
            for (slot in 1..4) {
                wheel.performTouchInput { moveTo(centers[slot] - bounds.topLeft, delayMillis = 0L) }
                repeat(8) { frame() }
            }
            val accent = frame().near(0, 0f, -22 * unit)
            wheel.performTouchInput { up() }
            repeat(late) { frame() }
            runOnUiThread { replies.single()(Trace.Bonus) }
            val frames = List(8) { frame() }
            for (slot in 0..4) for (n in 1..2 + 24 * slot / 16) {
                val image = frames[n - 1]
                val rim = .88f * wheelDiscRadius(start = slot == 0) * unit
                assertTrue("Fixture: no disc behind slot $slot at frame $n, verdict $late late", (0 until 32).all {
                    val angle = it * Math.PI / 16
                    image.near(slot, rim * cos(angle).toFloat(), rim * sin(angle).toFloat()) == accent
                })
                val ratios = ink[slot].map { contrast(image.near(slot, it.first, it.second), accent) }.sorted()
                assertTrue("Fixture: no ink at slot $slot", ratios.size >= 30)
                // All but the lightest-contrast tenth of the glyph's solid pixels.
                val ratio = ratios[ratios.size / 10]
                if (ratio < 4.5) failures += "verdict $late late, ${letters[slot]} slot $slot frame $n: ${"%.2f".format(ratio)}:1"
            }
        }
        assertTrue("Glyph unreadable on its parked bonus disc:\n${failures.joinToString("\n")}", failures.isEmpty())
    }

    private fun contrast(a: Int, b: Int): Double {
        val x = ColorUtils.calculateLuminance(a)
        val y = ColorUtils.calculateLuminance(b)
        return (maxOf(x, y) + .05) / (minOf(x, y) + .05)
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

    private fun play(letters: String, tapMode: Boolean = false, theme: String = "dark",
        reduced: Boolean = false, action: Probe.() -> Unit) {
        val before = RuntimeEnvironment.getFontScale()
        RuntimeEnvironment.setFontScale(2f)
        try {
            runAndroidComposeUiTest<ComponentActivity>(androidx.compose.ui.test.ComposeUiTestConfig(
                effectContext = object : androidx.compose.ui.MotionDurationScale {
                    override val scaleFactor = if (reduced) 0f else 1f
                },
            )) {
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
                        theme = theme, sound = false, haptics = false, tapMode = tapMode,
                    )) {
                        GameScreen(level, { word, _ -> submitted.add(word).let { Trace.None } }, {})
                    }
                }
                val probe = Probe(this, letters, submitted, host.window.decorView)
                mainClock.autoAdvance = false
                probe.action()
            }
        } finally {
            RuntimeEnvironment.setFontScale(before)
        }
    }

    private class Probe(private val ui: ComposeUiTest, letters: String, val submitted: List<String>, private val decor: View) {
        private val wheel = ui.motionTag("wheel")
        private val bounds = wheel.fetchSemanticsNode().boundsInRoot
        private val glyphs = letters.indices.map { ui.motionTag("letter:$it") }
        val points = glyphs.map { it.fetchSemanticsNode().boundsInRoot.center - bounds.topLeft }
        val settled = 20.4f * bounds.width / 300
        private var number = 0
        fun down(at: Offset) = wheel.performTouchInput { down(at) }
        fun move(at: Offset) = wheel.performTouchInput { moveTo(at, delayMillis = 0L) }
        fun up() = wheel.performTouchInput { up() }
        fun tapAt(at: Offset) = wheel.performTouchInput { click(at) }
        fun submit() = ui.motionTag("submit").performTouchInput { click() }
        fun shuffle() = ui.motionTag("shuffle").performTouchInput { click() }

        fun restingShuffleStep(): Float {
            // Follow the letters, since the slot tags change hands at the press.
            fun centers() = glyphs.map { it.fetchSemanticsNode() }
                .associate { it.config[SemanticsProperties.Text].single().text to it.boundsInRoot.center }
            // A five-letter shuffle can move every letter by only one slot. Measure a full two-slot glide.
            val adjacent = (points[0] - points[1]).getDistance()
            val far = (points[0] - points[2]).getDistance()
            var previous = centers()
            var peak = 0f
            repeat(12) {
                val start = previous
                shuffle()
                repeat(48) {
                    ui.mainClock.advanceTimeByFrame()
                    val next = centers()
                    for ((letter, point) in previous) peak = maxOf(peak, (next.getValue(letter) - point).getDistance())
                    previous = next
                }
                if (start.any { (letter, point) -> (previous.getValue(letter) - point).getDistance() > (far + adjacent) / 2 })
                    return peak.also { check(it > 0f) }
            }
            error("No two-slot shuffle observed")
        }

        fun softwareFrame(): Frame {
            ui.mainClock.advanceTimeByFrame()
            val selected = glyphs.indices.filter {
                glyphs[it].fetchSemanticsNode().config[SemanticsProperties.Selected]
            }
            return ui.runOnUiThread {
                val root = decor
                val image = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
                F56WheelPath.reset()
                root.draw(Canvas(image))
                Frame(++number, F56WheelPath.latestPath(), F56WheelPath.latest(), selected, image, bounds.topLeft)
            }
        }

        val box get() = bounds
        /** The F73 gesture: press slot 0, settle, jump just past [slot]; returns seven captured frames, then lifts. */
        fun take(slot: Int): List<Frame> {
            down(points[0])
            repeat(12) { tick() }
            val chord = points[slot] - points[0]
            move(points[slot] + chord / chord.getDistance() * 24f)
            return List(7) { tick(keepImage = true) }.also { up() }
        }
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

        /** Pixels near [glyph] that are ink (light) in [idle]. */
        fun inkPixels(idle: Frame, glyph: Offset): List<Pair<Int, Int>> {
            val idleImage = checkNotNull(idle.image)
            val point = glyph + origin
            return (point.y.toInt() - 20..point.y.toInt() + 20).flatMap { y ->
                (point.x.toInt() - 20..point.x.toInt() + 20).map { x -> x to y }
            }.filter { Color.red(idleImage.getPixel(it.first, it.second)) > 160 }
        }

        /** Share of root pixel (x, y) the tube covers, from a 16x16 supersample; 0 when no tube is drawn. */
        fun coverage(x: Int, y: Int): Float {
            val mask = raster16 ?: return 0f
            var hits = 0
            for (j in 0 until 16) for (i in 0 until 16) {
                if (mask.at(Offset(x - origin.x + (i + .5f) / 16, y - origin.y + (j + .5f) / 16))) hits++
            }
            return hits / 256f
        }

        // Dark now, light when idle, and the tube covers under half of the pixel. Half coverage, measured by
        // supersampling, is the line: the 1x antialiased mask disagrees with it around 0.5 (alpha 117 at 0.54).
        fun offTubeDark(idle: Frame, glyph: Offset): List<Hit> {
            val image = checkNotNull(image)
            return inkPixels(idle, glyph).filter { Color.red(image.getPixel(it.first, it.second)) < 90 }
                .map { Hit(it.first, it.second, coverage(it.first, it.second)) }.filter { it.cover < .5f }
        }

        private val raster16 by lazy { raster(16f) }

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

    private class Hit(val x: Int, val y: Int, val cover: Float)

    private data class Mask(val pixels: IntArray, val width: Int, val height: Int,
                            val left: Int, val top: Int, val scale: Float) {
        fun at(point: Offset): Boolean {
            val x = floor((point.x - left) * scale).toInt()
            val y = floor((point.y - top) * scale).toInt()
            return x in 0 until width && y in 0 until height && Color.alpha(pixels[y * width + x]) >= 128
        }
    }
}

// Taken at 1b61a1f; see lettersTurnDarkAtTheSameFrameAsBefore and lightThemeWheelFramesAreUnchanged.
private val FLIP_FRAMES = mapOf(0 to 1, 3 to 1)
private const val LIGHT_WHEEL_DIGEST = "77f539aa5a4e27eca3acdc9da5b80f227988d097a7d3a5f4d8e8c144953cae03"

private val F56WheelPath.Circle.center get() = Offset(x, y)


@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F73GooPerfProbe {
    @Test fun fiveLetterDrawAndPostReleaseIdle() = probe("system")

    // Prevents: the dark theme's second, clipped letter layer (never composed in light) breaking the draw budget.
    @Test fun darkFiveLetterDrawAndPostReleaseIdle() = probe("dark")

    private fun probe(theme: String) = runAndroidComposeUiTest<ComponentActivity> {
        val host = requireNotNull(activity)
        runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
        val level = Level(Tier.MEDIUM, "stone", "stone", listOf(Placed("stone", 0, 0, 0)),
            emptyList(), emptyList(), 0.0, 0, 0)
        setContent {
            CompositionLocalProvider(LocalGameSettings provides GameSettings(theme = theme, sound = false, haptics = false)) {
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
            println("F73 $theme $label median ms/draw=$medianMillis, bytes/draw=$medianBytes")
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
