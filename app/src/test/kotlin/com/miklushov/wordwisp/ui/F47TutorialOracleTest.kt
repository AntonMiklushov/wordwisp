package com.miklushov.wordwisp.ui

import android.content.Context
import android.graphics.Insets
import android.view.ViewGroup
import android.view.WindowInsets
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ActivityScenario
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.MainActivity
import com.miklushov.wordwisp.PROGRESS_PREFS
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// Tutorial contract: tutorial-screen contains tutorial-close (click target),
// tutorial-step:1 through :4 (current instruction), and tutorial-play after a definition opens.
// Settings exposes setting:howto.
// Reused components expose wheel, letter:<slot>, cell:<row>:<column> and submit in tap mode.

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
class F47TutorialOracleTest {
    @Test fun shortWindowEntersBothWordsInRussian() = shortWindow("ru", "КОТ", "ТОК")
    @Test fun shortWindowEntersBothWordsInEnglish() = shortWindow("en", "CAT", "ACT")
    private fun shortWindow(lang: String, a: String, b: String) =
        f101Window(F101Window(320, 360, 2f, lang), motionScale = 0f) { settings ->
            check(settings.edit().putBoolean("tapMode", true).commit())
            f101App(settings)
            f101Tap("settings")
            f101Tap("setting:howto")
            val bounds = { listOf("wheel","cell:0:0","tutorial-close").map { tag(it).fetchSemanticsNode().boundsInRoot } }
            val initial = bounds()
            for ((i,word) in listOf(a,b).withIndex()) {
                assertStep(i+1)
                for (letter in word) tap("letter:${letters().indexOf(letter.toString())}")
                tap("submit")
                assertEquals(initial,bounds())
            }
            openSolvedWordDefinition()
            tag("definition").assertIsDisplayed()
            assertEquals(initial,bounds())
            tap("tutorial-close")
            assertHome()
        }

    @Test fun statsHeadingDoesNotSplitWords() {
        for ((lang,label) in listOf("ru" to "Бесконечные уровни", "en" to "Endless levels")) {
            f101Window(F101Window(320,640,2f,lang)) { settings ->
                f101App(settings)
                f101Tap("stats")
                waitUntilAtLeastOneExists(hasTestTag("stats-empty:endless"), 5000)
                val node = onNodeWithText(label, useUnmergedTree = true)
                node.performScrollTo().assertIsDisplayed()
                val result = mutableListOf<TextLayoutResult>()
                node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(result) }
                val layout = result.single()
                assertFalse(label,layout.hasVisualOverflow)
                for (i in 1 until layout.lineCount) {
                    val at = layout.getLineStart(i)
                    assertTrue("$label split at $at",label[at-1].isWhitespace() || label[at].isWhitespace())
                }
            }
        }
    }

    @Test fun transparentPlayCannotExitTutorial() = withFreshTutorial {
        drag("CAT")
        drag("ACT")
        mainClock.autoAdvance = false
        try {
            tap("cell:0:0")
            waitUntil(timeoutMillis = 5000L) {
                mainClock.advanceTimeByFrame()
                exists("tutorial-play") || exists("tutorial-step:4")
            }
            if (exists("tutorial-play")) {
                val play = tag("tutorial-play").fetchSemanticsNode()
                val alpha = runOnUiThread { play.computeEffectiveAlpha() }
                println("Play first alpha $alpha")
                if (alpha == 0f) {
                    tag("tutorial-play").performTouchInput { click() }
                    mainClock.advanceTimeBy(1500)
                    assertTrue("Transparent Play exited the tutorial", exists("tutorial-screen"))
                }
            }
        } finally { mainClock.autoAdvance = true }
    }

    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)

    @Test fun freshEnglishClosePersistsAcrossRecreationAndRelaunch() =
        closeAndRelaunch("en", "ACT", "Close")

    @Test fun freshRussianClosePersistsAcrossRecreationAndRelaunch() =
        closeAndRelaunch("ru", "КОТ", "Закрыть")

    private fun closeAndRelaunch(language: String, wheel: String, label: String) = runEmptyComposeUiTest {
        prepareInstall()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openFreshTutorial(language)
            assertEquals("Wheel alphabet for $language", wheel.map(Char::toString).sorted(), letters().sorted())
            tag("tutorial-close").assertIsDisplayed().assertHasClickAction().assertContentDescriptionEquals(label)
            tap("tutorial-close")
            assertHome()
            assertTrue("X must persist tutorial-done", prefs.getBoolean("tutorial-done", false))
            scenario.recreate()
            assertHome()
        }
        ActivityScenario.launch(MainActivity::class.java).use { assertHome() }
    }

    @Test fun draggingBothEnglishAnswersFillsTheCrosswordAndPlayPersists() = withFreshTutorial {
        assertStep(1)
        drag("CAT")
        assertStep(2)
        assertCells("CAT", downColumn = 1)
        drag("ACT")
        assertStep(3)
        assertCells("CAT", downColumn = 1, tail = "CT")
        openSolvedWordDefinition()
        tag("tutorial-play").assertIsDisplayed().assertHasClickAction()
        tap("tutorial-play")
        assertHome()
        assertTrue("Play must persist tutorial-done", prefs.getBoolean("tutorial-done", false))
    }

    @Test fun russianBonusAndInvalidTracesLeaveTheCurrentStepAndGridAlone() = withFreshTutorial("ru") {
        // КТО is a listed bonus in the shipped Russian dictionary. ТКО is absent.
        for (word in listOf("КТО", "ТКО")) {
            drag(word)
            assertStep(1)
            assertCells("", downColumn = 2)
        }
        drag("КОТ")
        assertStep(2)
        assertCells("КОТ", downColumn = 2)
        drag("КТО")
        assertStep(2)
        assertCells("КОТ", downColumn = 2)
        drag("ТОК")
        assertStep(3)
        assertCells("КОТ", downColumn = 2, tail = "ОК")
        openSolvedWordDefinition()
    }

    @Test fun existingLanguageOpensHomeAndSettingsCanOpenTutorial() = runEmptyComposeUiTest {
        prepareInstall("en")
        ActivityScenario.launch(MainActivity::class.java).use {
            assertHome()
            tag("settings").performScrollTo()
            tap("settings")
            assertTrue("Settings is missing the How to play entry (setting:howto)", exists("setting:howto"))
            onNodeWithTag("setting:howto").assertTextContains("How to play")
            tag("setting:howto").performScrollTo()
            tap("setting:howto")
            tag("tutorial-screen").assertIsDisplayed()
            assertStep(1)
        }
    }

    @Test fun tapModeLetsPlayersSubmitTutorialWordsByTouch() = withFreshTutorial(tapMode = true) {
        assertTrue("Tap mode instructions must mention tapping", stepText(1).contains(Regex("\\btap\\b", RegexOption.IGNORE_CASE)))
        for ((index, word) in listOf("CAT", "ACT").withIndex()) {
            for (letter in word) tap("letter:${letters().indexOf(letter.toString())}")
            onNodeWithTag("submit").assertTextEquals(word)
            tap("submit")
            assertStep(index + 2)
        }
        openSolvedWordDefinition()
    }

    @Test fun playIsWithinTheBottom45PercentAt390x844() = checkPlayPosition(390, 844, 24)

    @Test
    @Config(qualifiers = "en-rUS-w360dp-h640dp-port-notnight-mdpi")
    fun playIsWithinTheBottom45PercentAt360x640() = checkPlayPosition(360, 640, 48)

    private fun checkPlayPosition(width: Int, height: Int, nav: Int) = withFreshTutorial { scenario ->
        scenario.onActivity { host ->
            val decor = host.window.decorView
            assertEquals("Window width at mdpi", width, decor.width)
            assertEquals("Window height at mdpi", height, decor.height)
            host.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
                .dispatchApplyWindowInsets(WindowInsets.Builder()
                    .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, nav))
                    .setVisible(WindowInsets.Type.navigationBars(), true)
                    .build())
        }
        drag("CAT")
        drag("ACT")
        openSolvedWordDefinition()
        val play = tag("tutorial-play").assertIsDisplayed().fetchSemanticsNode()
        val y = play.positionInWindow.y
        val safeBottom = height - nav
        assertTrue("Play bounds $y..${y + play.size.height} must fit in ${safeBottom * .55f}..$safeBottom",
            y >= safeBottom * .55f && y + play.size.height <= safeBottom + 1)
    }

    @Test fun ghostFingerLeavesNoPendingFramesOrRecompositionsAfterEightSeconds() = runEmptyComposeUiTest {
        prepareInstall()
        ActivityScenario.launch(MainActivity::class.java).use {
            mainClock.autoAdvance = false
            try {
                openFreshTutorial("en")
                mainClock.advanceTimeBy(8_000)
                runOnUiThread { mainClock.scheduler.runCurrent() }
                assertStep(1)
                val recomposers = Recomposer.runningRecomposers.value
                assertTrue("Expected an active Compose recomposer", recomposers.isNotEmpty())
                val initial = recomposers.sumOf { it.changeCount }
                var pending = 0
                repeat(63) {
                    if (recomposers.any { it.hasPendingWork }) pending++
                    mainClock.advanceTimeByFrame()
                    runOnUiThread { mainClock.scheduler.runCurrent() }
                }
                assertEquals("Pending samples after 8 s without input", 0, pending)
                assertEquals("Recompositions after 8 s without input", 0L, recomposers.sumOf { it.changeCount } - initial)
            } finally {
                mainClock.autoAdvance = true
            }
        }
    }

    @Test
    @Config(qualifiers = "en-rUS-w320dp-h640dp-port-notnight-mdpi")
    fun englishTutorialTextFitsAt320dpAnd200PercentFont() = checkLargeText("en", "CAT", "ACT", "Play")

    @Test
    @Config(qualifiers = "ru-rRU-w320dp-h640dp-port-notnight-mdpi")
    fun russianTutorialTextFitsAt320dpAnd200PercentFont() = checkLargeText("ru", "КОТ", "ТОК", "Играть")

    private fun checkLargeText(language: String, first: String, second: String, play: String) {
        val original = RuntimeEnvironment.getFontScale()
        RuntimeEnvironment.setFontScale(2f)
        try {
            withFreshTutorial(language) { scenario ->
                scenario.onActivity {
                    assertEquals(320, it.window.decorView.width)
                    assertEquals(2f, it.resources.configuration.fontScale, .001f)
                }
                assertTutorialTextFits(1)
                drag(first)
                assertTutorialTextFits(2)
                drag(second)
                assertTutorialTextFits(3)
                openSolvedWordDefinition()
                if (tag("definition").isDisplayed()) tap("definition")
                assertTutorialTextFits(4)
                onNodeWithTag("tutorial-play").assertTextContains(play)
            }
        } finally {
            RuntimeEnvironment.setFontScale(original)
        }
    }

    private fun ComposeUiTest.assertTutorialTextFits(step: Int) {
        assertStep(step)
        val tutorial = hasAnyAncestor(hasTestTag("tutorial-screen")) and
            SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)
        val nodes = onAllNodes(tutorial, useUnmergedTree = true)
        val checked = mutableListOf<String>()
        for ((index, node) in nodes.fetchSemanticsNodes().withIndex()) {
            val layouts = mutableListOf<TextLayoutResult>()
            nodes[index].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            for (layout in layouts) {
                val text = layout.layoutInput.text.text
                if (text.isBlank()) continue
                checked += text
                val lineWidth = (0 until layout.lineCount).maxOf { layout.getLineRight(it) - layout.getLineLeft(it) }
                assertFalse("Step $step overflows or ellipsizes '$text'", layout.hasVisualOverflow ||
                    lineWidth > layout.size.width + 1 || (0 until layout.lineCount).any(layout::isLineEllipsized))
                val fits: (androidx.compose.ui.semantics.SemanticsNode) -> Boolean = {
                    it.boundsInWindow.width + 1 >= it.size.width && it.boundsInWindow.height + 1 >= it.size.height
                }
                if (!fits(node)) {
                    if (generateSequence(node.parent) { it.parent }.any {
                            it.config.getOrNull(SemanticsActions.ScrollBy) != null
                        }) {
                        nodes[index].performScrollTo()
                    }
                    assertTrue("Step $step clips '$text' at the window or parent edge", fits(nodes[index].fetchSemanticsNode()))
                }
            }
        }
        assertTrue("No measured layout for step $step instruction", stepText(step) in checked)
    }

    private fun withFreshTutorial(
        language: String = "en",
        tapMode: Boolean = false,
        test: ComposeUiTest.(ActivityScenario<MainActivity>) -> Unit,
    ) = runEmptyComposeUiTest {
        prepareInstall(tapMode = tapMode)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openFreshTutorial(language)
            test(scenario)
        }
    }

    private fun prepareInstall(language: String? = null, tapMode: Boolean = false) {
        check(app.getSharedPreferences("wordwisp-bloom", Context.MODE_PRIVATE).edit().clear().commit())
        check(prefs.edit().clear().putBoolean("yo", false).putBoolean("sound", false).putBoolean("haptics", false)
            .putBoolean("tapMode", tapMode).putString(LANGUAGE_KEY, language).commit())
    }

    private fun ComposeUiTest.openFreshTutorial(language: String) {
        tag("lang:$language").assertIsDisplayed().assertHasClickAction()
        tag("home-screen").assertDoesNotExist()
        tag("lang:$language").performClick()
        waitUntil(timeoutMillis = 10_000) {
            if (!mainClock.autoAdvance) mainClock.advanceTimeByFrame()
            exists("tutorial-screen") || exists("home-screen")
        }
        assertEquals("Language choice persisted", language, prefs.getString(LANGUAGE_KEY, null))
        assertTrue("Choosing $language on a fresh install must open tutorial-screen before Home (Home=${exists("home-screen")})",
            exists("tutorial-screen"))
        tag("home-screen").assertDoesNotExist()
    }

    private fun ComposeUiTest.assertHome() {
        waitUntil(timeoutMillis = 10_000) { exists("home-screen") || exists("tutorial-screen") }
        tag("home-screen").assertIsDisplayed()
        tag("tutorial-screen").assertDoesNotExist()
    }

    private fun ComposeUiTest.assertStep(step: Int) {
        tag("tutorial-step:$step").assertIsDisplayed()
        assertTrue("Step $step must show an instruction", stepText(step).isNotBlank())
        for (other in (1..4).filter { it != step }) tag("tutorial-step:$other").assertDoesNotExist()
        if (step == 4) tag("tutorial-play").assertIsDisplayed()
        else tag("tutorial-play").assertDoesNotExist()
    }

    private fun ComposeUiTest.openSolvedWordDefinition() {
        assertStep(3)
        tap("cell:0:0")
        waitUntil("solved-word tap reaches the final step", 5_000) { tag("tutorial-step:4").isDisplayed() }
        assertStep(4)
    }

    private fun ComposeUiTest.stepText(step: Int): String {
        val tag = hasTestTag("tutorial-step:$step")
        return onAllNodes((tag or hasAnyAncestor(tag)) and
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
            .fetchSemanticsNodes().flatMap { it.config[SemanticsProperties.Text] }.joinToString(" ") { it.text }
    }

    private fun ComposeUiTest.assertCells(across: String, downColumn: Int, tail: String = "") {
        for (column in 0..2) assertEquals("Grid row 0 column $column", across.getOrNull(column)?.toString().orEmpty(),
            text("cell:0:$column"))
        for (row in 1..2) assertEquals("Grid row $row column $downColumn", tail.getOrNull(row - 1)?.toString().orEmpty(),
            text("cell:$row:$downColumn"))
    }

    private fun ComposeUiTest.letters() = (0..2).map { text("letter:$it") }.also {
        tag("letter:3").assertDoesNotExist()
    }

    // Same center-to-letter touch path as LanguageTest.drag, including intermediate samples.
    private fun ComposeUiTest.drag(word: String) {
        val wheel = tag("wheel")
        val origin = wheel.fetchSemanticsNode().boundsInRoot.topLeft
        val letters = letters()
        val centers = word.map { letter ->
            val slot = letters.indexOf(letter.toString())
            assertTrue("Cannot trace '$word' on $letters", slot >= 0)
            tag("letter:$slot").fetchSemanticsNode().boundsInRoot.center - origin
        }
        wheel.performTouchInput {
            down(centers.first())
            for ((from, to) in centers.zipWithNext()) {
                for (i in 1..4) moveTo(lerp(from, center, i / 4f))
                for (i in 1..4) moveTo(lerp(center, to, i / 4f))
            }
            up()
        }
        waitForIdle()
    }

    private fun ComposeUiTest.tap(name: String) {
        tag(name).performTouchInput { click() }
        waitForIdle()
    }

    private fun ComposeUiTest.exists(name: String) =
        onAllNodes(hasTestTag(name), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.text(name: String) =
        tag(name).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("") { it.text }
}
