package com.miklushov.wordwisp.ui

import android.content.res.Configuration
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextLayoutResult
import com.miklushov.wordwisp.R
import java.util.Locale
import android.content.res.Resources
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalResources
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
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
class F206TutorialOracleTest {
    @Test fun f45LongerNameMustNotMakeLandscapeModeTilesTaller() =
        f101Window(F101Window(780, 360, 2f, "en")) { prefs ->
            val host = requireNotNull(activity)
            val engine = host.assets.readEngine("en")
            val store = ProgressStore(prefs)
            val current = host.resources
            // Compare the same Home with only the mode name changed.
            val old = object : Resources(current.assets, current.displayMetrics, current.configuration) {
                override fun getString(id: Int) = if (id == R.string.endless) "Endless" else current.getString(id)
            }
            val resources = mutableStateOf<Resources>(old)
            val slider = Animatable(1f)
            setContent {
                CompositionLocalProvider(LocalResources provides resources.value) {
                    HomeScreen(engine, store, launchDate.plusDays(5), rememberPalette(),
                        { false }, Tier.MEDIUM, slider, {}, {})
                }
            }
            fun height() = tag("mode:endless").fetchSemanticsNode().size.height
            onNodeWithText("Endless", useUnmergedTree = true).assertExists()
            val before = height()
            runOnIdle { resources.value = current }
            onNodeWithText("Endless levels", useUnmergedTree = true).assertExists()
            val after = height()
            assertTrue("Mode row grew from $before to $after", after <= before)
        }

    private data class Copy(
        val language: String, val words: List<String>, val downColumn: Int,
        val prompt: String, val done: String, val endless: String,
    )

    private val en = Copy("en", listOf("cat", "act"), 1,
        "Tap a word in the grid to see what it means.", "That’s it! Extra words count as bonus.", "Endless levels")
    private val ru = Copy("ru", listOf("кот", "ток"), 2,
        "Нажмите на слово в сетке, чтобы узнать его значение.", "Готово! Другие слова идут в бонус.", "Бесконечные уровни")

    @Test fun englishDragNeedsADefinition() = tutorial(en, tapMode = false)
    @Test fun englishTapNeedsADefinition() = tutorial(en, tapMode = true)
    @Test fun russianDragNeedsADefinition() = tutorial(ru, tapMode = false)
    @Test fun russianTapNeedsADefinition() = tutorial(ru, tapMode = true)

    @Test fun englishEndlessLevelsFitsHomeAtLargeFont() = homeLabel(en)
    @Test fun russianEndlessLevelsFitsHomeAtLargeFont() = homeLabel(ru)

    private fun tutorial(copy: Copy, tapMode: Boolean) {
        val failures = mutableListOf<String>()
        val cells = listOf("cell:0:0", "cell:1:${copy.downColumn}")
        for ((word, cell) in copy.words.zip(cells)) {
            f101Window(F101Window(390, 844, 1f, copy.language)) { prefs ->
                check(prefs.edit().putBoolean("tapMode", tapMode).commit())
                f101App(prefs)
                f101Tap("settings")
                f101Tap("setting:howto")
                tag("tutorial-screen").assertIsDisplayed()

                val prompt = onNodeWithText(copy.prompt, useUnmergedTree = true)
                val done = onNodeWithText(copy.done, useUnmergedTree = true)
                val play = tag("tutorial-play")
                for ((index, answer) in copy.words.withIndex()) {
                    if (play.isDisplayed() || done.isDisplayed()) failures += "$word: completion appeared before finding both words"
                    if (prompt.isDisplayed()) failures += "$word: definition instruction appeared before finding both words"
                    submit(answer.uppercase(), tapMode)
                    val solvedCell = tag(cells[index])
                    solvedCell.assertTextEquals(answer.uppercase()[if (index == 0) 0 else 1].toString())
                }
                if (!prompt.isDisplayed()) failures += "$word: missing instruction ‘${copy.prompt}’ after both words"
                val playBeforeTap = play.isDisplayed()
                val doneBeforeTap = done.isDisplayed()
                if (playBeforeTap) failures += "$word: Play appeared before a solved-word tap"
                if (doneBeforeTap) failures += "$word: completion text appeared before a solved-word tap"
                if (tag("definition").isDisplayed()) failures += "$word: a card opened without a solved-word tap"

                tag(cell).performTouchInput { click() }
                var advancedBeforeCard = false
                try {
                    waitUntil("$word definition card opens", 2_000) {
                        val advanced = (!playBeforeTap && play.isDisplayed()) || (!doneBeforeTap && done.isDisplayed())
                        val cardVisible = tag("definition").isDisplayed()
                        if (advanced && !cardVisible) advancedBeforeCard = true
                        cardVisible
                    }
                } catch (_: ComposeTimeoutException) {
                    failures += "$word: tapping the solved word opened no definition card"
                }
                if (advancedBeforeCard) failures += "$word: tutorial advanced before the definition card opened"
                waitForIdle()
                if (tag("definition").isDisplayed()) {
                    val headings = tagTexts("definition-word")
                    val descriptions = tagTexts("definition-text")
                    val entry = headings.indexOfFirst { it.equals(word, ignoreCase = true) ||
                        it.startsWith("$word → ", ignoreCase = true) }
                    val description = descriptions.getOrNull(entry)
                    val noDefinition = requireNotNull(activity).let { host ->
                        val config = Configuration(host.resources.configuration).apply {
                            setLocale(Locale.forLanguageTag(copy.language))
                        }
                        host.createConfigurationContext(config).getString(R.string.no_definition)
                    }
                    if (description.isNullOrBlank() || description == noDefinition) {
                        failures += "$word: no definition in card with headings $headings and text $descriptions"
                    }
                }

                if (prompt.isDisplayed()) failures += "$word: definition instruction stayed after opening the card"
                if (!done.isDisplayed()) failures += "$word: missing final text ‘${copy.done}’ after opening the card"
                if (!play.isDisplayed()) failures += "$word: Play missing after opening the card"
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    private fun homeLabel(copy: Copy) {
        val failures = mutableListOf<String>()
        for (width in listOf(320, 360)) f101Window(F101Window(width, width * 2, 2f, copy.language)) { prefs ->
            val host = requireNotNull(activity)
            val config = Configuration(host.resources.configuration).apply { setLocale(Locale.forLanguageTag(copy.language)) }
            val label = host.createConfigurationContext(config).getString(R.string.endless)
            if (label != copy.endless) failures += "${width}dp: expected ‘${copy.endless}’, was ‘$label’"

            f101App(prefs)
            val tile = hasTestTag("mode:endless")
            val node = onNode(hasAnyAncestor(tile) and hasText(label), useUnmergedTree = true)
            tag("mode:endless").performScrollTo()
            node.assertIsDisplayed()
            val layouts = mutableListOf<TextLayoutResult>()
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            // Check line boundaries as in F190ChaosWrapTest.
            val midWord = (1 until layout.lineCount).any { line ->
                val at = layout.getLineStart(line)
                !label[at - 1].isWhitespace() && !label[at].isWhitespace()
            }
            if (midWord || layout.hasVisualOverflow) {
                val lines = (0 until layout.lineCount).map { line ->
                    label.substring(layout.getLineStart(line), layout.getLineEnd(line, visibleEnd = true))
                }
                failures += "${width}dp at 2.0: ‘$label’ split or clipped into $lines"
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    private fun ComposeUiTest.submit(word: String, tapMode: Boolean) {
        val letters = (0..2).associateBy { tag("letter:$it").fetchSemanticsNode().config[SemanticsProperties.Text].single().text }
        val nodes = word.map { tag("letter:${letters.getValue(it.toString())}") }
        if (tapMode) {
            nodes.forEach { it.performTouchInput { click() } }
            tag("submit").performTouchInput { click() }
        } else {
            val wheel = tag("wheel")
            val origin = wheel.fetchSemanticsNode().boundsInRoot.topLeft
            val centers = nodes.map { it.fetchSemanticsNode().boundsInRoot.center - origin }
            wheel.performTouchInput {
                down(centers.first())
                for ((from, to) in centers.zipWithNext()) {
                    for (i in 1..4) moveTo(lerp(from, center, i / 4f))
                    for (i in 1..4) moveTo(lerp(center, to, i / 4f))
                }
                up()
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.tagTexts(name: String) =
        onAllNodesWithTag(name, useUnmergedTree = true).fetchSemanticsNodes()
            .map { it.config[SemanticsProperties.Text].single().text }

    private fun ComposeUiTest.tag(name: String) = onNodeWithTag(name, useUnmergedTree = true)
}
