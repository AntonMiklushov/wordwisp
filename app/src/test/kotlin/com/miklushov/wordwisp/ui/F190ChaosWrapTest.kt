package com.miklushov.wordwisp.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** No Settings or chaos-confirmation label breaks inside a word or overflows. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F190ChaosWrapTest {
    @Test fun en320x1() = wraps("en", 320, 1f)
    @Test fun en320x2() = wraps("en", 320, 2f)
    @Test fun en411x2() = wraps("en", 411, 2f)
    @Test fun ru320x1() = wraps("ru", 320, 1f)
    @Test fun ru320x15() = wraps("ru", 320, 1.5f)
    @Test fun ru320x2() = wraps("ru", 320, 2f)
    @Test fun ru360x13() = wraps("ru", 360, 1.3f)
    @Test fun ru360x2() = wraps("ru", 360, 2f)
    @Test fun ru411x15() = wraps("ru", 411, 1.5f)
    @Test fun ru411x2() = wraps("ru", 411, 2f)

    private fun wraps(language: String, width: Int, scale: Float) =
        f101Window(F101Window(width, 720, scale, language)) { prefs ->
            check(prefs.edit().putBoolean("tutorial-done", true).commit())
            val engine = requireNotNull(activity).assets.readEngine(language)
            setContent { App(engine, prefs, { launchDate }) }
            waitUntil("Home", 10_000) { motionTagExists("home-screen") }
            f101Tap("settings")
            val settings = broken("settings-screen")
            motionTag("setting:chaos").performScrollTo()
            f101Tap("setting:chaos")
            waitUntil("confirm", 10_000) { motionTagExists("chaos-confirm") }
            assertEquals("$language ${width}dp ${scale}x", emptyList<String>(), settings + broken("chaos-confirm"))
        }

    private fun ComposeUiTest.broken(root: String): List<String> {
        val nodes = onAllNodes(hasAnyAncestor(hasTestTag(root)) and
            SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
        val count = nodes.fetchSemanticsNodes().size
        check(count > 0) { "no text under $root" }
        return (0 until count).mapNotNull { i ->
            val node = nodes[i].fetchSemanticsNode()
            val layouts = mutableListOf<TextLayoutResult>()
            runOnUiThread { node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts) }
            val layout = layouts.single()
            val text = node.config[SemanticsProperties.Text].joinToString("") { it.text }
            val midWord = (1 until layout.lineCount).any { line ->
                val at = layout.getLineStart(line)
                !text[at - 1].isWhitespace() && !text[at].isWhitespace() && text[at - 1] != '-'
            }
            val lines = (0 until layout.lineCount).map { text.substring(layout.getLineStart(it), layout.getLineEnd(it)) }
            "$root \"$text\" -> $lines overflow=${layout.hasVisualOverflow}".takeIf { midWord || layout.didOverflowWidth }
        }
    }
}
