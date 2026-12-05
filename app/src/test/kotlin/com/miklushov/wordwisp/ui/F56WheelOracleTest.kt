package com.miklushov.wordwisp.ui

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PathMeasure
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.engine.Cell
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.nativeruntime.PathNatives
import org.robolectric.shadows.ShadowNativePath

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi", shadows = [F56WheelPath::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F56WheelOracleTest {
    @Test fun studyDrag() = study("A")
    @Test fun studyGrid() = study("B")
    @Test fun studyBonus() = study("C")

    private fun study(sequence: String) {
        assumeTrue("Set F56_RECORD_FRAMES=1 to export PNGs and CSV", System.getenv("F56_RECORD_FRAMES") == "1")
        val dir = File("/srv/ai-kit/word tracer/.omnigent/frames", sequence)
        check(dir.mkdirs() || dir.isDirectory)
        File(dir, "frames.csv").bufferedWriter().use { csv ->
            csv.appendLine("frame,ms,event,item,id,x_px,y_px,width_px,height_px,scale_x,scale_y,alpha,radius_px,detail")
            capture(sequence, dir, { csv.appendLine(it) })
        }
    }

    @Test fun stationaryPressGrowsWithoutShrinking() = capture("A") { frames ->
        val radii = frames.takeWhile { it.event in listOf("idle", "down", "hold") }
            .map { it.discs.maxOfOrNull { disk -> disk.r } ?: 0f }
        assertTrue("Stationary press radius per frame must grow: $radii",
            radii.last() > 10f && radii.zipWithNext().all { (a, b) -> a - b <= 2f })
    }

    @Test fun stationaryPressBeginsSmallAndGrowsAcrossFrames() = capture("A", pressHoldFrames = 24) { frames ->
        val held = frames.takeWhile { it.event in listOf("idle", "down", "hold") }
        // The cap and start disc overlap at rest. Use the radius of the visible outline.
        val radii = held.map { frame -> frame.discs.maxOfOrNull { it.r } ?: 0f }
        val first = radii.indexOfFirst { it > 0f }
        assertTrue("The stationary press must produce a blob after an empty frame", first > 0)
        val full = radii.last()
        val changes = radii.zipWithNext { a, b -> b - a }
        val growingFrames = changes.count { it > .05f }
        val cap = held.map { it.tail?.r ?: 0f }.dropWhile { it == 0f }.takeWhile { it > 0f }
        val peakCap = cap.maxOrNull() ?: 0f
        val capGrowth = cap.take(cap.indexOf(peakCap) + 1).zipWithNext { a, b -> b - a }
        val capGrew = cap.isEmpty() || (cap.first() <= .10f * peakCap &&
            capGrowth.count { it > .05f } >= 2 && capGrowth.all { it >= -.05f })
        assertTrue(
            "Press f${first - 1}→f$first radius ${radii[first - 1]} → ${radii[first]} px " +
                "(limit ${.10f * full} px, settled $full px, $growingFrames growing frames). " +
                "Cap first radius ${cap.firstOrNull()} px, peak $peakCap px (limit ${.10f * peakCap} px).",
            full > 10f && radii[first] <= .10f * full && growingFrames >= 3 &&
                changes.all { it >= -.05f } && capGrew,
        )
    }

    @Test fun selectingNextLetterDoesNotBlinkTheTravelingCap() = capture("A") { frames ->
        val blinks = frames.windowed(3).mapNotNull { (a, b, c) ->
            val previous = a.tail ?: return@mapNotNull null
            val next = c.tail ?: return@mapNotNull null
            val finger = b.finger ?: return@mapNotNull null
            if (a.event != b.event || b.event != c.event || !b.event.startsWith("toward-")) return@mapNotNull null
            val awayFromDiscs = b.discs.none { (x, y, radius) ->
                (finger - Offset(x, y)).getDistance() < radius + 2f
            }
            if (awayFromDiscs && b.tail == null) "${b.number}: ${previous.r} → 0 → ${next.r} px" else null
        }
        assertTrue("The moving cap blinked out at $blinks", blinks.isEmpty())
    }

    @Test fun aMergedCapDoesNotPopOutOnRelease() = capture("A") { frames ->
        val release = frames.indexOfFirst { it.event == "up" }
        assertTrue("The cap must already be merged on the preceding frame", frames[release - 1].tail == null)
        val largest = frames.drop(release).filter { it.tail != null }.maxByOrNull { it.tail!!.r }
        assertTrue("A released cap popped out at frame ${largest?.number}, radius ${largest?.tail?.r} px",
            largest == null || largest.tail!!.r < 2f)
    }

    @Test fun firstGridFlightStartsAtTheSelectedDiscSize() = capture("B") { frames ->
        val launch = frames.indexOfFirst { it.flights.any { flight -> flight.alpha > .05f } }
        assertTrue("A flight must launch after release", launch > 0)
        val disc = frames[launch - 1].discs.first().r * 2
        val flight = frames[launch].flights.first { it.alpha > .05f }
        val diameter = flight.width * flight.scale
        assertTrue("Frame $launch departure diameter $disc → $diameter px", abs(diameter - disc) <= .15f * disc)
    }

    @Test fun gridFlightsKeepTheirRenderedDiscColourAndSizeAtTakeover() {
        val pixels = mutableListOf<List<List<IntArray>>>()
        capture("B", readPixels = { bitmap, centers -> pixels += bitmap.departureRays(centers) }) { frames ->
            val flights = frames.first { it.flights.size == 5 }.flights
            val failures = mutableListOf<String>()
            for ((slot, flight) in flights.withIndex()) {
                val launch = frames.indexOfFirst { frame -> frame.flights.any { it.id == flight.id && it.alpha > .05f } }
                assertTrue("No takeover frame for ${"STONE"[slot]}", launch > 0)
                for ((ray, idle) in pixels.first()[slot].withIndex()) {
                    val before = pixels[launch - 1][slot][ray]
                    val after = pixels[launch][slot][ray]
                    fun edge(samples: IntArray) = samples.indices
                        .lastOrNull { colorDelta(samples[it], idle[it]) > 20 }?.plus(14) ?: 0
                    val beforeEdge = edge(before)
                    val afterEdge = edge(after)
                    val beforeColor = before[4] // 18 px from the wheel letter, clear of the glyph.
                    val afterColor = after[4]
                    val delta = colorDelta(beforeColor, afterColor)
                    if (abs(afterEdge - beforeEdge) > 2 || delta > 8) {
                        failures += "${"STONE"[slot]} f${launch - 1}→f$launch ray $ray: " +
                            "outward edge ${if (beforeEdge == 0) "<14" else beforeEdge} → " +
                            "${if (afterEdge == 0) "<14" else afterEdge} px, " +
                            "RGB %06X → %06X (max Δ %d)".format(beforeColor and 0xFFFFFF, afterColor and 0xFFFFFF, delta)
                    }
                }
            }
            assertTrue(failures.joinToString("\n"), failures.isEmpty())
        }
    }

    private fun Bitmap.departureRays(centers: List<Offset>): List<List<IntArray>> {
        val middle = centers.reduce { sum, point -> sum + point } / centers.size.toFloat()
        return centers.map { center ->
            val outward = center - middle
            val tangent = Offset(-outward.y, outward.x)
            // The outward rays avoid the bridge to the neighbouring wheel discs.
            listOf(-.35f, 0f, .35f).map { tilt ->
                val ray = outward + tangent * tilt
                val step = ray / ray.getDistance()
                IntArray(28) { i ->
                    val point = center + step * (14f + i)
                    getPixel(point.x.roundToInt(), point.y.roundToInt())
                }
            }
        }
    }

    private fun colorDelta(a: Int, b: Int) = maxOf(
        abs(Color.red(a) - Color.red(b)), abs(Color.green(a) - Color.green(b)), abs(Color.blue(a) - Color.blue(b)),
    )

    @Test fun flightsFromAWordWithItsFirstCellRevealedStartAtTheirOwnDiscSizes() =
        capture("B", firstCellRevealed = true) { frames ->
            val release = frames.indexOfFirst { it.event == "up" }
            val discs = frames[release - 1].discs.filter { it.kind == "disc" }
            assertEquals("All five wheel discs must be drawn before release", 5, discs.size)
            val launch = frames.first { it.flights.isNotEmpty() }
            assertEquals("Only TONE should fly", 4, launch.flights.size)
            val failures = discs.drop(1).mapIndexedNotNull { i, disc ->
                val from = Offset(disc.x, disc.y)
                val flight = launch.flights.minBy { (it.center - from).getDistanceSquared() }
                val letter = "TONE"[i]
                assertTrue("$letter flight does not start at its wheel disc: ${flight.center} vs $from",
                    (flight.center - from).getDistance() <= 3f)
                assertTrue("$letter flight never became visible",
                    frames.any { frame -> frame.flights.any { it.id == flight.id && it.alpha > .05f } })
                val departure = flight.width * flight.scale
                val diameter = 2 * disc.r
                if (abs(departure - diameter) > 1f)
                    "f${launch.number} $letter wheel diameter $diameter px, flight diameter $departure px"
                else null
            }
            assertTrue(failures.joinToString("\n"), failures.isEmpty())
        }

    @Test fun eachGridHandoffKeepsTheLetterVisible() = capture("B") { frames ->
        val flights = frames.first { it.flights.size == 5 }.flights
        val misses = mutableListOf<String>()
        flights.forEachIndexed { i, flight ->
            fun flying(frame: Frame) = frame.flights.any { it.id == flight.id && it.alpha > .05f }
            val start = frames.indexOfFirst(::flying)
            assertTrue("No flight launched for cell $i", start >= 0)
            val active = frames.drop(start)
            assertTrue("Cell $i must settle visibly", active.last().cells[i] > .95f)
            val missing = active.filter { !flying(it) && it.cells[i] <= .05f }
            val overlap = active.filter { flying(it) && it.cells[i] > .05f }
            if (missing.isNotEmpty() || overlap.size > 1)
                misses += "cell $i: both alpha=0 at ${missing.map(Frame::number)}, overlap at ${overlap.map(Frame::number)}"
        }
        assertTrue(misses.joinToString("\n"), misses.isEmpty())
    }

    @Test fun acceptedTraceChipFadesOnRelease() = capture("B") { frames ->
        val release = frames.indexOfFirst { it.event == "up" }
        val opacity = frames.subList(release - 1, release + 12).map(Frame::chip)
        assertTrue("Accepted word chip opacity from frame ${release - 1}: $opacity",
            opacity.first() > .9f && opacity.last() < .1f &&
                opacity.zipWithNext().all { (a, b) -> a - b <= .5f })
    }

    @Test fun bonusBadgeBumpStartsContinuously() = capture("C") { frames ->
        val biggest = frames.zipWithNext().maxBy { (a, b) -> abs(a.badge - b.badge) }
        val (a, b) = biggest
        assertTrue("The bonus badge must animate", frames.any { abs(it.badge - 1f) > .02f })
        assertTrue("Bonus badge frame ${a.number} → ${b.number} scaled ${a.badge} → ${b.badge}",
            abs(a.badge - b.badge) <= .12f)
    }

    @Test fun settledStartAndFingerCapAreAtLeast125PercentOfBaseRadius() = withBoard {
        val wheel = motionTag("wheel")
        val bounds = wheel.fetchSemanticsNode().boundsInRoot
        val start = motionTag("letter:0").fetchSemanticsNode().boundsInRoot.center - bounds.topLeft
        val distance = 75f
        fun settle(frames: Int) {
            repeat(frames) {
                mainClock.advanceTimeByFrame()
                onRoot().captureToImage()
            }
        }
        mainClock.autoAdvance = false
        wheel.performTouchInput { down(start) }
        settle(25)
        wheel.performTouchInput { moveTo(start + Offset(distance, 0f), delayMillis = 0) }
        settle(4)
        val circles = runOnUiThread { F56WheelPath.latest() }
        val head = checkNotNull(circles.firstOrNull { it.kind == "disc" }) { "No start disc painted: $circles" }.r
        val tail = checkNotNull(circles.firstOrNull { it.kind == "tail" }) { "No finger cap painted: $circles" }.r
        val unit = bounds.width / 300f
        val headMinimum = 1.25f * 25.5f * unit
        val tailMinimum = 1.25f * maxOf(14f * unit, 17f * unit - distance / 28)
        wheel.performTouchInput { up() }
        assertTrue("Start radius $head px (minimum $headMinimum); tail radius $tail px (minimum $tailMinimum)",
            head + .05f >= headMinimum && tail + .05f >= tailMinimum)
    }

    @Test fun straightDragsRespectTheVisibleDisc() {
        val failures = mutableListOf<String>()
        var cases = 0
        var missedInner = 0
        for (size in listOf(188, 230, 300, 319)) for (count in 3..8) {
            runAndroidComposeUiTest<ComponentActivity> {
                setContent {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        PlayArea("KEYBOARD".take(count), size.dp, 390.dp, 48.dp, false, 0,
                            rememberPalette(1), { _, _ -> }, Modifier, null, {}) { _, _, reply -> reply(Trace.None) }
                    }
                }
                val wheel = motionTag("wheel")
                val bounds = wheel.fetchSemanticsNode().boundsInRoot
                val points = (0 until count).map { motionTag("letter:$it").fetchSemanticsNode().boundsInRoot.center - bounds.topLeft }
                val radius = 25.5f * bounds.width / 300f
                for (from in points.indices) for (sign in listOf(-1, 1)) {
                    val target = (from + sign + count) % count
                    val start = points[from]
                    val chord = points[target] - start
                    val length = chord.getDistance()
                    val along = chord / length
                    val normal = Offset(along.y, -along.x)
                    for (inside in listOf(false, true)) {
                        // Stay one pixel inside 60% or one pixel clear of the drawn disc to allow subpixel layout rounding.
                        val clearance = if (inside) .60f * radius - 1f else radius + 1f
                        val sine = clearance / length
                        val cosine = sqrt(1f - sine * sine)
                        val direction = along * cosine + normal * sine
                        val end = start + direction * (length * cosine + 32f)
                        wheel.performTouchInput { down(start); moveTo(end, delayMillis = 8) }
                        val selected = motionTag("letter:$target").fetchSemanticsNode().config[SemanticsProperties.Selected]
                        wheel.performTouchInput { up() }
                        if (inside && !selected) missedInner++
                        if (selected != inside) failures += "${size}dp/$count $from→$target, disc=$radius px, clearance=$clearance: selected=$selected"
                        cases++
                    }
                }
            }
        }
        assertTrue("${failures.size - missedInner} outside selections and $missedInner inner misses in $cases cases (first 12): ${failures.take(12)}", failures.isEmpty())
    }

    private data class FlightSample(val id: String, val width: Int, val scale: Float, val alpha: Float, val center: Offset)
    private data class Frame(
        val number: Int, val event: String, val finger: Offset?, val discs: List<F56WheelPath.Circle>,
        val flights: List<FlightSample>, val cells: List<Float>, val badge: Float, val chip: Float,
    ) {
        val tail get() = discs.lastOrNull { it.kind == "tail" }
    }

    private fun capture(
        sequence: String, dir: File? = null, csv: ((String) -> Unit)? = null, firstCellRevealed: Boolean = false,
        pressHoldFrames: Int = 8, readPixels: ((Bitmap, List<Offset>) -> Unit)? = null, verify: (List<Frame>) -> Unit = {},
    ) = withBoard(firstCellRevealed) { result ->
        val samples = mutableListOf<Frame>()
        val wheel = motionTag("wheel")
        val origin = wheel.fetchSemanticsNode().boundsInRoot.topLeft
        val points = "STONE".indices.map {
            motionTag("letter:$it").fetchSemanticsNode().boundsInRoot.center - origin
        }
        val rootPoints = points.map { it + origin }
        val zero = mainClock.currentTime
        mainClock.autoAdvance = false
        var frame = 0
        var finger: Offset? = null
        fun record(event: String) {
            val shot = onRoot().captureToImage().asAndroidBitmap()
            // Use the same rendered pixels that the optional PNG export writes.
            readPixels?.invoke(shot, rootPoints)
            if (dir != null) File(dir, "frame-%03d.png".format(frame)).outputStream().use {
                check(shot.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            check(mainClock.currentTime - zero == frame * 16L) { "Input advanced the clock before frame $frame" }
            val prefix = "$frame,${mainClock.currentTime - zero},$event"
            finger?.let { csv?.invoke("$prefix,finger,-,${it.x + origin.x},${it.y + origin.y},,,,,,,") }
            // The draw pass records the actual circles delivered to the native path.
            val discs = runOnUiThread { F56WheelPath.latest() }.map {
                it.copy(x = it.x + origin.x, y = it.y + origin.y)
            }
            for ((index, disc) in discs.withIndex()) {
                csv?.invoke("$prefix,goo,$index,${disc.x},${disc.y},,,,,,${disc.r},${disc.kind}")
            }
            val grid = motionTag("grid").fetchSemanticsNode()
            val cellNodes = listOf("0:0", "0:1", "0:2", "0:3", "0:4", "1:3", "2:3", "3:3").map {
                motionTag("cell:$it").fetchSemanticsNode()
            }
            val wheelNode = wheel.fetchSemanticsNode()
            val selected = "STONE".indices.map {
                motionTag("letter:$it").fetchSemanticsNode().config[SemanticsProperties.Selected]
            }
            val badge = onAllNodes(hasText("0") or hasText("1"), useUnmergedTree = true)
                .fetchSemanticsNodes().single()
            runOnUiThread {
                fun row(info: LayoutInfo, item: String, id: String, detail: String = "", hasGlyph: Boolean = true): FlightSample {
                    val coords = info.coordinates
                    val middle = coords.localToRoot(Offset(coords.size.width / 2f, coords.size.height / 2f))
                    val layers = info.layers()
                    val scaleX = layers.fold(1f) { product, layer -> product * layer.scaleX }
                    val scaleY = layers.fold(1f) { product, layer -> product * layer.scaleY }
                    val alpha = layers.fold(if (hasGlyph) 1f else 0f) { product, layer -> product * layer.alpha }
                    csv?.invoke("$prefix,$item,$id,${middle.x},${middle.y},${info.width},${info.height},$scaleX,$scaleY,$alpha,,$detail")
                    return FlightSample(id, info.width, scaleX, alpha, middle)
                }
                row(wheelNode.layoutInfo, "layout", "wheel")
                row(grid.layoutInfo, "layout", "grid")
                row(wheelNode.layoutInfo.parentInfo!!, "layout", "controls")
                val playArea = wheelNode.layoutInfo.parentInfo!!.parentInfo!!
                row(playArea, "layout", "playArea")
                val chip = playArea.children().first().children().firstOrNull()
                    ?.let { row(it, "wordChip", "current").alpha } ?: 0f
                wheelNode.layoutInfo.children().forEachIndexed { i, info ->
                    row(info, "wheelGlyph", "STONE"[i].toString(), "selected=${selected[i]}")
                }
                val cells = grid.layoutInfo.children().mapIndexed { i, cell ->
                    val glyph = cell.children().last()
                    row(cell, "cell", "$i")
                    val state = cellNodes[i].config[SemanticsProperties.StateDescription]
                    val center = cell.coordinates.localToRoot(Offset.Zero)
                    val corner = shot.getPixel(center.x.toInt() + 10, center.y.toInt() + 10)
                    row(glyph, "cellGlyph", "$i", "$state fillARGB=$corner", hasGlyph = state != "Empty").alpha
                }
                val board = grid.layoutInfo.parentInfo!!
                val flights = board.children().filter { it.layers().any { layer -> layer.translationX != 0f } }
                    .mapIndexed { i, info -> row(info, "gridFlight", info.semanticsId.toString(),
                        "order=$i") }
                wheelNode.layoutInfo.parentInfo!!.children()
                    .filter { it.layers().any { layer -> layer.translationX != 0f } }
                    .forEachIndexed { i, info -> row(info, "bonusFlight", info.semanticsId.toString(),
                        "order=$i") }
                val count = badge.config[SemanticsProperties.Text].single().text
                val scale = row(badge.layoutInfo.parentInfo!!, "badge", count).scale
                samples += Frame(frame, event, finger?.plus(origin), discs, flights, cells, scale, chip)
            }
            frame++
        }

        fun tick(event: String = "hold") {
            mainClock.advanceTimeByFrame()
            record(event)
        }
        fun press(point: Offset) {
            finger = point
            wheel.performTouchInput { down(point) }
            tick("down")
        }
        fun move(point: Offset, event: String) {
            finger = point
            wheel.performTouchInput { moveTo(point, delayMillis = 0) }
            tick(event)
        }
        fun slide(to: Offset, event: String, steps: Int) {
            val start = requireNotNull(finger)
            for (step in 1..steps) move(start + (to - start) * (step.toFloat() / steps), event)
        }
        record("idle")
        val trace = when (sequence) { "A" -> listOf(0, 1, 2); "B" -> listOf(0, 1, 2, 3, 4); else -> listOf(1, 2, 3) }
        press(points[trace.first()])
        repeat(pressHoldFrames) { tick() }
        trace.drop(1).forEach { slide(points[it], "toward-${"STONE"[it]}", 10) }
        repeat(if (firstCellRevealed) 24 else 8) { tick() }
        if (sequence == "A") {
            val t = points[1]
            val o = points[2]
            val along = o - t
            val inward = Offset(-along.y, along.x)
            slide(t + along * .38f + inward * .40f, "backtrack-curve", 8)
            slide(t, "backtrack-T", 8)
            repeat(8) { tick() }
        }
        finger = null
        wheel.performTouchInput { up() }
        repeat(42) { tick(if (it == 0) "up" else "settle") }
        val expected = when (sequence) { "A" -> Trace.None; "B" -> Trace.Grid(0); else -> Trace.Bonus }
        assertEquals(listOf(expected), result)
        verify(samples)
    }

    private fun withBoard(firstCellRevealed: Boolean = false, check: ComposeUiTest.(List<Trace>) -> Unit) =
        runAndroidComposeUiTest<ComponentActivity> {
            val host = requireNotNull(activity)
            runOnUiThread {
                WindowCompat.setDecorFitsSystemWindows(host.window, false)
                F56WheelPath.reset()
            }
            val engine = host.motionEngine()
            val level = Level(Tier.MEDIUM, "stone", "stone",
                listOf(Placed("stone", 0, 0, 0), Placed("note", 0, 3, 1)),
                if (firstCellRevealed) listOf(Cell(0, 0)) else emptyList(), emptyList(), 0.0, 0, 0)
            val result = mutableListOf<Trace>()
            setContent {
                CompositionLocalProvider(LocalGameSettings provides GameSettings(sound = false, haptics = false)) {
                    GameScreen(level, { word, found ->
                        engine.classify(level, word, found).also { result += it }
                    }, {})
                }
            }
            check(result)
        }

    @Suppress("UNCHECKED_CAST")
    private fun LayoutInfo.children(): List<LayoutInfo> =
        javaClass.methods.first { it.name.startsWith("getChildren\$") }.invoke(this) as List<LayoutInfo>

    private fun LayoutInfo.layers(): List<GraphicsLayer> = getModifierInfo().mapNotNull { entry ->
        val owner = entry.extra ?: return@mapNotNull null
        owner.javaClass.declaredFields.firstOrNull { it.type == GraphicsLayer::class.java }
            ?.apply { isAccessible = true }?.get(owner) as? GraphicsLayer
    }.distinct()
}

@Implements(value = Path::class, minSdk = 26, isInAndroidSdk = false, callNativeMethodsByDefault = true)
class F56WheelPath : ShadowNativePath() {
    data class Circle(val x: Float, val y: Float, val r: Float, val kind: String)

    companion object {
        private val circles = linkedMapOf<Long, MutableList<Circle>>()
        private val contourTargets = mutableMapOf<Long, MutableList<Int?>>()
        private var captureSegments = false
        private var latestSource = 0L

        fun reset(captureSegments: Boolean = false) {
            latestSource = 0L
            circles.clear()
            contourTargets.clear()
            this.captureSegments = captureSegments
        }
        fun latest(): List<Circle> = circles[latestSource].orEmpty().toList()

        // Copy the native path before the wheel rewinds it on the next frame.
        fun latestPath(): Path? {
            val source = latestSource
            if (circles[source].isNullOrEmpty()) return null
            return Path().also { copy ->
                val destination = org.robolectric.util.ReflectionHelpers.callInstanceMethod<Long>(copy, "readOnlyNI")
                PathNatives.nSet(destination, source)
            }
        }

        // A selection path is made of circle, segment and optional turn contours.
        // Only segment contours carry the destination circle index (-1 for the cap).
        fun latestBridges(outline: Path): Map<Int, Path> {
            val targets = contourTargets.getValue(latestSource)
            val measure = PathMeasure(outline, false)
            val bridges = mutableMapOf<Int, Path>()
            targets.forEachIndexed { index, target ->
                if (target != null) {
                    val bridge = bridges.getOrPut(target, ::Path)
                    check(measure.getSegment(0f, measure.length, bridge, true)) {
                        "Empty bridge contour for target $target"
                    }
                    if (measure.isClosed) bridge.close()
                }
                check(measure.nextContour() == (index < targets.lastIndex)) {
                    "Drawn selection contours do not match the capture at contour $index of ${targets.size}"
                }
            }
            return bridges
        }

        @JvmStatic
        @Implementation(methodName = "nMoveTo")
        fun captureMove(path: Long, x: Float, y: Float) {
            val targets = contourTargets[path]
            if (captureSegments && targets != null) {
                val wheelCalls = Thread.currentThread().stackTrace
                    .filter { it.className == "com.miklushov.wordwisp.ui.WheelKt" }
                targets += when {
                    wheelCalls.any { it.methodName.startsWith("joinPath") } -> null
                    wheelCalls.any { it.methodName.startsWith("tailShape") } -> -1
                    else -> circles.getValue(path).lastIndex.takeIf { it > 0 }
                }
            }
            PathNatives.nMoveTo(path, x, y)
        }

        @JvmStatic
        @Implementation(methodName = "nRewind")
        fun captureRewind(path: Long) {
            circles[path]?.clear()
            contourTargets[path]?.clear()
            PathNatives.nRewind(path)
        }

        @JvmStatic
        @Implementation(methodName = "nAddCircle")
        fun captureCircle(path: Long, x: Float, y: Float, r: Float, direction: Int) {
            val stack = Thread.currentThread().stackTrace
            if (stack.any { it.className == "com.miklushov.wordwisp.ui.WheelKt" && it.methodName.startsWith("circlePath") }) {
                val kind = if (stack.any { it.methodName.startsWith("tailShape") }) "tail" else "disc"
                // A reused native address keeps its old position in the map.
                latestSource = path
                circles.getOrPut(path, ::mutableListOf).add(Circle(x, y, r, kind))
                if (captureSegments) contourTargets.getOrPut(path, ::mutableListOf).add(null)
            }
            PathNatives.nAddCircle(path, x, y, r, direction)
        }
    }
}
