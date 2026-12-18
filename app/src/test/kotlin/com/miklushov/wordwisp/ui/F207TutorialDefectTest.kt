package com.miklushov.wordwisp.ui

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextLayoutResult
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class F207TutorialDefectTest {
    @Test fun definitionOpenedBeforeBothAnswersDoesNotUnlockPlay() = tutorial {
        submit("CAT")
        touch("cell:0:0")
        awaitCard()
        submit("ACT")
        assertFalse("Play appeared after a definition opened before both words were solved",
            motionTag("tutorial-play").isDisplayed())
        motionTag("tutorial-step:3").assertIsDisplayed()
    }

    @Test fun bonusWordDefinitionDoesNotUnlockPlay() = tutorial("ru") {
        submit("КТО")
        submit("КОТ")
        submit("ТОК")
        motionTag("tutorial-step:3").assertIsDisplayed()
        touch("bonus words")
        val chip = hasTestTag("bonus-word") and hasText("КТО") and hasClickAction()
        waitUntilAtLeastOneExists(chip, 5_000, useUnmergedTree = true)
        onNode(chip, useUnmergedTree = true).performClick()
        val play = motionTag("tutorial-play")
        waitUntil("bonus list closes after choosing КТО", 5_000) { !motionTag("bonus-word").isDisplayed() }
        waitForIdle()
        assertFalse("Play appeared after opening the bonus word КТО", play.isDisplayed())
        assertTrue("Choosing КТО closes the bonus list without keeping its definition open",
            motionTag("definition").isDisplayed())
        motionTag("tutorial-step:3").assertIsDisplayed()
    }

    @Test fun englishLargeTextKeepsTheDefinitionOpenAndPlayFits() = largeText("en", "CAT", "ACT", "Play")

    @Test fun russianLargeTextKeepsTheDefinitionOpenAndPlayFits() = largeText("ru", "КОТ", "ТОК", "Играть")

    @Test fun statsEmptyMessageDoesNotUseOldEndlessName() = f101Window { prefs ->
        f101App(prefs)
        f101Tap("stats")
        waitUntilAtLeastOneExists(hasTestTag("stats-empty:endless"), 5_000)
        val empty = motionTag("stats-empty:endless")
        empty.performScrollTo().assertIsDisplayed()
        val message = empty.fetchSemanticsNode().config[SemanticsProperties.Text].single().text
        assertFalse("Endless levels empty state still says ‘$message’", "an Endless level" in message)
    }

    @Test fun publicReadmeUsesTheNewModeName() {
        val modes = File("../README.md").readText().substringAfter("Modes:").substringBefore("Levels come from")
        assertTrue("The README mode list is missing ‘Endless levels’: ${modes.trim()}", "Endless levels" in modes)
    }

    private fun largeText(language: String, first: String, second: String, label: String) =
        tutorial(language, width = 320, height = 640, font = 2f) {
            assertWholeWords("tutorial-step:1")
            submit(first)
            assertWholeWords("tutorial-step:2")
            submit(second)
            assertWholeWords("tutorial-step:3")
            touch("cell:0:0")
            waitUntil("tutorial advances after opening the definition", 5_000) {
                motionTag("tutorial-play").isDisplayed()
            }
            waitForIdle()
            assertWholeWords("tutorial-step:4")
            val play = motionTag("tutorial-play").assertTextContains(label).fetchSemanticsNode()
            assertTrue("Play is clipped: ${play.boundsInWindow} versus ${play.size}",
                play.boundsInWindow.width >= play.size.width - 1 &&
                    play.boundsInWindow.height >= play.size.height - 1)
            assertWholeWords("tutorial-play")
            assertTrue("The $language definition closed during the transition to Play",
                motionTag("definition").isDisplayed())
        }

    private fun ComposeUiTest.assertWholeWords(tag: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        motionTag(tag).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        val text = layout.layoutInput.text.text
        assertFalse("Text overflows: ‘$text’", layout.hasVisualOverflow)
        for (line in 1 until layout.lineCount) {
            val start = layout.getLineStart(line)
            assertTrue("Line $line starts inside a word at character $start: ‘$text’",
                text[start - 1].isWhitespace() || text[start].isWhitespace())
        }
    }

    private fun tutorial(
        language: String = "en", width: Int = 390, height: Int = 844, font: Float = 1f,
        check: ComposeUiTest.() -> Unit,
    ) = f101Window(F101Window(width, height, font, language)) { prefs ->
        assertTrue(prefs.edit().putBoolean("tapMode", true).commit())
        f101App(prefs)
        f101Tap("settings")
        f101Tap("setting:howto")
        check()
    }

    private fun ComposeUiTest.submit(word: String) {
        val letters = (0..2).associateBy {
            motionTag("letter:$it").fetchSemanticsNode().config[SemanticsProperties.Text].single().text
        }
        for (letter in word) touch("letter:${letters.getValue(letter.toString())}")
        touch("submit")
    }

    private fun ComposeUiTest.touch(tag: String) {
        motionTag(tag).performTouchInput { click() }
        waitForIdle()
    }

    private fun ComposeUiTest.awaitCard() {
        waitUntil("definition opens", 5_000) { motionTag("definition").isDisplayed() }
    }

    private enum class Fault { Overlap, Reading, Row, Transition, Exit }

    // Reuse the same UI walk across the five assertions in this Robolectric sandbox.
    private companion object {
        var results: Map<Fault, List<String>>? = null
    }

    @Test fun playNeverOverlapsEitherDefinitionOrTheirCrossing() = verify(Fault.Overlap)
    @Test fun definitionHeadingFirstAndLastLinesAreReadable() = verify(Fault.Reading)
    @Test fun onlyTallWindowsReserveThePlayRow() = verify(Fault.Row)
    @Test fun boardKeepsItsSizeAndCardSurvivesPlayFade() = verify(Fault.Transition)
    @Test fun wholePlayLabelAndTouchExitFitTheWindow() = verify(Fault.Exit)

    private fun verify(fault: Fault) {
        val failures = (results ?: inspectWindows().also { results = it }).getValue(fault)
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    private fun inspectWindows(): Map<Fault, List<String>> {
        val failures = Fault.entries.associateWith { mutableListOf<String>() }
        val windows = listOf(780 to 360, 844 to 390, 640 to 360, 320 to 480, 360 to 480,
            320 to 400, 320 to 360, 360 to 559, 360 to 560)
        for ((w, h) in windows) for (font in listOf(1f, 2f)) for (lang in listOf("en", "ru")) {
            val id = "$lang-${w}x$h-${(100 * font).toInt()}"
            fun record(fault: Fault, detail: String, check: () -> Unit) {
                try {
                    check()
                } catch (e: AssertionError) {
                    failures.getValue(fault) += "$id $detail ${e.message?.lineSequence()?.firstOrNull()}"
                }
            }
            try {
                tutorial(lang, w, h, font) {
                    val screen = motionTag("tutorial-screen").fetchSemanticsNode().boundsInRoot
                    val initial = board(screen)
                    fun step(i: Int) {
                        motionTag("tutorial-step:$i").assertIsDisplayed()
                        val area = board(screen)
                        record(Fault.Transition, "step $i") { assertEquals(initial.size, area.size) }
                        record(Fault.Row, "step $i") {
                            if (h < 560) assertEquals(screen.bottom, area.bottom, 0f)
                            else if (i < 4) assertTrue("missing row", area.bottom < screen.bottom)
                            else assertTrue("Play outside row", area.bottom <=
                                motionTag("tutorial-play").fetchSemanticsNode().boundsInRoot.top)
                        }
                    }
                    step(1)
                    // F47 covers the deferred Russian input failure before step 2.
                    if (id == "ru-320x360-200") return@tutorial
                    val russian = lang == "ru"
                    submit(if (russian) "КОТ" else "CAT")
                    step(2)
                    submit(if (russian) "ТОК" else "ACT")
                    step(3)
                    val column = if (russian) 2 else 1
                    val cells = listOf("0:0", "1:$column", "0:$column")
                    for (cell in cells) {
                        if (cell == "0:0") record(Fault.Transition, "fade") { openThroughFade() }
                        else touch("cell:$cell")
                        awaitCard()
                        waitForIdle()
                        step(4)
                        val play = motionTag("tutorial-play").assertIsDisplayed().assertIsEnabled().fetchSemanticsNode()
                        val card = motionTag("definition").fetchSemanticsNode().boundsInRoot
                        record(Fault.Overlap, cell) {
                            assertFalse("$card overlaps ${play.boundsInRoot}", card.overlaps(play.boundsInRoot))
                        }
                        record(Fault.Reading, cell) {
                            assertReadable(card.intersect(screen), play.boundsInRoot, if (cell == cells.last()) 2 else 1)
                        }
                        if (cell != cells.last()) {
                            motionTag("definition").performSemanticsAction(SemanticsActions.Dismiss) { assertTrue(it()) }
                            waitForIdle()
                        }
                    }
                    record(Fault.Exit, "label") {
                        val play = motionTag("tutorial-play").assertTextContains(if (russian) "Играть" else "Play")
                            .fetchSemanticsNode()
                        assertEquals(play.size.width.toFloat(), play.boundsInWindow.width, 1f)
                        assertEquals(play.size.height.toFloat(), play.boundsInWindow.height, 1f)
                        assertWholeWords("tutorial-play")
                    }
                    record(Fault.Exit, "tap") {
                        touch("tutorial-play")
                        motionTag("tutorial-screen").assertDoesNotExist()
                        motionTag("home-screen").assertIsDisplayed()
                    }
                }
            } catch (e: Throwable) {
                if (e !is AssertionError && e !is Exception) throw e
                failures.values.forEach { it += "$id incomplete walk: ${e.toString().lineSequence().first()}" }
            }
        }
        return failures
    }

    private fun ComposeUiTest.board(screen: Rect): Rect {
        val wheel = motionTag("wheel").fetchSemanticsNode()
        return runOnUiThread {
            generateSequence(wheel.layoutInfo) { it.parentInfo }
                .map { it.coordinates.boundsInRoot() }
                .filter { it.width == screen.width && it.height < screen.height }
                .maxBy { it.height }
        }
    }

    private fun ComposeUiTest.openThroughFade() {
        mainClock.autoAdvance = false
        try {
            motionTag("cell:0:0").performTouchInput { click() }
            waitUntil(timeoutMillis = 5_000) {
                mainClock.advanceTimeByFrame()
                motionTag("tutorial-play").isDisplayed()
            }
            val card = motionTag("definition").fetchSemanticsNode().id
            waitUntil(timeoutMillis = 5_000) {
                assertEquals(card, motionTag("definition").assertIsDisplayed().fetchSemanticsNode().id)
                val play = motionTag("tutorial-play").fetchSemanticsNode()
                val visible = runOnUiThread { play.computeEffectiveAlpha() >= 1f }
                if (!visible) mainClock.advanceTimeByFrame()
                visible
            }
        } finally {
            mainClock.autoAdvance = true
        }
    }

    private fun ComposeUiTest.assertReadable(card: Rect, play: Rect, entries: Int) {
        val scroll = onNode(hasAnyAncestor(hasTestTag("definition")) and
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange), useUnmergedTree = true)
        fun range() = scroll.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        val hidden = mutableListOf<String>()
        fun line(tag: String, last: Boolean = false, whole: Boolean = false) {
            val nodes = onAllNodesWithTag(tag, useUnmergedTree = true).assertCountEquals(entries)
            val node = nodes[if (last) entries - 1 else 0]
            val layouts = mutableListOf<TextLayoutResult>()
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val text = layouts.single()
            assertFalse("$tag overflow", text.hasVisualOverflow)
            val origin = node.fetchSemanticsNode().positionInRoot
            val end = text.lineCount - 1
            for (i in (if (last) end else 0)..(if (last || whole) end else 0)) {
                val bounds = Rect(text.getLineLeft(i), text.getLineTop(i),
                    text.getLineRight(i), text.getLineBottom(i)).translate(origin)
                val name = "$tag line $i"
                if (bounds != bounds.intersect(card)) hidden += "$name outside card"
                if (bounds.overlaps(play)) hidden += "$name under Play"
            }
        }
        assertEquals(0f, range().value(), 0f)
        line("definition-word", whole = true)
        line("definition-text")
        val max = range().maxValue()
        if (max > 0) {
            scroll.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, max) }
            waitForIdle()
            assertEquals(max, range().value(), 1f)
        }
        line("definition-text", last = true)
        assertTrue(hidden.toString(), hidden.isEmpty())
    }
}
