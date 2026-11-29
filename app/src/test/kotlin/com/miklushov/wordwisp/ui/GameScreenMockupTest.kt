package com.miklushov.wordwisp.ui

import android.app.Activity
import android.content.Context
import android.graphics.Rect as AndroidRect
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowInfoTrackerDecorator
import androidx.window.layout.WindowLayoutInfo
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment

internal data class MockupGrid(val region: Rect, val sideBySide: Boolean, val cellSize: Int) {
    val minimumCellSize get() = cellSize * .95f
}

// design/mockup.html:93–106, 123–132, 175–176, 450–476.
internal fun mockupGrid(width: Int, height: Int, tier: Tier, tabletop: Boolean = false): MockupGrid {
    val top = if (height < 520) 56f else 84f
    val columns = if (tier == Tier.EXPERT) 10 else 9
    val rows = if (tier == Tier.EXPERT) 8 else 7

    fun candidate(regionWidth: Float, bottom: Float, sideBySide: Boolean = false): MockupGrid {
        val region = Rect(0f, top, regionWidth, bottom)
        val w = region.width - 32f
        val h = region.height - 16f
        val gap = (minOf(w, h) / 70).roundToInt().coerceAtLeast(4)
        val cell = minOf(84f, (w - gap * (columns - 1)) / columns, (h - gap * (rows - 1)) / rows).toInt()
        return MockupGrid(region, sideBySide, cell)
    }

    if (tabletop) return candidate(width.toFloat(), height / 2f)
    val stackedWheel = minOf(width - 64f, (height - top) * .42f, 420f).toInt().coerceAtLeast(170)
    val stacked = candidate(width.toFloat(), height - 56f - stackedWheel - 16f)
    val sideBySide = candidate(width / 2f, height.toFloat(), sideBySide = true)
    return if (sideBySide.cellSize > stacked.cellSize) sideBySide else stacked
}

@OptIn(ExperimentalTestApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
class GameScreenMockupTest(private val width: Int, private val height: Int, private val posture: String) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}x{1}-{2}")
        fun presets(): List<Array<Any>> = listOf(
            arrayOf(390, 844, "flat"), arrayOf(360, 640, "flat"), arrayOf(844, 390, "flat"),
            arrayOf(344, 882, "flat"), arrayOf(712, 820, "flat"), arrayOf(712, 820, "tabletop"),
            arrayOf(412, 460, "flat"), arrayOf(1180, 820, "flat"),
        )
    }

    private val tabletop = posture == "tabletop"

    @Test fun fillsAndCentresFixedTierGridAndClearsWheelControls() {
        val orientation = if (width > height) "land" else "port"
        RuntimeEnvironment.setQualifiers("w${width}dp-h${height}dp-$orientation-notnight-mdpi")
        if (tabletop) installTabletop()
        try {
            runAndroidComposeUiTest<ComponentActivity> {
                val window = requireNotNull(activity).window
                runOnUiThread { WindowCompat.setDecorFitsSystemWindows(window, false) }
                val level = mutableStateOf(fullLevel(Tier.EASY))
                setContent {
                    Box(Modifier.fillMaxSize()) {
                        key(level.value) { GameScreen(level.value, { _, _ -> Trace.None }, {}) }
                    }
                }
                onRoot().assertWidthIsEqualTo(width.dp).assertHeightIsEqualTo(height.dp)
                val failures = mutableListOf<String>()
                for (tier in Tier.entries) {
                    val full = fullLevel(tier)
                    val compact = compactLevel(tier)
                    runOnIdle { level.value = full }
                    val fullSize = checkLayout(full, "full", failures)
                    runOnIdle { level.value = compact }
                    val compactSize = checkLayout(compact, "compact", failures)
                    if (fullSize.cells != compactSize.cells) {
                        failures += "$tier cell size changed with level bounds: ${fullSize.cells} → ${compactSize.cells} dp"
                    }
                    if (abs(fullSize.box.width - compactSize.box.width) > 1f ||
                        abs(fullSize.box.height - compactSize.box.height) > 1f) {
                        failures += "$tier grid box changed with level bounds: " +
                            "${fullSize.box} → ${compactSize.box} dp"
                    }
                }
                assertTrue(failures.joinToString("\n"), failures.isEmpty())
            }
        } finally {
            if (tabletop) WindowInfoTracker.reset()
        }
    }

    private data class GridSize(val cells: Set<Size>, val box: Size)

    private fun ComposeUiTest.checkLayout(level: Level, shape: String, failures: MutableList<String>): GridSize {
        val label = "${level.tier} $shape"
        val cells = level.words.flatMap { it.cells() }.distinct()
            .map { taggedBounds("cell:${it.r}:${it.c}").size }.toSet()
        val cell = cells.minOf { it.minDimension }
        if (cells.size != 1) failures += "$label has mixed cell sizes: $cells dp"
        val expected = mockupGrid(width, height, level.tier, tabletop)
        if (cell < expected.minimumCellSize) {
            failures += "$label cell $cell dp < ${expected.minimumCellSize} dp (95% of mockup ${expected.cellSize} dp)"
        }

        val grid = taggedBounds("grid")
        val wheel = taggedBounds("wheel")
        val centre = expected.region.center
        val distance = (grid.center - centre).getDistance()
        if (distance > cell) failures += "$label grid centre ${grid.center} is $distance dp from $centre (> $cell dp)"
        when {
            expected.sideBySide && grid.right > wheel.left -> failures += "$label expected grid left of wheel: $grid, $wheel"
            !expected.sideBySide && grid.bottom > wheel.top -> failures += "$label expected grid above wheel: $grid, $wheel"
            tabletop && (grid.bottom > height / 2f || wheel.top < height / 2f) ->
                failures += "$label grid and wheel must occupy opposite sides of the tabletop hinge: $grid, $wheel"
        }
        val radius = minOf(wheel.width, wheel.height) / 2f
        for ((name, bounds) in controlBounds()) {
            if (bounds.left < 0f || bounds.top < 0f || bounds.right > width || bounds.bottom > height) {
                failures += "$label $name outside window: $bounds"
            }
            if (name == "shuffle") {
                for (i in level.wheel.indices) {
                    val letter = taggedBounds("letter:$i")
                    if (bounds.overlaps(letter)) failures += "$label shuffle $bounds intersects letter:$i $letter"
                }
                continue
            }
            val nearest = Offset(wheel.center.x.coerceIn(bounds.left, bounds.right),
                wheel.center.y.coerceIn(bounds.top, bounds.bottom))
            val clearance = (nearest - wheel.center).getDistance() - radius
            if (clearance < 0f) failures += "$label $name intersects wheel disc by ${-clearance} dp"
        }
        return GridSize(cells, grid.size)
    }

    private fun ComposeUiTest.controlBounds(): List<Pair<String, Rect>> {
        val required = listOf("hint", "shuffle")
        val other = onAllNodes(SemanticsMatcher("other tagged control or Bonus words") { node ->
            val tag = node.config.getOrNull(SemanticsProperties.TestTag)
            val isButton = node.config.getOrNull(SemanticsProperties.Role) == Role.Button ||
                node.config.contains(SemanticsActions.OnClick)
            val isBonus = node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Bonus words") == true
            tag !in required && (isBonus || (tag != null && !tag.startsWith("letter:") &&
                !tag.startsWith("cell:") && isButton))
        }, useUnmergedTree = true)
        return required.map { it to taggedBounds(it) } + other.fetchSemanticsNodes().mapIndexed { i, node ->
            (node.config.getOrNull(SemanticsProperties.TestTag) ?: "Bonus words") to other[i].boundsInDp()
        }
    }

    private fun ComposeUiTest.taggedBounds(tag: String): Rect = onNodeWithTag(tag, useUnmergedTree = true).boundsInDp()

    private fun SemanticsNodeInteraction.boundsInDp(): Rect = getUnclippedBoundsInRoot().let {
        Rect(it.left.value, it.top.value, it.right.value, it.bottom.value)
    }

    private fun installTabletop() {
        val hinge = object : FoldingFeature {
            override val bounds get() = AndroidRect(0, height / 2, width, height / 2)
            override val isSeparating = true
            override val occlusionType = FoldingFeature.OcclusionType.NONE
            override val orientation = FoldingFeature.Orientation.HORIZONTAL
            override val state = FoldingFeature.State.HALF_OPENED
        }
        val info = flowOf(WindowLayoutInfo(listOf(hinge)))
        WindowInfoTracker.overrideDecorator(object : WindowInfoTrackerDecorator {
            override fun decorate(tracker: WindowInfoTracker): WindowInfoTracker = object : WindowInfoTracker by tracker {
                override fun windowLayoutInfo(activity: Activity) = info
                override fun windowLayoutInfo(context: Context) = info
            }
        })
    }
}

private fun fullLevel(tier: Tier): Level = if (tier == Tier.EXPERT) {
    fixture(tier, "LPSIRUPH", "PURPLISH", listOf(
        Placed("PURPLISH", 0, 3, 1), Placed("PLUSH", 6, 0, 0), Placed("PUPILS", 2, 1, 1),
        Placed("PULP", 4, 1, 0), Placed("PURL", 2, 1, 0), Placed("PIPS", 3, 3, 0),
        Placed("LIP", 2, 4, 1), Placed("LISP", 1, 6, 1), Placed("SLURP", 1, 5, 0),
        Placed("PUPS", 0, 1, 0), Placed("RIPS", 1, 8, 1), Placed("PUSH", 4, 6, 0),
    ))
} else {
    fixture(tier, "STONE", "STONE", listOf(
        Placed("STONE", 2, 6, 1), Placed("NOTES", 2, 2, 0), Placed("SENT", 5, 4, 0),
        Placed("TONE", 0, 2, 1), Placed("SET", 0, 0, 0), Placed("TON", 3, 6, 0),
    ))
}

private fun compactLevel(tier: Tier): Level = if (tier == Tier.EXPERT) {
    fixture(tier, "STALBUOT", "SUBTOTAL", listOf(
        Placed("SUBTOTAL", 2, 2, 0), Placed("OUTLAST", 0, 5, 1), Placed("TOTALS", 4, 2, 0),
        Placed("AUTOS", 1, 3, 1), Placed("ALTOS", 0, 7, 1), Placed("BOLAS", 0, 4, 0),
        Placed("BOAT", 3, 0, 0), Placed("SAT", 2, 2, 1), Placed("STOAT", 6, 4, 0),
        Placed("ABUTS", 2, 0, 1), Placed("BLAST", 1, 9, 1),
    ))
} else {
    fixture(tier, "STONE", "STONE", listOf(Placed("STONE", 0, 4, 1), Placed("NOTES", 0, 0, 0), Placed("SENT", 3, 2, 0)))
}

private fun fixture(tier: Tier, wheel: String, root: String, words: List<Placed>) = Level(
    tier, wheel, root, words, reveal = emptyList(), autoFound = emptyList(), difficulty = 0.0, step = 0, ops = 0,
)
