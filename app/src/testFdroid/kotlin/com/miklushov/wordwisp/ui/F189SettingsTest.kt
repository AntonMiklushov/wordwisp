package com.miklushov.wordwisp.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F189SettingsTest {
    @Test fun narrowEnglish() = layout("en", 320, 2f)
    @Test fun narrowRussian() = layout("ru", 320, 2f)
    @Test fun wideEnglish() = layout("en", 411, 1f)
    @Test fun wideRussian() = layout("ru", 411, 1f)
    @Test fun mediumEnglish() = layout("en", 360, 1.5f)
    @Test fun mediumRussian() = layout("ru", 360, 1.5f)

    private fun layout(language: String, width: Int, scale: Float) =
        f101Window(F101Window(width, 800, scale, language), motionScale = 0f) { prefs ->
            check(prefs.edit().putBoolean("tutorial-done", true).commit())
            val engine = requireNotNull(activity).assets.readEngine(language)
            setContent { App(engine, prefs, { launchDate }) }
            waitUntil("Home", 10_000) { motionTagExists("settings") }
            f101Tap("settings")
            val strings = if (language == "en") listOf("Chaotic mode",
                "Word filtering is greatly relaxed: swear words and insults may appear.", "Turn on", "Cancel")
            else listOf("Хаотический режим",
                "Смысловая фильтрация сильно ослаблена: могут попадаться ругательства и оскорбления.", "Включить", "Отмена")
            fun checkLabel(tag: String, text: String) {
                val layouts = mutableListOf<TextLayoutResult>()
                onNode(hasText(text) and (hasTestTag(tag) or hasAnyAncestor(hasTestTag(tag))), useUnmergedTree = true)
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                val result = layouts.single()
                val lines = (0 until result.lineCount).map { line ->
                    text.substring(result.getLineStart(line), result.getLineEnd(line, visibleEnd = true))
                }
                assertEquals("$language ${width}dp/${scale}x: $tag broke or clipped a word", text, lines.joinToString(" "))
            }
            motionTag("setting:chaos").performScrollTo()
            checkLabel("setting:chaos", strings[0])
            f101Tap("setting:chaos")
            checkLabel("chaos-confirm", strings[1])
            checkLabel("chaos-on", strings[2])
            checkLabel("chaos-cancel", strings[3])
        }

    @Test fun onlyConfirmationPlaysTheTurnOnCue() = f101Window { _ ->
        val settings = mutableStateOf(GameSettings())
        val feedback = mutableListOf<Pair<Beat, Int>>()
        setContent {
            CompositionLocalProvider(LocalFeedback provides { beat, index -> feedback += beat to index }) {
                SettingsScreen(settings.value, "en", rememberPalette(), {}, { settings.value = it }, {}, {})
            }
        }
        f101Tap("setting:chaos")
        runOnIdle { assertEquals(listOf(Beat.Back to 0), feedback.toList()); feedback.clear() }
        f101Tap("chaos-cancel")
        runOnIdle { assertEquals(listOf(Beat.Back to 0), feedback.toList()); feedback.clear() }
        f101Tap("setting:chaos")
        runOnIdle { feedback.clear() }
        f101Tap("chaos-on")
        runOnIdle {
            assertTrue(settings.value.chaos)
            assertEquals(listOf(Beat.Back to 3), feedback.toList())
        }
    }
}
