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
        captureTraces(isolateSegments = true) { frame ->
            frame.measure(isolate = true) { segment, profile, cap, distance ->
                var hasWaist = false
                val boundaries = listOf(segment.from.r, distance - segment.to.r)
                for (i in 1 until profile.lastIndex) {
                    val gap = boundaries.minOf { abs(axis(i) - it) }
                    if (gap > cap) continue
                    val left = shoulder(profile, i, -1, cap) ?: continue
                    val right = shoulder(profile, i, 1, cap) ?: continue
                    hasWaist = true
                    val depth = minOf(profile[left], profile[right]) - profile[i]
                    val group = "${frame.event}/${segment.name}"
                    if (depth > (worst[group]?.first ?: 0f)) {
                        worst[group] = depth to ("$frame ${segment.name}, x=${px(axis(i))} px: " +
                            "${px(profile[left])} → ${px(profile[i])} → ${px(profile[right])} px " +
                            "within ${px(gap)} px of circle boundary (limit ${px(cap)} px)")
                    }
                }
                if (frame.trace == "slow" && frame.number == 30 && segment.name == "S→T") {
                    println("$frame ${segment.name} isolated outline: ${px(profile.min())}–${px(profile.max())} px, waist=$hasWaist")
                }
            }
        }
        assertTrue(worst.values.joinToString("\n") { it.second }, worst.isEmpty())
    }

    @Test fun noBackgroundSlitBetweenOpposingAccentPixels() {
        val witnesses = linkedMapOf<String, String>()
        var excluded = 0
        val directions = listOf(Triple(1, 0, 2), Triple(0, 1, 2), Triple(1, 1, 1), Triple(1, -1, 1))
        captureTraces { frame ->
            val mask = frame.mask() ?: return@captureTraces
            val exterior = mask.exterior()
            val cap = frame.fingerCap
            val segments = frame.segments()
            val fingerTube = segments.lastOrNull { it.tail }
            val halfWidth = frame.capRadius
            // Add both radii to the allowed edge-to-edge gap.
            val nearOtherTube = cap != null && segments.any {
                !it.tail && Axis(it.from.center, it.to.center).distanceSquared(cap.center) <=
                    squared(cap.r + halfWidth + 2 * halfWidth)
            }
            val selfContacts = mutableListOf<String>()
            var count = 0
            var first = ""
            for (y in 0 until mask.height) for (x in 0 until mask.width) {
                if (mask[x, y]) continue
                val direction = directions.firstOrNull { (dx, dy, steps) ->
                    mask.opposed(x, y, dx, dy, steps) &&
                        // A slit has facing boundaries along the gap. A scan grazing
                        // a single antialiased edge can have one spurious opposed pair.
                        (mask.opposed(x - dy, y + dx, dx, dy, steps) ||
                            mask.opposed(x + dy, y - dx, dx, dy, steps))
                }
                val slit = !exterior[y * mask.width + x] || direction != null
                if (frame.trace == "slow" && frame.number == 45 && mask.point(x, y) == "(222,646)") {
                    println("$frame pixel (222,646): alpha=${mask.alpha(x, y)}/255, exterior=${exterior[y * mask.width + x]}, slit=$slit")
                }
                if (!slit) continue
                val point = Offset(mask.x0 + x + .5f, mask.y0 + y + .5f) - frame.origin
                if (nearOtherTube && fingerTube != null &&
                    cap.isNearRoundEnd(point, fingerTube.from.center)
                ) {
                    selfContacts += mask.point(x, y)
                } else if (count++ == 0) first = mask.point(x, y)
            }
            if (selfContacts.isNotEmpty()) {
                excluded += selfContacts.size
                println("$frame: ${selfContacts.size} excluded cap self-contact slit pixels at $selfContacts")
            }
            if (count > 0) {
                val key = if (frame.trace == "slow" && frame.number == 45) "reference-045" else frame.event
                witnesses.putIfAbsent(key, "$frame: $count slit pixels, first at $first")
            }
        }
        println("Excluded cap self-contact slit pixels: $excluded")
        assertTrue(witnesses.values.joinToString("\n"), witnesses.isEmpty())
    }

    private fun F56WheelPath.Circle.isNearRoundEnd(point: Offset, tip: Offset): Boolean {
        val towardCap = center - tip
        val length = towardCap.getDistance()
        if (length == 0f) return false
        val offset = point - center
        val along = (offset.x * towardCap.x + offset.y * towardCap.y) / length
        // Behind the cap, the nearest point on its round end is one of the two seams.
        if (along >= 0f) return abs(offset.getDistance() - r) <= r
        val across = abs(offset.x * towardCap.y - offset.y * towardCap.x) / length
        return squared(along) + squared(across - r) <= squared(r)
    }

    @Test fun middleOfEachSegmentHasTubeWidth() {
        val failures = linkedMapOf<String, Pair<Float, String>>()
        val sampled = mutableSetOf<Boolean>()
        captureTraces(isolateSegments = true) { frame ->
            frame.measure(isolate = true) { segment, profile, cap, distance ->
                val settled = segment.from.r >= segment.fromFinal(frame.unit) - .25f &&
                    segment.to.r >= segment.toFinal(frame.unit) - .25f
                val upper = 1.1f * 2 * cap
                val lower = .9f * 2 * cap
                for (i in profile.indices) {
                    val x = axis(i)
                    if (x <= segment.from.r + cap || distance - x <= segment.to.r + cap) continue
                    sampled += segment.tail
                    val width = profile[i]
                    val excess = maxOf(width - upper, if (settled) lower - width else 0f)
                    val key = "${frame.event}/${segment.name}"
                    if (excess > .5f && excess > (failures[key]?.first ?: 0f)) {
                        val bound = if (width > upper) "maximum ${px(upper)}" else "settled minimum ${px(lower)}"
                        failures[key] = excess to ("$frame ${segment.name}, x=${px(x)} px: " +
                            "${px(width)} px wide, $bound px (r_cap=${px(cap)} px)")
                    }
                }
            }
        }
        assertEquals("Sampled both link and finger tube middles", setOf(false, true), sampled)
        assertTrue(failures.values.joinToString("\n") { it.second }, failures.isEmpty())
    }

    @Test fun selectionStaysWithinDiscsTubesAndFilletZones() {
        val failures = linkedMapOf<String, Pair<Float, String>>()
        captureTraces { frame ->
            val mask = frame.mask() ?: return@captureTraces
            val cap = frame.capRadius
            val tubes = frame.segments().map { Axis(it.from.center, it.to.center) }
            val discs = frame.circles.map {
                it.center to squared(it.r + if (it.kind == "disc") cap else 0f)
            }
            val allowedTubeRadius = squared(1.1f * cap)
            var accent = 0
            var extra = 0
            var witness = ""
            for (y in 0 until mask.height) for (x in 0 until mask.width) {
                if (!mask[x, y]) continue
                accent++
                val point = Offset(mask.x0 + x + .5f, mask.y0 + y + .5f) - frame.origin
                if (discs.any { (center, limit) -> (point - center).getDistanceSquared() <= limit }) continue
                if (tubes.any { it.distanceSquared(point) <= allowedTubeRadius }) continue
                if (extra++ == 0) witness = mask.point(x, y)
            }
            if (accent == 0) return@captureTraces
            val fraction = 100f * extra / accent
            val measurement = "$frame: $extra/$accent accent pixels outside the allowed envelope (${px(fraction)}% vs 1.00%)"
            if (frame.trace == "fast" && frame.number == 29) println(measurement)
            if (fraction > 1f && fraction > (failures[frame.trace]?.first ?: 0f)) {
                failures[frame.trace] = fraction to "$measurement, e.g. $witness"
            }
        }
        assertTrue(failures.values.joinToString("\n") { it.second }, failures.isEmpty())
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

    @Test fun widthStaysAtTheSettledTubeMinimumDuringTouch() {
        val failures = mutableListOf<String>()
        val sampled = mutableSetOf<Boolean>()
        var entranceEnded = false
        var previousCap: F56WheelPath.Circle? = null
        var buds = 0
        var capMoves = 0
        captureTraces(isolateSegments = true) { frame ->
            if (!frame.fingerDown) {
                entranceEnded = false
                previousCap = null
                return@captureTraces
            }
            val cap = frame.fingerCap
            val previous = previousCap
            previousCap = cap
            val settled = frame.settledCapRadius
            if (!entranceEnded && cap != null && cap.r < .8f * settled) {
                buds++
                val start = frame.circles.first { it.kind == "disc" }
                val protrusion = (cap.center - start.center).getDistance() + cap.r - start.r
                val limit = 4 * cap.r
                if (protrusion > limit) {
                    failures += "$frame S→cap bud protrudes ${px(protrusion)} px vs ${px(limit)} px maximum " +
                        "(drawn cap radius ${px(cap.r)} px)"
                }
                return@captureTraces
            }
            entranceEnded = entranceEnded || cap != null
            if (entranceEnded && previous != null && cap != null) {
                capMoves++
                val jump = (cap.center - previous.center).getDistance()
                val limit = frame.fingerTravel + settled
                val movement = "$frame cap moved ${px(jump)} px from f${frame.number - 1} " +
                    "vs ${px(limit)} px maximum (finger moved ${px(frame.fingerTravel)} px, settled cap radius ${px(settled)} px)"
                if (jump > limit) failures += movement
                if (frame.trace == "fast" && frame.number == 11) println(movement)
            }
            if (!frame.pressReachedHalf) return@captureTraces
            val required = .8f * 2 * settled
            frame.measure(isolate = true) { segment, profile, _, distance ->
                val narrowest = profile.indices.filter {
                    axis(it) in segment.from.r..(distance - segment.to.r)
                }.minByOrNull { profile[it] } ?: return@measure
                sampled += segment.tail
                val width = profile[narrowest]
                if (required - width > .5f) {
                    failures += "$frame ${segment.name}, x=${px(axis(narrowest))} px: " +
                        "${px(width)} px wide vs ${px(required)} px required " +
                        "(r_a=${px(segment.from.r)}, r_b=${px(segment.to.r)} px)"
                }
            }
        }
        assertTrue("No cap entrance bud sampled", buds > 0)
        assertTrue("No consecutive visible cap positions sampled after the entrance", capMoves > 0)
        println("Checked $buds entrance buds and $capMoves cap moves at or after the end of the entrance")
        assertEquals("Sampled letter links and finger tubes after the entrance", setOf(false, true), sampled)
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun touchSelectionStaysConnectedAfterOpening() {
        val failures = mutableListOf<String>()
        var measured = 0
        captureTraces { frame ->
            if (!frame.fingerDown) return@captureTraces
            val radius = .25f * frame.settledCapRadius
            val mask = frame.mask()
            val opened = mask?.opened(radius)?.components().orEmpty()
            if (opened.isNotEmpty()) measured++
            // An initial press can disappear under opening before it has any full-size parts.
            if (opened.size > 1 || (frame.pressReachedHalf && opened.isEmpty())) {
                val raw = mask?.components().orEmpty()
                failures += "$frame: ${raw.size} raw 8-connected components $raw, " +
                    "${opened.size} after a ${px(radius)} px opening $opened"
            }
        }
        assertTrue("No touch selection survived the opening", measured > 0)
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

    private fun captureTraces(theme: String = "light", dir: File? = null, isolateSegments: Boolean = false,
                              verify: (Frame) -> Unit) {
        for (trace in listOf("slow", "fast")) runAndroidComposeUiTest<ComponentActivity> {
            val host = requireNotNull(activity)
            runOnUiThread {
                WindowCompat.setDecorFitsSystemWindows(host.window, false)
                F56WheelPath.reset(captureSegments = isolateSegments)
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
            var previousFinger = finger
            var selectedCount = 0
            var released = false
            var pressReachedHalf = false
            fun record(event: String) {
                val fingerTravel = (finger - previousFinger).getDistance()
                previousFinger = finger
                val shot = onRoot().captureToImage().asAndroidBitmap()
                assertEquals("Frame time for $trace f$number", number * 16L, mainClock.currentTime - zero)
                val selected = glyphs.map { it.fetchSemanticsNode().config[SemanticsProperties.Selected] }
                assertEquals("Selection order at $trace f$number", selected.sortedDescending(), selected)
                if (!released) selectedCount = selected.count { it }
                val frame = runOnUiThread {
                    val path = F56WheelPath.latestPath()
                    val circles = F56WheelPath.latest()
                    val unit = bounds.width / 300f
                    val startRadius = circles.firstOrNull { it.kind == "disc" }?.r ?: 0f
                    pressReachedHalf = pressReachedHalf || startRadius >= .5f * 25.5f * 1.25f * unit
                    Frame(trace, number, event, path, circles,
                        if (isolateSegments && path != null) F56WheelPath.latestBridges(path) else emptyMap(),
                        selectedCount, number > 0 && !released, pressReachedHalf, fingerTravel, bounds.topLeft, unit)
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

    private fun Frame.segments(): List<Segment> {
        val cap = fingerCap
        val discs = circles.filter { it.kind == "disc" }
        val segments = discs.zipWithNext().mapIndexed { i, (from, to) ->
            Segment("${"STONE"[i]}→${"STONE"[i + 1]}", from, to, i == 0, i + 1)
        }.toMutableList()
        val tip = discs.getOrNull(selectedCount - 1)
        if (tip != null && cap != null) {
            segments += Segment("${"STONE"[selectedCount - 1]}→cap", tip, cap, selectedCount == 1, -1)
        }
        return segments
    }

    private fun Frame.measure(minGrowth: Float = 0f, isolate: Boolean = false,
                              verify: (Segment, FloatArray, Float, Float) -> Unit) {
        val outline = path ?: return
        val capRadius = capRadius
        for (segment in segments()) {
            val (_, from, to) = segment
            if (from.r < minGrowth * segment.fromFinal(unit) || to.r < minGrowth * segment.toFinal(unit)) continue
            val measuredPath = if (isolate) Path().apply {
                addCircle(from.x, from.y, from.r, Path.Direction.CCW)
                addCircle(to.x, to.y, to.r, Path.Direction.CCW)
                bridges[segment.target]?.let { addPath(it) }
            } else outline
            val delta = Offset(to.x - from.x, to.y - from.y)
            val distance = delta.getDistance()
            if (distance <= abs(from.r - to.r)) continue
            val width = ceil(distance * samples).toInt()
            val half = ceil(maxOf(from.r, to.r, capRadius, settledCapRadius) * 2 * samples).toInt()
            val mask = raster(width, half * 2, measuredPath) {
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
        fun alpha(x: Int, y: Int) = Color.alpha(pixels[y * width + x])
        private fun ink(i: Int) = Color.alpha(pixels[i]) >= 128

        fun opposed(x: Int, y: Int, dx: Int, dy: Int, steps: Int): Boolean =
            x in 0 until width && y in 0 until height && !get(x, y) &&
                (1..steps).any { get(x - dx * it, y - dy * it) } &&
                (1..steps).any { get(x + dx * it, y + dy * it) }

        fun exterior(): BooleanArray {
            val outside = BooleanArray(pixels.size)
            val queue = IntArray(pixels.size)
            var head = 0
            var end = 0
            fun visit(i: Int) {
                if (outside[i] || ink(i)) return
                outside[i] = true
                queue[end++] = i
            }
            visit(0) // The raster has a two-pixel border around the outline.
            while (head < end) {
                val i = queue[head++]
                if (i % width > 0) visit(i - 1)
                if (i % width < width - 1) visit(i + 1)
                if (i >= width) visit(i - width)
                if (i + width < pixels.size) visit(i + width)
            }
            return outside
        }

        fun opened(radius: Float): Mask {
            val reach = floor(radius).toInt()
            val disk = (-reach..reach).flatMap { dy ->
                (-reach..reach).filter { dx -> dx * dx + dy * dy <= radius * radius }
                    .map { dx -> dy * width + dx }
            }.toIntArray()
            val result = IntArray(pixels.size)
            for (y in reach until height - reach) for (x in reach until width - reach) {
                val i = y * width + x
                // Erode against the original, then dilate every surviving centre.
                if (!ink(i) || disk.any { !ink(i + it) }) continue
                for (offset in disk) result[i + offset] = Color.WHITE
            }
            return Mask(width, height, result, x0, y0)
        }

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
        val circles: List<F56WheelPath.Circle>, val bridges: Map<Int, Path>,
        val selectedCount: Int, val fingerDown: Boolean, val pressReachedHalf: Boolean,
        val fingerTravel: Float, val origin: Offset, val unit: Float,
    ) {
        val settledCapRadius get() = 20.4f * unit
        val fingerCap get() = circles.lastOrNull { it.kind == "tail" }
        // The settled cap is the reference for links when the finger cap is hidden.
        val capRadius get() = fingerCap?.r ?: settledCapRadius

        override fun toString() = "$trace f$number ($event)"
    }

    private data class Segment(
        val name: String, val from: F56WheelPath.Circle, val to: F56WheelPath.Circle,
        val start: Boolean, val target: Int,
    ) {
        val tail get() = target == -1
        fun fromFinal(unit: Float) = (if (start) 25.5f * 1.25f else 25.5f) * unit
        fun toFinal(unit: Float) = (if (tail) 20.4f else 25.5f) * unit
    }

    private class Axis(val from: Offset, to: Offset) {
        private val delta = to - from
        private val lengthSquared = delta.getDistanceSquared()
        fun distanceSquared(point: Offset): Float {
            if (lengthSquared == 0f) return (point - from).getDistanceSquared()
            val offset = point - from
            val t = ((offset.x * delta.x + offset.y * delta.y) / lengthSquared).coerceIn(0f, 1f)
            return (offset - delta * t).getDistanceSquared()
        }
    }

    private val F56WheelPath.Circle.center get() = Offset(x, y)
    private fun squared(x: Float) = x * x
    private fun px(value: Float) = "%.2f".format(Locale.ROOT, value)
    private fun axis(i: Int) = (i + .5f) / samples
    private val samples = 4f
}
