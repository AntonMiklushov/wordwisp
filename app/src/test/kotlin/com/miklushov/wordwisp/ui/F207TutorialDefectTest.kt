package com.miklushov.wordwisp.ui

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
}
