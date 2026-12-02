package com.miklushov.wordwisp.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.StateRestorationTester
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class GameScreenFalsificationTest {
    private val level = Level(
        Tier.MEDIUM, "STONE", "STONE", listOf(Placed("STONE", 0, 0, 0)),
        emptyList(), emptyList(), 0.0, 0, 0,
    )

    @Test fun traceIncludesLettersVisitedInBatchedTouchSamples() = withWindow {
        val submitted = mutableListOf<String>()
        setContent { GameScreen(level, { word, _ -> submitted += word; Trace.None }, {}) }
        val wheel = onNodeWithTag("wheel")
        val origin = wheel.fetchSemanticsNode().boundsInRoot.topLeft
        val points = (0..2).map { letter(it).fetchSemanticsNode().boundsInRoot.center - origin }

        fun flick(withHistory: Boolean) {
            wheel.performTouchInput {
                down(points[0])
                updatePointerTo(0, points[2])
                // Compose's injection API forwards historical positions in root coordinates.
                if (withHistory) moveWithHistory(listOf(-8L), listOf(points[1] + origin), 16L)
                else move(16L)
                up()
            }
        }

        flick(withHistory = false)
        flick(withHistory = true)
        runOnIdle { assertEquals("Only the batched path visits T", listOf("SO", "STO"), submitted) }
    }

    @Test fun savingAndRestoringRetainsAnUnsubmittedAccessibleWord() = withWindow {
        val saved = StateRestorationTester(this)
        saved.setContent { GameScreen(level, { _, _ -> Trace.None }, {}) }
        selectLetters(1, 2)
        fun selection() = listOf(1, 2).map { letter(it).fetchSemanticsNode().config[SemanticsProperties.Selected] }
        assertEquals("Selected slots before saved-state restoration", listOf(true, true), selection())

        saved.emulateSaveAndRestore()

        assertEquals("Selected slots after saved-state restoration", listOf(true, true), selection())
    }

    @Test fun finalHintCompletesAPuzzleWhoseCellsAreAllRevealed() = withWindow {
        var solved = 0
        setContent { GameScreen(level, { _, _ -> Trace.None }, { solved++ }) }
        repeat(level.root.length) { onNodeWithTag("hint").performClick() }

        level.root.indices.forEach { column ->
            assertEquals(level.root[column].toString(),
                onNodeWithTag("cell:0:$column", useUnmergedTree = true).fetchSemanticsNode()
                    .config[SemanticsProperties.Text].single().text)
        }
        runOnIdle { assertEquals("Solve callbacks after revealing the entire grid", 1, solved) }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun submittedLettersFlyThroughTheGapBetweenWheelAndGrid() = withWindow {
        var solved = false
        setContent { GameScreen(level, { word, _ -> if (word == "STONE") Trace.Grid(0) else Trace.None }, {
            solved = true
        }) }
        val wheel = onNodeWithTag("wheel")
        val origin = wheel.fetchSemanticsNode().boundsInRoot.topLeft
        val points = level.wheel.indices.map { letter(it).fetchSemanticsNode().boundsInRoot.center - origin }
        val gapTop = onNodeWithTag("grid").fetchSemanticsNode().boundsInRoot.bottom.toInt() + 4
        val gapBottom = origin.y.toInt() - 64
        assertTrue("The test needs a visible gap above the current-word chip", gapBottom > gapTop)
        fun gapPixels() = onRoot().captureToImage().let {
            it.toPixelMap(startY = gapTop, width = it.width, height = gapBottom - gapTop).buffer
        }

        val before = gapPixels()
        wheel.performTouchInput {
            down(points.first())
            points.drop(1).forEach { moveTo(it) }
        }
        mainClock.autoAdvance = false
        wheel.performTouchInput { up() }
        var flew = false
        repeat(16) {
            mainClock.advanceTimeByFrame()
            if (!gapPixels().contentEquals(before)) flew = true
        }

        runOnIdle { assertTrue("The trace must solve the puzzle before checking motion", solved) }
        assertTrue("No letter crossed the gap from the wheel to the grid in 16 frames", flew)
    }

    @Test fun bonusCounterOpensTheFoundBonusWords() = withWindow {
        setContent { GameScreen(level, { word, _ -> if (word == "TON") Trace.Bonus else Trace.None }, {}) }
        selectLetters(1, 2, 3)
        val submit = onNodeWithTag("wheel").fetchSemanticsNode().config[SemanticsActions.CustomActions]
            .single { it.label == "Submit word" }
        runOnIdle { assertTrue(submit.action()) }
        onNodeWithText("1").assertExists()

        val bonus = onNodeWithContentDescription("Bonus words")
        assertTrue("Bonus words has no action to open the list",
            bonus.fetchSemanticsNode().config.contains(SemanticsActions.OnClick))
        bonus.performClick()
        onNodeWithText("TON").assertExists()
    }

    @Test fun compactWindowKeepsTheCurrentWordVisibleAndSubmittable() = withWindow(360, 400) {
        setContent { GameScreen(level.copy(tier = Tier.EXPERT), { _, _ -> Trace.None }, {}) }
        selectLetters(0, 1)

        assertTrue("Current word is not displayed in a 360 × 400 dp window",
            onNode(hasText("ST") and hasClickAction()).isDisplayed())
    }

    @Test fun compactLandscapeChoosesTheOrientationWithLargerCells() = withWindow(500, 300) {
        setContent { GameScreen(level.copy(tier = Tier.EXPERT), { _, _ -> Trace.None }, {}) }

        val grid = onNodeWithTag("grid").getUnclippedBoundsInRoot()
        val wheel = onNodeWithTag("wheel").getUnclippedBoundsInRoot()
        assertTrue("At 500 × 300 dp the side-by-side grid has larger cells; grid $grid, wheel $wheel",
            grid.right <= wheel.left)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun wheelLettersFitAtTwoHundredPercentFontScale() = withWindow {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                GameScreen(level, { _, _ -> Trace.None }, {})
            }
        }

        val layouts = mutableListOf<TextLayoutResult>()
        letter(0).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val text = layouts.single()
        assertFalse("Wheel glyph ${text.layoutInput.text} clips at 200% font scale in ${text.size}",
            text.hasVisualOverflow)
    }

    @Test fun emptyGridBordersHaveNonTextContrastInDarkMode() = withWindow(dark = true) {
        var contrast = 0f
        setContent {
            val palette = rememberPalette(Tier.MEDIUM.ordinal)
            contrast = (palette.hairline.luminance() + .05f) / (palette.bg.luminance() + .05f)
        }

        runOnIdle { assertTrue("Dark empty-cell border contrast is $contrast:1", contrast >= 3f) }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.letter(slot: Int) =
        onNodeWithTag("letter:$slot", useUnmergedTree = true)

    private fun AndroidComposeUiTest<ComponentActivity>.selectLetters(vararg slots: Int) {
        slots.forEach { slot ->
            letter(slot).performSemanticsAction(SemanticsActions.OnClick) { assertTrue(it()) }
        }
    }

    private fun withWindow(
        width: Int = 390,
        height: Int = 844,
        dark: Boolean = false,
        test: AndroidComposeUiTest<ComponentActivity>.() -> Unit,
    ) {
        val orientation = if (width > height) "land" else "port"
        val night = if (dark) "night" else "notnight"
        RuntimeEnvironment.setQualifiers("w${width}dp-h${height}dp-$orientation-$night-mdpi")
        runAndroidComposeUiTest<ComponentActivity> {
            val window = requireNotNull(activity).window
            runOnUiThread { WindowCompat.setDecorFitsSystemWindows(window, false) }
            test()
        }
    }
}
