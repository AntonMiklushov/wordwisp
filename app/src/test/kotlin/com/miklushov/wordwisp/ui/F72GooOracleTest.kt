package com.miklushov.wordwisp.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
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
import kotlin.math.hypot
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
    @Test fun s1StrandWidthHasOneMinimum() = shape("S1") { segment, profile, _, _, _ ->
        val neck = profile.indices.minBy { profile[it] }
        fun reversal(indices: IntProgression): Float {
            var lowest = Float.POSITIVE_INFINITY
            var rise = 0f
            for (i in indices) {
                lowest = minOf(lowest, profile[i])
                rise = maxOf(rise, profile[i] - lowest)
            }
            return rise
        }
        val rise = maxOf(reversal(0..neck), reversal(profile.lastIndex downTo neck))
        // A shallow neck still has one minimum when only rounding makes nearby samples equal.
        val bottom = profile.indices.filter { profile[it] <= profile[neck] + .00005f }
        val flat = if (bottom.size == bottom.last() - bottom.first() + 1)
            (bottom.last() - bottom.first()) / samples else 0f
        when {
            rise > .05f -> rise to "${segment.name} widens by ${px(rise)} px before its minimum " +
                "of ${px(profile[neck])} px at x=${px(axis(neck))} px"
            flat > 1f -> flat to "${segment.name} has a ${px(flat)} px sampled flat minimum at ${px(profile[neck])} px"
            else -> null
        }
    }

    @Test fun s2OutlineTurnRespectsTheRadiusAdjustedLimit() {
        val worst = linkedMapOf<String, Pair<Double, String>>()
        var sampled = 0
        captureTraces(isolateSegments = true) { frame ->
            if (frame.capIsEntering) return@captureTraces
            for (segment in frame.segments()) {
                val minRadius = minOf(segment.from.r, segment.to.r)
                if (minRadius < 2f) continue
                val limit = maxOf(4.0, Math.toDegrees(1.5 / minRadius))
                val measure = PathMeasure(frame.isolatedPath(segment, normalize = true), true)
                val settled = segment.from.r >= segment.fromFinal(frame.unit) - .25f &&
                    segment.to.r >= segment.toFinal(frame.unit) - .25f
                val group = when {
                    settled -> "settled ends"
                    frame.fingerDown -> "touch with growing ends"
                    else -> "release"
                }
                val before = FloatArray(2)
                val after = FloatArray(2)
                do {
                    if (measure.length < 1f) continue
                    for (phase in listOf(0f, .5f)) {
                        var at = phase
                        while (at < measure.length) {
                            check(measure.getPosTan(at, null, before))
                            check(measure.getPosTan((at + 1f) % measure.length, null, after))
                            val dot = (before[0] * after[0] + before[1] * after[1]).toDouble()
                            val cross = (before[0] * after[1] - before[1] * after[0]).toDouble()
                            val degrees = Math.toDegrees(abs(atan2(cross, dot)))
                            sampled++
                            val excess = degrees - limit
                            if (excess > (worst[group]?.first ?: Double.NEGATIVE_INFINITY)) {
                                worst[group] = excess to ("$frame ${segment.name} outline at ${px(at)} px: " +
                                    "${px(degrees.toFloat())}° per 1 px vs ${px(limit.toFloat())}° maximum " +
                                    "($group, ${px(measure.length)} px contour, " +
                                    "circle radii ${px(segment.from.r)}, ${px(segment.to.r)} px)")
                            }
                            at += 1f
                        }
                    }
                } while (measure.nextContour())
            }
        }
        assertTrue("No outline tangent pairs tracked", sampled > 0)
        val measurements = worst.values.joinToString("\n") { it.second }
        println("S2' ($sampled tangent pairs)\n$measurements")
        assertTrue(measurements, worst.values.all { it.first <= 0.0 })
    }

    @Test fun s3LetterShouldersFlareAtOneCapRadius() = shape("S3'", skipCapEntrance = true) { segment, _, cap, distance, section ->
        val shoulders = buildList {
            add(segment.from.r + cap to segment.from.r)
            if (!segment.tail) add(distance - segment.to.r - cap to segment.to.r)
        }
        shoulders.mapNotNull { (x, radius) ->
            // A shoulder measurement belongs to the free span between the two circles.
            if (x !in segment.from.r..(distance - segment.to.r)) return@mapNotNull null
            val width = section(x)
            val minimum = .3f * 2 * radius
            (minimum - width) to "${segment.name} at x=${px(x)} px: letter shoulder ${px(width)} px " +
                "vs ${px(minimum)} px minimum (circle r=${px(radius)}, cap r=${px(cap)})"
        }.maxByOrNull { it.first }
    }

    @Test fun s4NeckRespectsTheStretchAndRestMinimums() = checkNecks(touchOnly = false)

    @Test fun noThreadDuringTouchAfterCapEntrance() = checkNecks(touchOnly = true)

    private fun checkNecks(touchOnly: Boolean) {
        var capEntered = false
        val coverage = mutableSetOf<String>()
        val worst = linkedMapOf<String, Pair<Float, String>>()
        captureTraces(isolateSegments = true) { frame ->
            if (frame.number == 0) capEntered = false
            val drawnCap = frame.fingerCap
            if (drawnCap != null && drawnCap.r >= .8f * frame.settledCapRadius) capEntered = true
            val entering = frame.fingerDown && drawnCap != null && !capEntered
            if (entering || (touchOnly && !frame.fingerDown)) return@captureTraces
            frame.measure { segment, profile, cap, distance, _ ->
                val rest = !segment.tail && abs(distance - frame.adjacentSpacing) <= 1f &&
                    segment.from.r >= segment.fromFinal(frame.unit) - .25f &&
                    segment.to.r >= segment.toFinal(frame.unit) - .25f
                // Once the cap is gone, a releasing link has no drawn cap radius to compare to.
                if (!frame.fingerDown && drawnCap == null && !rest) return@measure
                val group = when {
                    rest -> "adjacent at rest"
                    !frame.fingerDown -> "release"
                    segment.tail -> "finger strand"
                    else -> "letter link"
                }
                val gap = segment.from.r..(distance - segment.to.r)
                val neck = profile.indices.filter { gap.isEmpty() || axis(it) in gap }
                    .minByOrNull { profile[it] } ?: return@measure
                coverage += group
                val minimum = (if (rest) 1.1f else .5f) * cap
                val width = profile[neck]
                val margin = minimum - width
                val witness = "$frame ${segment.name} ($group) at x=${px(axis(neck))} px: " +
                    "neck ${px(width)} px vs ${px(minimum)} px minimum (r_cap=${px(cap)}, span=${px(distance)})"
                if (margin > (worst[group]?.first ?: Float.NEGATIVE_INFINITY)) worst[group] = margin to witness
            }
        }
        val touch = setOf("adjacent at rest", "letter link", "finger strand")
        assertEquals(if (touchOnly) touch else touch + "release", coverage)
        val measurements = worst.values.joinToString("\n") { it.second }
        println("${if (touchOnly) "No thread during touch" else "S4 neck"}\n$measurements")
        assertTrue(measurements, worst.values.all { it.first <= .05f })
    }

    private fun shape(
        criterion: String, skipCapEntrance: Boolean = false,
        check: (Segment, FloatArray, Float, Float, (Float) -> Float) -> Pair<Float, String>?,
    ) {
        val worst = linkedMapOf<String, Pair<Float, String>>()
        val measured = mutableSetOf<String>()
        captureTraces(isolateSegments = true) { frame ->
            if (skipCapEntrance && frame.capIsEntering) return@captureTraces
            frame.measure { segment, profile, cap, distance, section ->
                if (distance <= segment.from.r + segment.to.r) return@measure
                val group = if (segment.tail) "finger strand" else "letter link"
                measured += group
                val (delta, detail) = check(segment, profile, cap, distance, section) ?: return@measure
                if (delta > (worst[group]?.first ?: Float.NEGATIVE_INFINITY)) {
                    worst[group] = delta to "$frame $detail"
                }
            }
        }
        val measurements = worst.values.joinToString("\n") { it.second }
        assertEquals(setOf("finger strand", "letter link"), measured)
        println("$criterion\n$measurements")
        assertTrue(measurements, worst.values.all { it.first <= .05f })
    }

    @Test fun crossSectionsHaveNoWaistAtLetterJoins() {
        val worst = linkedMapOf<String, Pair<Float, String>>()
        captureTraces(isolateSegments = true) { frame ->
            frame.measure { segment, profile, cap, distance, _ ->
                var hasWaist = false
                val boundaries = if (segment.tail) listOf(segment.from.r)
                    else listOf(segment.from.r, distance - segment.to.r)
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
                            "within ${px(gap)} px of a letter boundary (limit ${px(cap)} px)")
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
        captureTraces(isolateSegments = true) { frame ->
            val mask = frame.mask() ?: return@captureTraces
            val exterior = mask.exterior()
            val pockets = mask.pockets(exterior)
            if (pockets.isNotEmpty()) {
                val metrics = pockets.joinToString { (area, width) -> "$area px², ${px(width)} px wide" }
                println("$frame: ${pockets.size} enclosed pockets ($metrics)")
                if (pockets.any { it.second < 4f }) witnesses.putIfAbsent("pocket/${frame.event}",
                    "$frame: enclosed pocket below 4 px ($metrics)")
            }
            val cap = frame.fingerCap
            val segments = frame.segments()
            val fingerStrand = segments.lastOrNull { it.tail }
            val selfContactTip = if (cap == null || fingerStrand == null) null else fingerStrand.from.takeIf { tip ->
                segments.any { !it.tail && it.to !== tip && frame.isNearStrand(cap, it) }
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
                val slit = exterior[y * mask.width + x] && direction != null
                if (frame.trace == "slow" && frame.number == 45 && mask.point(x, y) == "(222,646)") {
                    println("$frame pixel (222,646): alpha=${mask.alpha(x, y)}/255, exterior=${exterior[y * mask.width + x]}, slit=$slit")
                }
                if (!slit) continue
                val point = Offset(mask.x0 + x + .5f, mask.y0 + y + .5f) - frame.origin
                if (cap != null && selfContactTip != null && cap.isNearRoundEnd(point, selfContactTip.center)) {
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

    private fun Frame.isNearStrand(cap: F56WheelPath.Circle, segment: Segment): Boolean {
        // Scan the isolated strand in a cap-centred window, so unrelated fill cannot exempt a slit.
        val distance = cap.r + 2f * capRadius
        val reach = ceil(distance).toInt()
        val ink = raster(2 * reach, 2 * reach, isolatedPath(segment)) {
            translate(reach - cap.x, reach - cap.y)
        }
        for (y in 0 until ink.height) for (x in 0 until ink.width) {
            if (ink[x, y] && squared(x + .5f - reach) + squared(y + .5f - reach) <= squared(distance)) return true
        }
        return false
    }

    @Test fun capEntranceIsABud() {
        var capEntered = false
        var buds = 0
        var worst = Float.NEGATIVE_INFINITY to ""
        captureTraces { frame ->
            if (!frame.fingerDown) {
                capEntered = false
                return@captureTraces
            }
            val cap = frame.fingerCap ?: return@captureTraces
            capEntered = capEntered || cap.r >= .8f * frame.settledCapRadius
            if (capEntered) return@captureTraces
            buds++
            val start = frame.circles.first { it.kind == "disc" }
            val length = (cap.center - start.center).getDistance() + cap.r - start.r
            val limit = 4 * cap.r
            if (length - limit > worst.first) worst = (length - limit) to
                "$frame: bud protrusion ${px(length)} px vs ${px(limit)} px maximum (r_cap=${px(cap.r)})"
        }
        assertTrue("No entrance buds sampled", buds > 0)
        println("Checked $buds buds\n${worst.second}")
        assertTrue(worst.second, worst.first <= 0f)
    }

    @Test fun settledCapMovementIsBoundedByFingerTravelPlusRadius() {
        var capEntered = false
        var previousCap: F56WheelPath.Circle? = null
        var moves = 0
        var stationaryClipMoves = 0
        var worst = Float.NEGATIVE_INFINITY to ""
        captureTraces(includeClip = true) { frame ->
            if (!frame.fingerDown) {
                capEntered = false
                previousCap = null
                return@captureTraces
            }
            val cap = frame.fingerCap
            val previous = previousCap
            previousCap = cap
            if (cap == null) return@captureTraces
            val settled = frame.settledCapRadius
            capEntered = capEntered || cap.r >= .8f * settled
            if (!capEntered || previous == null) return@captureTraces
            moves++
            if (frame.event == "hold-at-clip" && frame.fingerTravel == 0f) stationaryClipMoves++
            val jump = (cap.center - previous.center).getDistance()
            val limit = frame.fingerTravel + settled
            if (jump - limit > worst.first) worst = (jump - limit) to
                "$frame: cap moved ${px(jump)} px from f${frame.number - 1} vs ${px(limit)} px maximum " +
                "(finger moved ${px(frame.fingerTravel)} px, settled radius ${px(settled)} px)"
        }
        assertTrue("No consecutive visible caps sampled with a stationary finger at the clip",
            stationaryClipMoves > 0)
        println("Checked $moves moves, $stationaryClipMoves with a stationary finger at the clip\n${worst.second}")
        assertTrue(worst.second, worst.first <= 0f)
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
        println("4': $measured nonempty opened touch frames")
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun exportLightAndDarkFrames() {
        assumeTrue("Set F72_RECORD_FRAMES=1 to export PNGs", System.getenv("F72_RECORD_FRAMES") == "1")
        val base = File("/srv/ai-kit/word tracer/.omnigent/shots/goo-base")
        for (theme in listOf("light", "dark")) {
            val dir = File(base, theme)
            check(dir.mkdirs() || dir.isDirectory)
            captureTraces(theme, dir) {}
            println("Exported $theme traces to $dir")
        }
    }

    private fun captureTraces(theme: String = "light", dir: File? = null, isolateSegments: Boolean = false,
                              verify: (Frame) -> Unit) = captureTraces(false, theme, dir, isolateSegments, verify)

    private fun captureTraces(includeClip: Boolean, theme: String = "light", dir: File? = null,
                              isolateSegments: Boolean = false, verify: (Frame) -> Unit) {
        val traces = listOf("slow", "fast", "stretch") + if (includeClip) listOf("clip") else emptyList()
        for (trace in traces) runAndroidComposeUiTest<ComponentActivity> {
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
            var selectedSlots = emptyList<Int>()
            var released = false
            var pressReachedHalf = false
            fun record(event: String) {
                val fingerTravel = (finger - previousFinger).getDistance()
                previousFinger = finger
                val shot = onRoot().captureToImage().asAndroidBitmap()
                assertEquals("Frame time for $trace f$number", number * 16L, mainClock.currentTime - zero)
                val selected = glyphs.map { it.fetchSemanticsNode().config[SemanticsProperties.Selected] }
                if (trace != "stretch")
                    assertEquals("Selection order at $trace f$number", selected.sortedDescending(), selected)
                if (!released) selectedSlots = selected.indices.filter { selected[it] }
                val frame = runOnUiThread {
                    val path = F56WheelPath.latestPath()
                    val circles = F56WheelPath.latest()
                    val unit = bounds.width / 300f
                    val startRadius = circles.firstOrNull { it.kind == "disc" }?.r ?: 0f
                    pressReachedHalf = pressReachedHalf || startRadius >= .5f * 25.5f * 1.25f * unit
                    Frame(trace, number, event, path, circles,
                        if (isolateSegments && path != null) F56WheelPath.latestBridges(path) else emptyMap(),
                        selectedSlots, number > 0 && !released, pressReachedHalf, bounds.topLeft, unit,
                        (points[1] - points[0]).getDistance(), fingerTravel)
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
                assertEquals("Slow trace must backtrack to ST", 2, selectedSlots.size)
                val center = points.reduce(Offset::plus) / points.size.toFloat()
                slide(t + (center - t) * .75f, "away-from-T", 10)
                repeat(4) { tick("away-from-T") }
            } else if (trace == "fast") {
                for (i in 1..4) slide(points[i], "fast-${"STONE"[i]}", 2)
                repeat(12) { tick("fast-E") }
                assertEquals("Fast trace must select STONE", 5, selectedSlots.size)
            } else if (trace == "stretch") {
                val center = points.reduce(Offset::plus) / points.size.toFloat()
                slide(center * 2f - points[0], "rim-to-rim", 12)
                repeat(10) { tick("rim-to-rim") }
                assertEquals("Rim-to-rim stretch must stay between letters", listOf(0), selectedSlots)
                slide(points[2], "opposite-take", 1)
                assertEquals("Opposite take must select S and O", listOf(0, 2), selectedSlots)
            } else {
                val (start, tip) = points
                val towardStart = (start - tip) / (start - tip).getDistance()
                val unit = bounds.width / 300f
                val outside = start + towardStart * (70f * unit)
                val around = Offset(-towardStart.y, towardStart.x) * (70f * unit)
                slide(tip, "take-T", 10)
                repeat(12) { tick("hold") }
                slide(tip + around, "around-S", 1)
                slide(outside + around, "around-S", 1)
                slide(outside, "behind-S", 1)
                repeat(20) { tick("hold") }
                // Approach the far rim of S without entering its hit area and backtracking.
                val clip = start + towardStart * ((25.5f * 1.25f + 20.4f - 1.5f) * unit)
                slide(clip, "approach-clip", 1)
                repeat(20) { tick("hold-at-clip") }
                assertEquals("Clip trace must keep both letters selected", listOf(0, 1), selectedSlots)
            }
            wheel.performTouchInput { up() }
            released = true
            repeat(24) { tick("release") }
        }
    }

    private fun Frame.segments(): List<Segment> {
        val cap = fingerCap
        val discs = circles.filter { it.kind == "disc" }
        fun letter(i: Int) = "STONE"[selectedSlots.getOrNull(i) ?: i]
        val segments = discs.zipWithNext().mapIndexed { i, (from, to) ->
            Segment("${letter(i)}→${letter(i + 1)}", from, to, i == 0, i + 1)
        }.toMutableList()
        val tip = discs.getOrNull(selectedSlots.lastIndex)
        if (tip != null && cap != null) {
            segments += Segment("${letter(selectedSlots.lastIndex)}→cap", tip, cap, selectedSlots.size == 1, -1)
        }
        return segments
    }

    private fun Frame.isolatedPath(segment: Segment, normalize: Boolean = false) = Path().apply {
        val (_, from, to) = segment
        addCircle(from.x, from.y, from.r, Path.Direction.CCW)
        addCircle(to.x, to.y, to.r, Path.Direction.CCW)
        bridges[segment.target]?.let { addPath(it) }
        if (normalize) check(op(Path(), Path.Op.UNION))
    }

    private fun Frame.measure(verify: (Segment, FloatArray, Float, Float, (Float) -> Float) -> Unit) {
        for (segment in segments()) {
            val (_, from, to) = segment
            val delta = to.center - from.center
            val distance = delta.getDistance()
            if (distance <= abs(from.r - to.r)) continue
            val axis = delta / distance
            val outline = isolatedPath(segment, normalize = true).approximate(.0005f)
            val along = FloatArray(outline.size / 3)
            val across = FloatArray(along.size)
            for (i in along.indices) {
                val x = outline[3 * i + 1] - from.x
                val y = outline[3 * i + 2] - from.y
                along[i] = x * axis.x + y * axis.y
                across[i] = y * axis.x - x * axis.y
            }
            val crossings = FloatArray(along.size)
            fun section(x: Float): Float {
                var count = 0
                for (i in 1 until along.size) {
                    if (outline[3 * i] == outline[3 * (i - 1)]) continue
                    val a = along[i - 1]
                    val b = along[i]
                    if (x < minOf(a, b) || x >= maxOf(a, b)) continue
                    val t = (x - a) / (b - a)
                    crossings[count++] = across[i - 1] + t * (across[i] - across[i - 1])
                }
                crossings.sort(0, count)
                for (i in 0 until count - 1 step 2) {
                    if (crossings[i] <= 0f && crossings[i + 1] >= 0f) return crossings[i + 1] - crossings[i]
                }
                return 0f
            }
            val profile = FloatArray(ceil(distance * samples).toInt()) { section(minOf(axis(it), distance)) }
            verify(segment, profile, capRadius, distance, ::section)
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

        fun pockets(exterior: BooleanArray): List<Pair<Int, Float>> {
            val remaining = BooleanArray(pixels.size) { !exterior[it] && !ink(it) }
            val pockets = mutableListOf<Pair<Int, Float>>()
            val queue = IntArray(pixels.size)
            for (seed in remaining.indices) {
                if (!remaining[seed]) continue
                var head = 0
                var end = 1
                queue[0] = seed
                remaining[seed] = false
                val points = mutableListOf<Pair<Int, Int>>()
                while (head < end) {
                    val at = queue[head++]
                    points += (at % width to at / width)
                    for (next in listOf(at - 1, at + 1, at - width, at + width)) {
                        if (!remaining[next]) continue
                        remaining[next] = false
                        queue[end++] = next
                    }
                }
                pockets += end to minimumWidth(points)
            }
            return pockets
        }

        private fun minimumWidth(points: List<Pair<Int, Int>>): Float {
            // Minimum Feret width of the enclosed pixel squares.
            val corners = points.flatMap { (x, y) ->
                listOf(x to y, (x + 1) to y, x to (y + 1), (x + 1) to (y + 1))
            }.distinct().sortedWith(compareBy({ it.first }, { it.second }))
            fun cross(a: Pair<Int, Int>, b: Pair<Int, Int>, c: Pair<Int, Int>) =
                (b.first - a.first) * (c.second - a.second) - (b.second - a.second) * (c.first - a.first)
            fun half(ordered: List<Pair<Int, Int>>): List<Pair<Int, Int>> {
                val hull = mutableListOf<Pair<Int, Int>>()
                for (point in ordered) {
                    while (hull.size >= 2 && cross(hull[hull.lastIndex - 1], hull.last(), point) <= 0)
                        hull.removeAt(hull.lastIndex)
                    hull += point
                }
                return hull.dropLast(1)
            }
            val hull = half(corners) + half(corners.asReversed())
            return hull.indices.minOf { i ->
                val a = hull[i]
                val b = hull[(i + 1) % hull.size]
                hull.maxOf { cross(a, b, it) } /
                    hypot((b.first - a.first).toFloat(), (b.second - a.second).toFloat())
            }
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
        val selectedSlots: List<Int>, val fingerDown: Boolean, val pressReachedHalf: Boolean,
        val origin: Offset, val unit: Float, val adjacentSpacing: Float, val fingerTravel: Float,
    ) {
        val settledCapRadius get() = 20.4f * unit
        val fingerCap get() = circles.lastOrNull { it.kind == "tail" }
        val capIsEntering get() = fingerDown && fingerCap?.let { it.r < .8f * settledCapRadius } == true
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

    private val F56WheelPath.Circle.center get() = Offset(x, y)
    private fun squared(x: Float) = x * x
    private fun px(value: Float) = "%.2f".format(Locale.ROOT, value)
    private fun axis(i: Int) = (i + .5f) / samples
    private val samples = 4f
}
