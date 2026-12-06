package com.miklushov.wordwisp.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import com.miklushov.wordwisp.R
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F167NoticesRenderOracleTest {
    @Test fun pageRendersEveryNoticeInOrder() = assertF167NoticesRender()
    // The 320 dp GPL URL wrap is older than this work and out of scope (Director ruling 2026-12-06).
}

private data class NoticeItem(val text: String, val heading: Boolean = false)

private fun expectedNotices(): List<NoticeItem> = buildList {
    val paragraph = mutableListOf<String>()
    fun flush() {
        if (paragraph.isNotEmpty()) add(NoticeItem(paragraph.joinToString("\n")))
        paragraph.clear()
    }
    for (raw in File("src/main/assets/NOTICES.txt").readLines()) {
        val line = raw.trim()
        when {
            line.isEmpty() -> flush()
            line.all { it == '-' } -> Unit
            line.startsWith("# ") -> {
                flush()
                add(NoticeItem(line.removePrefix("# "), heading = true))
            }
            else -> paragraph.add(line)
        }
    }
    flush()
}

@OptIn(ExperimentalTestApi::class)
internal fun assertF167NoticesRender() = f101Window(F101Window(360, 640, 1f, "en")) { prefs ->
    val intro = requireNotNull(activity).getString(R.string.notices_intro)
    val expected = listOf(NoticeItem(intro)) + expectedNotices()
    f101App(prefs)
    f101Tap("settings")
    f101Tap("licences")

    val onPage = hasAnyAncestor(hasTestTag("notices"))
    waitUntilAtLeastOneExists(onPage and hasText(intro, substring = true), 5_000, useUnmergedTree = true)
    val scrollable = onPage and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
    val scroller = onNode(scrollable, useUnmergedTree = true)
    val labels = onAllNodes(hasAnyAncestor(scrollable) and
        SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
    val seen = mutableSetOf<Int>()
    var seenCount = 0

    for (step in 0 until 500) {
        val viewport = scroller.fetchSemanticsNode()
        val newItems = labels.fetchSemanticsNodes()
            .filter { it.boundsInRoot.width > 0 && it.boundsInRoot.height > 0 }
            .sortedBy { it.positionInRoot.y }
            .filter { seen.add(it.id) }
            .map { node ->
                NoticeItem(node.config[SemanticsProperties.Text].single().text,
                    node.config.getOrNull(SemanticsProperties.Heading) != null)
            }
        for (item in newItems) {
            val index = seenCount++
            assertEquals("Rendered item ${index + 1}", expected.getOrNull(index), item)
        }

        val axis = viewport.config[SemanticsProperties.VerticalScrollAxisRange]
        if (runOnIdle { axis.value() >= axis.maxValue() }) {
            assertEquals("Rendered item count", expected.size, seenCount)
            println("${seenCount - 1} notice items, including ${expected.count { it.heading }} headings, match the asset")
            return@f101Window
        }
        scroller.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, viewport.size.height * .65f) }
        waitForIdle()
    }
    error("The licence page did not reach the end")
}


class F167NoticesProseOracleTest {
    @Test fun flowingProseDoesNotForceIntraParagraphLineBreaks() {
        val proseBoundaries = listOf(
            "threatened constantly by software patents." to "States should not allow patents",
            "from one or more of its conditions." to "Additional permissions that are applicable",
            "if necessary." to "For more information on this",
            "and follow the GNU GPL, see" to "<https://www.gnu.org/licenses/>.",
            "But first, please read" to "<https://www.gnu.org/licenses/why-not-lgpl.html>.",
            "without any additional terms or conditions." to "Notwithstanding the above"
        )
        val lines = File("src/main/assets/NOTICES.txt").readLines().map(String::trim)
        val forced = lines.zipWithNext().mapIndexedNotNull { index, (before, after) ->
            proseBoundaries.firstOrNull { (end, start) -> before.endsWith(end) && after.startsWith(start) }
                ?.let { (end, start) -> "${index + 1}–${index + 2}: $end | $start" }
        }
        assertTrue("Forced prose breaks in NOTICES.txt: ${forced.joinToString("; ")}", forced.isEmpty())
    }
}
