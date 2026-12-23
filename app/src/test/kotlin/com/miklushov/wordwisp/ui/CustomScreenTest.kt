package com.miklushov.wordwisp.ui

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.StateRestorationTester
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.engine.Cell
import com.miklushov.wordwisp.engine.CustomResult
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.ShareCode
import java.util.concurrent.ConcurrentLinkedQueue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers.ClassParameter

// "plus 5x5" and "lattice 7" from design/generator/final-proto/golden/custom.json.
private val plus = shape("..#..", "..#..", "#####", "..#..", "..#..")
private val lattice = shape("#.#.#.#", "#######", "#.#.#.#", "#######", "#.#.#.#", "#######", "#.#.#.#")
private const val goldenSeed = 1
private val editorCells = (0 until 7).flatMap { row -> (0 until 9).map { col -> Cell(row, col) } }
private fun Cell.tagName() = "ecell:$r:$c"
private fun shape(vararg rows: String): Set<Cell> = buildSet {
    rows.forEachIndexed { r, row -> row.forEachIndexed { c, ch -> if (ch == '#') add(Cell(r, c)) } }
}

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
class CustomScreenTest {
    @Test fun editorTapsPaintsAndErasesWithLiveRulesAndTouchTargets() = withEditor { engine ->
        show(engine)
        onRoot().assertWidthIsEqualTo(390.dp).assertHeightIsEqualTo(844.dp)
        assertEditor(engine, emptySet())
        assertTargets()

        val middle = Cell(2, 2)
        val adjacent = Cell(2, 3)
        val isolated = Cell(6, 8)
        tap(middle)
        assertEditor(engine, setOf(middle))
        tap(adjacent)
        assertEditor(engine, setOf(middle, adjacent))
        tap(isolated)
        assertEditor(engine, setOf(middle, adjacent, isolated))
        tap(isolated)

        val start = Cell(2, 0)
        val end = Cell(2, 4)
        drag(start, end)
        val row = (0..4).map { Cell(2, it) }.toSet()
        assertEditor(engine, row)
        assertTargets()

        val gap = Cell(2, 1)
        tap(gap)
        assertEditor(engine, row - gap)
        drag(start, end)
        assertEditor(engine, emptySet())
    }

    @Test
    @Config(shadows = [CustomFillShadow::class], instrumentedPackages = ["com.miklushov.wordwisp.engine"])
    fun restoredShapeGeneratesOffMainAndSharesTheExactEngineInput() = withEditor { engine ->
        CustomFillShadow.calls.clear()
        val played = ConcurrentLinkedQueue<Pair<Level, String>>()
        val restoration = StateRestorationTester(this)
        restoration.setContent {
            CustomScreen(engine = engine, onPlay = { level: Level, code: String -> played.add(level to code) },
                modifier = Modifier.fillMaxSize())
        }
        plus.forEach { tap(it) }
        assertEditor(engine, plus)
        restoration.emulateSaveAndRestore()
        assertEditor(engine, plus)

        tag("generate").performClick()
        waitUntil(timeoutMillis = 10_000) { played.isNotEmpty() }
        val call = CustomFillShadow.calls.single()
        assertEquals(plus, call.shape)
        assertFalse("Engine.custom ran on main", call.onMain)
        val expected = call.result as CustomResult.Filled
        val (level, code) = played.single()
        assertEquals(expected.level, level)
        assertEquals(ShareCode.encode(plus, call.seed), code)
        val decoded = ShareCode.decode(code)
        assertEquals(plus, decoded.cells)
        assertEquals("Generated seed must round-trip through the code", call.seed, decoded.seed)
    }

    @Test
    @Config(shadows = [CustomFillShadow::class], instrumentedPackages = ["com.miklushov.wordwisp.engine"])
    fun noFillMarksTheEngineRegionWithoutStartingPlay() = withEditor { engine ->
        CustomFillShadow.calls.clear()
        val played = ConcurrentLinkedQueue<Pair<Level, String>>()
        show(engine) { level, code -> played.add(level to code) }
        lattice.forEach { tap(it) }
        assertEditor(engine, lattice)
        tag("generate").performClick()
        waitUntilAtLeastOneExists(hasTestTag("no-fill"), timeoutMillis = 10_000, useUnmergedTree = true)
        tag("no-fill").assertIsDisplayed()

        val call = CustomFillShadow.calls.single()
        assertEquals(lattice, call.shape)
        assertFalse("Engine.custom ran on main", call.onMain)
        val result = call.result as CustomResult.NoFill
        assertTrue("The golden lattice should identify a constrained region", result.region.isNotEmpty())
        assertEquals(result.region.toSet(), cells().filterValues {
            it.config.getOrNull(SemanticsProperties.StateDescription) == "constrained"
        }.keys)
        assertTrue("NoFill started play", played.isEmpty())
    }

    @Test fun importRejectsGarbageThenOpensTheSharersExactPuzzle() = withEditor { engine ->
        val played = ConcurrentLinkedQueue<Pair<Level, String>>()
        show(engine) { level, code -> played.add(level to code) }
        tag("code-input").performTextReplacement("!garbage!")
        tag("import").performClick()
        waitUntilAtLeastOneExists(hasTestTag("code-error"), timeoutMillis = 5_000, useUnmergedTree = true)
        tag("code-error").assertIsDisplayed()
        assertTrue("Invalid code started play", played.isEmpty())

        val code = ShareCode.encode(plus, goldenSeed)
        val decoded = ShareCode.decode(code)
        val expected = engine.custom(decoded.cells, decoded.seed) as CustomResult.Filled
        tag("code-input").performTextReplacement(code)
        tag("import").performClick()
        waitUntil(timeoutMillis = 10_000) { played.isNotEmpty() }
        val (level, receivedCode) = played.single()
        assertEquals(expected.level, level)
        assertEquals(decoded, ShareCode.decode(receivedCode))
    }

    @Test
    @Config(qualifiers = "en-rUS-w360dp-h400dp-port-notnight-mdpi")
    fun errorsStayBesideImportOnAShortScreen() = withEditor { engine ->
        show(engine)
        tag("import").performClick()

        tag("import").assertIsDisplayed()
        for (name in listOf("shape-errors", "code-error")) {
            val message = tag(name).assertIsDisplayed().fetchSemanticsNode()
            assertEquals("$name must be fully visible", message.size.height.toFloat(), message.boundsInWindow.height, 0f)
            onNode(hasTestTag(name) and hasAnyAncestor(hasScrollAction()), useUnmergedTree = true).assertDoesNotExist()
        }
    }

    private fun withEditor(test: ComposeUiTest.(Engine) -> Unit) {
        runAndroidComposeUiTest<ComponentActivity> {
            val host = requireNotNull(activity)
            runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
            fun asset(name: String) = host.assets.open("$name.bin").use { it.readBytes() }
            test(Engine(asset("lexicon"), asset("certified")))
        }
    }

    private fun ComposeUiTest.show(engine: Engine, onPlay: (Level, String) -> Unit = { _, _ -> }) {
        setContent { CustomScreen(engine = engine, onPlay = onPlay) }
    }

    private fun ComposeUiTest.tap(cell: Cell) = tag(cell.tagName()).performTouchInput { click() }

    private fun ComposeUiTest.drag(first: Cell, last: Cell) {
        val root = onRoot()
        val origin = root.fetchSemanticsNode().boundsInRoot.topLeft
        val start = tag(first.tagName()).fetchSemanticsNode().boundsInRoot.center - origin
        val end = tag(last.tagName()).fetchSemanticsNode().boundsInRoot.center - origin
        root.performTouchInput { swipe(start, end, durationMillis = 240) }
    }

    private fun ComposeUiTest.cells(): Map<Cell, SemanticsNode> {
        val editorTag = SemanticsMatcher("editor cell") {
            it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("ecell:") == true
        }
        val nodes = onAllNodes(editorTag, useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals("exactly 9 columns by 7 rows", editorCells.size, nodes.size)
        val byTag = nodes.associateBy { it.config[SemanticsProperties.TestTag] }
        assertEquals(editorCells.map { it.tagName() }.toSet(), byTag.keys)
        return editorCells.associateWith { byTag.getValue(it.tagName()) }
    }

    private fun ComposeUiTest.assertEditor(engine: Engine, shape: Set<Cell>) {
        val errors = engine.shapeErrors(shape)
        val badCells = errors.flatMap { it.cells }.toSet()
        for ((cell, node) in cells()) {
            assertEquals("${cell.tagName()} selected", cell in shape, node.config.getOrNull(SemanticsProperties.Selected))
            assertEquals("${cell.tagName()} error state", cell in badCells,
                node.config.getOrNull(SemanticsProperties.StateDescription) == "error")
        }
        if (shape.isNotEmpty() && errors.isEmpty()) tag("generate").assertIsEnabled()
        else tag("generate").assertIsNotEnabled()
        if (errors.isNotEmpty()) {
            val messages = tag("shape-errors").assertIsDisplayed().fetchSemanticsNode().messageText()
            for (error in errors) {
                val text = when (error.message) {
                    "empty shape" -> "Draw a grid."
                    "cell in no run" -> "Every cell must be part of a word."
                    "not connected" -> "Connect all parts of the grid."
                    else -> error.message.replace(Regex("run of (\\d+)"), "A row of $1 cells.")
                }
                assertTrue("Missing '$text' in $messages", text in messages)
            }
        }
    }

    private fun SemanticsNode.messageText(): String = (
        config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + children.map { it.messageText() }
        ).joinToString(" ")

    private fun ComposeUiTest.assertTargets() {
        val editorMin = with(density) { 32.dp.toPx() }
        val controlMin = with(density) { 48.dp.toPx() }
        for ((cell, node) in cells()) assertTarget(cell.tagName(), node, editorMin)
        for (node in onAllNodes(hasClickAction(), useUnmergedTree = true).fetchSemanticsNodes()) {
            val tag = node.config.getOrNull(SemanticsProperties.TestTag)
            if (tag?.startsWith("ecell:") != true) assertTarget(tag ?: node.messageText(), node, controlMin)
        }
    }

    private fun assertTarget(name: String, node: SemanticsNode, minimum: Float) {
        val bounds = node.touchBoundsInRoot
        assertTrue("$name target $bounds must be at least $minimum px in each dimension",
            bounds.width >= minimum && bounds.height >= minimum)
    }
}

@Implements(Engine::class, isInAndroidSdk = false)
class CustomFillShadow {
    @RealObject private lateinit var engine: Engine

    @Implementation
    protected fun custom(shape: Set<Cell>, seed: Int): CustomResult {
        val onMain = Looper.myLooper() == Looper.getMainLooper()
        // Reproduce the golden NoFill branch independently of the UI's seed picker.
        val engineSeed = if (shape == lattice) goldenSeed else seed
        val result = Shadow.directlyOn<CustomResult, Engine>(engine, Engine::class.java, "custom",
            ClassParameter.from(Set::class.java, shape), ClassParameter.from(Int::class.javaPrimitiveType!!, engineSeed))
        calls.add(Call(shape.toSet(), seed, onMain, result))
        return result
    }

    data class Call(val shape: Set<Cell>, val seed: Int, val onMain: Boolean, val result: CustomResult)

    companion object {
        val calls = ConcurrentLinkedQueue<Call>()
    }
}
