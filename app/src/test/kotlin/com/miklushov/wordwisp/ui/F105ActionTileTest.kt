package com.miklushov.wordwisp.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextLayoutResult
import com.miklushov.wordwisp.engine.Tier
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F105ActionTileTest {
    @Test fun shortSplitScreenMenuKeepsWholeLabelsOnOneLine() {
        val failures = mutableListOf<String>()
        for (language in listOf("en", "ru")) f101Window(F101Window(320, 300, 2f, language)) { prefs ->
            f101App(prefs)
            f101OpenEndless(Tier.MEDIUM)
            waitUntilAtLeastOneExists(hasTestTag("game-menu"), 5_000)
            f101Tap("game-menu")
            for (tag in listOf("menu-home", "menu-restart", "menu-continue")) {
                val node = motionTag(tag)
                val layouts = mutableListOf<TextLayoutResult>()
                node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                val layout = layouts.single()
                val text = layout.layoutInput.text.text
                if (layout.lineCount != 1 || layout.hasVisualOverflow) {
                    val lines = (0 until layout.lineCount).map { line ->
                        text.substring(layout.getLineStart(line), layout.getLineEnd(line))
                    }
                    failures += "$language $tag split or clipped into $lines"
                }
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
