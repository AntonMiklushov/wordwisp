@file:Suppress("INVISIBLE_REFERENCE", "INVISIBLE_MEMBER")

package com.miklushov.wordwisp.ui

import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.LayoutNode
import androidx.compose.ui.node.SemanticsModifierNode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.text.TextLayoutResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F147EditorPlaceholderOracleTest {
    @Test fun englishAt320DpAnd200Percent() = checkPlaceholder("en")
    @Test fun russianAt320DpAnd200Percent() = checkPlaceholder("ru")

    private fun checkPlaceholder(language: String) = f101Window(F101Window(320, 640, 2f, language)) { prefs ->
        f101App(prefs)
        f101Tap(f101Route("mode:custom"))
        waitUntilAtLeastOneExists(hasTestTag("code-input"), 10_000, useUnmergedTree = true)
        val field = motionTag("code-input").assertIsDisplayed().fetchSemanticsNode()
        assertEquals("", field.config[SemanticsProperties.EditableText].text)
        val label = if (language == "en") "Share code" else "Код сетки"
        val layouts = runOnIdle { textLayouts(field.layoutInfo as LayoutNode) }
        val placeholder = layouts.single { it.layoutInput.text.text == label }
        val visibleLines = (0 until placeholder.lineCount).map { line ->
            label.substring(placeholder.getLineStart(line), placeholder.getLineEnd(line, visibleEnd = true)).trim()
        }
        assertFalse("Placeholder '$label' overflows its layout at 320 dp and 200% font scale: $visibleLines",
            placeholder.hasVisualOverflow)
        assertEquals("Placeholder must show whole words", label, visibleLines.joinToString(" "))
        assertTrue("Placeholder drawing must stay inside the field",
            placeholder.size.width <= field.boundsInRoot.width && placeholder.size.height <= field.boundsInRoot.height)
    }

    // Read actual text layout even when a decorative placeholder clears its accessibility semantics.
    private fun textLayouts(layout: LayoutNode): List<TextLayoutResult> = buildList {
        fun visit(node: androidx.compose.ui.Modifier.Node) {
            if (node is SemanticsModifierNode) {
                val configuration = SemanticsConfiguration().apply { with(node) { applySemantics() } }
                configuration.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(this@buildList)
            }
            if (node is DelegatingNode) node.forEachImmediateDelegate(::visit)
        }
        generateSequence(layout.nodes.head) { it.child }.forEach(::visit)
        layout.children.forEach { addAll(textLayouts(it)) }
    }
}
