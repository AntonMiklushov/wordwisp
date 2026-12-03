package com.miklushov.wordwisp.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.PathMeasure
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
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
import kotlin.math.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ru-rRU-w320dp-h640dp-port-night-mdpi", shadows = [F56WheelPath::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F76GooEdgeTest {
    @Test fun twoLetterRetreatReleaseAndOutsideDrag() = verify("струна", tapMode = true) {
        tap(0)
        hold("tap", 12)
        assertEquals(listOf(0), selected())
        down(0)
        move(points[1] + Offset(0f, 12f))
        hold("mid-take", 1)
        assertEquals(listOf(0, 1), selected())
        up()
        hold("mid-release", 24)
        assertEquals(listOf("ст"), submitted.map(String::lowercase))
        down(0)
        val center = points.reduce(Offset::plus) / points.size.toFloat()
        val r = (points[0] - center).getDistance()
        hold("press", 12)
        for (i in 1..24) {
            val angle = 2 * PI * i / (24 * points.size)
            move(center + Offset(r * sin(angle).toFloat(), -r * cos(angle).toFloat()))
            hold("rim-take", 1)
        }
        assertEquals(listOf(0, 1), selected())
        move(points[0])
        hold("retreat", 16)
        assertEquals(listOf(0), selected())
        move(points[0] + Offset(0f, -72f))
        hold("outside", 16)
        up()
        hold("outside-release", 24)
        assertEquals(1, submitted.size)
    }

    @Test fun sixLetterTwoStrandFoldsHaveNoCorners() = verify("строки") {
        down(0)
        hold("press", 12)
        move(points[3])
        hold("opposite take", 12)
        assertEquals(listOf(0, 3), selected())
        val inward = points[0] - points[3]
        for (degrees in listOf(7, 13, 17, 23, 34, 55, 76)) {
            val rad = degrees * PI / 180
            val c = cos(rad).toFloat()
            val s = sin(rad).toFloat()
            move(points[3] + Offset(inward.x * c - inward.y * s, inward.x * s + inward.y * c) * .60f)
            hold("return ${degrees}°", 8)
        }
        up()
        hold("release", 24)
    }

    @Test fun sevenLetterZigzagFoldsHaveNoCorners() = verify("строчки") {
        down(0)
        hold("press", 12)
        for (slot in listOf(2, 6, 3, 1, 5, 4)) {
            move(points[slot])
            hold("take $slot", 10)
        }
        assertEquals(7, selected().size)
        up()
        hold("release", 28)
        assertEquals(listOf("сриоткч"), submitted.map(String::lowercase))
    }

    @Test fun outsideCapMovement() = F73GooOracleTest().aSettledCapFollowsTheFingerWithinTheMovementLimit()

    @Test fun darkGlyphCoverage() = F73GooOracleTest().darkGlyphKeepsItsInkWhereTheTubeDoesNotCoverIt()

    @Test fun twentyDegreeReturnSlit() = F74GooFalsifierTest().oppositeTakeThenTwentyDegreeReturnHasNoSlit()

    private fun verify(letters: String, tapMode: Boolean = false, trace: Probe.() -> Unit) {
        val fontScale = RuntimeEnvironment.getFontScale()
        RuntimeEnvironment.setFontScale(2f)
        try {
            runAndroidComposeUiTest<ComponentActivity> {
                val host = checkNotNull(activity)
                runOnUiThread {
                    WindowCompat.setDecorFitsSystemWindows(host.window, false)
                    assertEquals(320, host.resources.configuration.screenWidthDp)
                    assertEquals(2f, host.resources.configuration.fontScale)
                }
                val submitted = mutableListOf<String>()
                val level = Level(Tier.HARD, letters, letters, listOf(Placed(letters, 0, 0, 0)),
                    emptyList(), emptyList(), 0.0, 0, 0)
                setContent {
                    CompositionLocalProvider(LocalGameSettings provides GameSettings(
                        theme = "dark", sound = false, haptics = false, tapMode = tapMode,
                    )) {
                        GameScreen(level, { word, _ -> submitted.add(word).let { Trace.None } }, {})
                    }
                }
                val probe = Probe(this, letters, submitted)
                mainClock.autoAdvance = false
                probe.trace()
                probe.finish()
            }
        } finally {
            RuntimeEnvironment.setFontScale(fontScale)
        }
    }

    private class Probe(private val ui: ComposeUiTest, letters: String, val submitted: List<String>) {
        private val wheel = ui.motionTag("wheel")
        private val bounds = wheel.fetchSemanticsNode().boundsInRoot
        private val glyphs = letters.indices.map { ui.motionTag("letter:$it") }
        val points = glyphs.map { it.fetchSemanticsNode().boundsInRoot.center - bounds.topLeft }
        private var frame = 0
        private var contours = 0
        private val defects = linkedMapOf<String, Pair<Double, String>>()
        private val settledCap = 20.4f * bounds.width / 300f
        private var fingerDown = false
        private val route = mutableListOf<Int>()
        private val pixelOracle = F72GooOracleTest()
        private val raster = pixelOracle.javaClass.declaredMethods.single { it.name == "raster" }
            .apply { isAccessible = true }
        private var pocketFrames = 0
        private var artifacts = 0

        fun selected() = glyphs.indices.filter { glyphs[it].fetchSemanticsNode().config[SemanticsProperties.Selected] }
        fun down(slot: Int) {
            fingerDown = true
            route.clear()
            wheel.performTouchInput { down(points[slot]) }
        }
        fun tap(slot: Int) = wheel.performTouchInput { down(points[slot]); up() }
        fun move(p: Offset) = wheel.performTouchInput { moveTo(p, delayMillis = 0) }
        fun up() {
            fingerDown = false
            wheel.performTouchInput { up() }
        }

        fun hold(stage: String, count: Int) = repeat(count) {
            frame++
            ui.runOnUiThread { F56WheelPath.reset(captureSegments = true) }
            ui.mainClock.advanceTimeByFrame()
            ui.onRoot().captureToImage().asAndroidBitmap().recycle()
            val (raw, circles) = ui.runOnUiThread { F56WheelPath.latestPath() to F56WheelPath.latest() }
            if (raw == null) return@repeat
            val selected = selected()
            if (fingerDown) {
                route.retainAll(selected)
                route += selected.filter { it !in route }
            }
            val label = "$stage f$frame selected=$selected"
            assertTrue("$label has non-finite geometry", raw.approximate(.1f).all(Float::isFinite) &&
                circles.all { it.x.isFinite() && it.y.isFinite() && it.r.isFinite() })
            val bridges = ui.runOnUiThread {
                runCatching { F56WheelPath.latestBridges(raw) }.getOrElse {
                    println("$label: bridge capture failed: ${it.message}")
                    emptyMap()
                }
            }
            val discs = circles.filter { it.kind == "disc" }
            val cap = circles.lastOrNull { it.kind == "tail" }
            inspectPixels(raw, discs, cap, label, stage)
            if (circles.size >= 3 && circles.all { it.r >= 2f } && (cap == null || cap.r >= .8f * settledCap)) {
                val limit = limit(circles.minOf { it.r })
                val noFold = union(Path().apply {
                    circles.forEach { addCircle(it.x, it.y, it.r, Path.Direction.CCW) }
                    bridges.values.forEach(::addPath)
                })?.approximate(.05f)
                val fullOutline = union(raw)
                var measured = false
                val visit: (Double, Offset) -> Unit = { turn, point ->
                    measured = true
                    if (turn > limit) {
                        val distance = noFold?.let { distanceTo(it, point) } ?: 0f
                        val kind = if (distance > .35f) "fold S2'" else "outline S2'"
                        defect("$stage $kind", turn - limit, "$label $kind: ${fmt(turn)}° vs ${fmt(limit)}° at $point, " +
                            "${fmt(distance.toDouble())} px from outline without fold fills")
                    }
                }
                if (fullOutline != null) measureTurn(fullOutline, raw, visit)
                else {
                    var peak = 0.0
                    val turns = measureRenderedTrailTurns(raw, label, 1f) { turn, _, point ->
                        peak = maxOf(peak, abs(turn))
                        visit(abs(turn), point)
                    }
                    println("$label: native whole-outline UNION failed, measured $turns raster turns, " +
                        "peak ${fmt(peak)}° vs ${fmt(limit)}°")
                }
                check(measured) { "$label unmeasured: no whole-outline turns" }
            }
            for ((target, bridge) in bridges) {
                val a = if (target != -1) discs.getOrNull(target - 1)
                    else if (!fingerDown) discs.lastOrNull()
                    else route.lastOrNull()?.let { slot ->
                        val nearby = discs.filter { (Offset(it.x, it.y) - points[slot]).getDistance() <= 1f }
                        nearby.maxByOrNull { it.r }
                    }
                val b = if (target == -1) cap else discs.getOrNull(target)
                if (a == null || b == null) continue
                val isTail = target == -1
                val entering = cap != null && cap.r < .8f * settledCap
                val parts = Path(bridge).apply {
                    for (c in listOf(a, b)) addCircle(c.x, c.y, c.r, Path.Direction.CCW)
                }
                val shape = checkNotNull(union(parts)) { "$label unmeasured: native link UNION failed for $target" }
                val segment = if (isTail) "cap" else "link ${target - 1}→$target"
                if (!entering && minOf(a.r, b.r) >= 2f) {
                    val limit = limit(minOf(a.r, b.r))
                    measureTurn(shape, parts) { turn, point ->
                        if (turn > limit) defect("$stage strand S2'", turn - limit,
                            "$label $segment S2': ${fmt(turn)}° vs ${fmt(limit)}° at $point, radii ${a.r}, ${b.r}")
                    }
                }
                val capRadius = cap?.r ?: settledCap
                val delta = Offset(b.x - a.x, b.y - a.y)
                val length = delta.getDistance()
                if (length <= a.r + b.r) continue
                val axis = delta / length
                val path = shape.approximate(.005f)
                val profile = FloatArray((length * 4).toInt()) { i -> width(path, a.x, a.y, axis, i / 4f) }
                if (!entering && (fingerDown || cap != null)) {
                    val unit = settledCap / 20.4f
                    val adjacent = !isTail && abs(length - (points[1] - points[0]).getDistance()) <= 1f
                    val isSettled = a.r >= (if (target == 1) 31.875f else 25.5f) * unit - .25f &&
                        b.r >= 25.5f * unit - .25f
                    val minimum = (if (adjacent && isSettled) 1.1f else .5f) * capRadius
                    val narrow = profile.indices.filter { it / 4f in a.r..(length - b.r) }
                        .minByOrNull { profile[it] }
                    if (narrow != null && minimum - profile[narrow] > .05f) defect("$stage S4'", (minimum - profile[narrow]).toDouble(),
                        "$label $segment S4': ${profile[narrow]} px vs $minimum px at ${narrow / 4f} px " +
                            "(end radii ${a.r}, ${b.r}; span $length px; recorded circles $circles)")
                }
                for (i in 1 until profile.lastIndex) {
                    val nearLetter = abs(i / 4f - a.r) <= capRadius ||
                        (!isTail && abs(i / 4f - (length - b.r)) <= capRadius)
                    if (!nearLetter || profile[i] > minOf(profile[i - 1], profile[i + 1])) continue
                    val reach = (4 * capRadius).toInt()
                    val left = profile.slice((i - reach).coerceAtLeast(0) until i).max()
                    val right = profile.slice(i + 1..(i + reach).coerceAtMost(profile.lastIndex)).max()
                    val depth = minOf(left, right) - profile[i]
                    if (depth > 1f) defect("$stage 2''", depth.toDouble(),
                        "$label $segment 2'': $left → ${profile[i]} → $right px at ${i / 4f} px")
                }
            }
        }

        private fun inspectPixels(
            raw: Path, discs: List<F56WheelPath.Circle>, cap: F56WheelPath.Circle?, label: String, stage: String,
        ) {
            val rect = RectF()
            @Suppress("DEPRECATION")
            raw.computeBounds(rect, true)
            val x0 = floor(rect.left + bounds.left).toInt() - 3
            val y0 = floor(rect.top + bounds.top).toInt() - 3
            val w = ceil(rect.right + bounds.left).toInt() - x0 + 3
            val h = ceil(rect.bottom + bounds.top).toInt() - y0 + 3
            val translate: Canvas.() -> Unit = { translate(bounds.left - x0, bounds.top - y0) }
            val mask = raster.invoke(pixelOracle, w, h, raw, x0, y0, translate)
            fun query(method: String, vararg args: Any): Any = checkNotNull(mask.javaClass.declaredMethods
                .single { it.name == method }.apply { isAccessible = true }.invoke(mask, *args))
            val rawParts = query("components") as List<*>
            if (rawParts.size > 1) defect("$stage detached", rawParts.size.toDouble(), "$label detached: $rawParts")
            if (fingerDown && discs.size >= 2) {
                val opened = query("opened", .25f * settledCap)
                val parts = opened.javaClass.getDeclaredMethod("components").apply { isAccessible = true }
                    .invoke(opened) as List<*>
                if (parts.size != 1) defect("$stage opened", abs(parts.size - 1).toDouble(),
                    "$label after a ${.25f * settledCap} px opening: $parts")
            }
            val outside = query("exterior") as BooleanArray
            @Suppress("UNCHECKED_CAST")
            val pockets = query("pockets", outside) as List<Pair<Int, Float>>
            if (points.size == 7 && frame == 88) println("$label pocket comparison: $pockets")
            if (pockets.isNotEmpty()) {
                pocketFrames++
                val width = pockets.minOf { it.second }
                if (width < 4f) defect("$stage pockets", (4f - width).toDouble(),
                    "$label: ${pockets.size} enclosed pockets (area px², min width px) $pockets")
            }
            val pixels = mask.javaClass.getDeclaredField("pixels").apply { isAccessible = true }.get(mask) as IntArray
            fun ink(x: Int, y: Int) = pixels[y * w + x].ushr(24) >= 128
            fun opposed(x: Int, y: Int, dx: Int, dy: Int, steps: Int) = !ink(x, y) &&
                (1..steps).any { ink(x + dx * it, y + dy * it) } &&
                (1..steps).any { ink(x - dx * it, y - dy * it) }
            val directions = listOf(Triple(1, 0, 2), Triple(0, 1, 2), Triple(1, 1, 1), Triple(1, -1, 1))
            fun slit(x: Int, y: Int) = !ink(x, y) && outside[y * w + x] &&
                directions.any { (dx, dy, steps) ->
                    opposed(x, y, dx, dy, steps) &&
                        (opposed(x - dy, y + dx, dx, dy, steps) || opposed(x + dy, y - dx, dx, dy, steps))
                }
            if (stage == "take 3" && frame == 33) {
                val x = 119 - x0
                val y = 448 - y0
                if (x in 3 until w - 3 && y in 3 until h - 3) {
                    println("$label slit comparison at (119,448): ${slit(x, y)}, alpha=${pixels[y * w + x].ushr(24)}/255")
                }
            }
            for (y in 3 until h - 3) for (x in 3 until w - 3) {
                if (ink(x, y) || !outside[y * w + x]) continue
                val point = Offset(x + x0 + .5f - bounds.left, y + y0 + .5f - bounds.top)
                // Leave ambiguous near-cap candidates to the scripted exact exemption check.
                if (discs.size > 2 && cap != null && (point - Offset(cap.x, cap.y)).getDistance() <= 2 * cap.r) continue
                if (slit(x, y)) {
                    val alpha = pixels[y * w + x].ushr(24)
                    defect("$stage slit", (256 - alpha).toDouble(), "$label slit at (${x + x0},${y + y0}), alpha=$alpha/255")
                }
            }
        }

        private fun union(path: Path): Path? = Path(path).takeIf { it.op(Path(), Path.Op.UNION) }

        private fun limit(radius: Float) = maxOf(4.0, Math.toDegrees(1.5 / radius))

        // The native UNION can return edges that the drawn shape does not have, such as the chord that closes
        // a strand inside its disc. A turn counts only where the outline follows the edge of the drawn fill
        // from a pixel before it to a pixel after it.
        private fun measureTurn(path: Path, drawn: Path, visit: (Double, Offset) -> Unit) {
            val measure = PathMeasure(path, true)
            val a = FloatArray(2)
            val b = FloatArray(2)
            val p = FloatArray(2)
            val q = FloatArray(2)
            val probe = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(probe)
            val smooth = Paint(Paint.ANTI_ALIAS_FLAG)
            // The fill covers a part of a quarter-pixel box around a point on its edge.
            fun onEdge(at: FloatArray): Boolean {
                probe.eraseColor(0)
                canvas.save()
                canvas.translate(.5f, .5f)
                canvas.scale(4f, 4f)
                canvas.translate(-at[0], -at[1])
                canvas.drawPath(drawn, smooth)
                canvas.restore()
                return probe.getPixel(0, 0) ushr 24 in 8..247
            }
            do {
                if (measure.length < 2f) continue
                contours++
                for (phase in listOf(0f, .5f)) {
                    var x = phase
                    while (x < measure.length) {
                        check(measure.getPosTan(x, p, a))
                        check(measure.getPosTan((x + 1f) % measure.length, q, b))
                        val turn = Math.toDegrees(abs(atan2(a[0] * b[1] - a[1] * b[0],
                            a[0] * b[0] + a[1] * b[1]).toDouble()))
                        val point = Offset(p[0], p[1])
                        if (turn <= 4.0 || onEdge(p) && onEdge(q) && listOf(x - 1f, x + 2f).all {
                                check(measure.getPosTan((it + measure.length) % measure.length, q, null))
                                onEdge(q)
                            }) visit(turn, point) else artifacts++
                        x += 1f
                    }
                }
            } while (measure.nextContour())
        }

        private fun distanceTo(outline: FloatArray, p: Offset): Float {
            var distance = Float.POSITIVE_INFINITY
            for (i in 3 until outline.size step 3) {
                if (outline[i] == outline[i - 3]) continue
                val a = Offset(outline[i - 2], outline[i - 1])
                val b = Offset(outline[i + 1], outline[i + 2])
                val d = b - a
                if (d == Offset.Zero) continue
                val u = ((p.x - a.x) * d.x + (p.y - a.y) * d.y) / d.getDistanceSquared()
                distance = minOf(distance, (p - (a + d * u.coerceIn(0f, 1f))).getDistance())
            }
            return distance
        }

        private fun width(outline: FloatArray, x0: Float, y0: Float, axis: Offset, x: Float): Float {
            var below = Float.NEGATIVE_INFINITY
            var above = Float.POSITIVE_INFINITY
            for (i in 3 until outline.size step 3) {
                if (outline[i] == outline[i - 3]) continue
                val ax = outline[i - 2] - x0
                val ay = outline[i - 1] - y0
                val bx = outline[i + 1] - x0
                val by = outline[i + 2] - y0
                val a = ax * axis.x + ay * axis.y
                val b = bx * axis.x + by * axis.y
                if (x < minOf(a, b) || x >= maxOf(a, b)) continue
                val t = (x - a) / (b - a)
                val y = (ay + (by - ay) * t) * axis.x - (ax + (bx - ax) * t) * axis.y
                if (y <= 0) below = maxOf(below, y)
                if (y >= 0) above = minOf(above, y)
            }
            return if (above.isFinite() && below.isFinite()) above - below else 0f
        }

        private fun fmt(n: Double) = java.lang.String.format(java.util.Locale.ROOT, "%.2f", n)

        private fun defect(kind: String, excess: Double, witness: String) {
            if (excess > (defects[kind]?.first ?: 0.0)) defects[kind] = excess to witness
        }

        fun finish() {
            assertTrue("No contours measured", contours > 0)
            val report = defects.values.joinToString("\n") { it.second }
            println("$frame frames, $contours contours, $pocketFrames frames with pockets, " +
                "$artifacts turns off the drawn edge\n$report")
            assertTrue(report, defects.isEmpty())
        }
    }
}
