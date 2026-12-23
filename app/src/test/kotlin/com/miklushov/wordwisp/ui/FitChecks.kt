package com.miklushov.wordwisp.ui

import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.*
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextLayoutResult
import org.junit.Assert.*
import kotlin.concurrent.thread

// Compose test loops run on the test thread and ignore interrupts, so a stuck case can only end with its JVM.
internal fun <T> watchdog(id: String, seconds: Long = 120, body: () -> T): T {
    val stuck = Thread.currentThread()
    val timer = thread(isDaemon = true) {
        try { Thread.sleep(seconds * 1000) } catch (_: InterruptedException) { return@thread }
        System.err.println("TIMEOUT $id after ${seconds}s\n" + stuck.stackTrace.joinToString("\n"))
        Runtime.getRuntime().halt(70)
    }
    return try { body() } finally { timer.interrupt() }
}

// D3: one dot per page up to 7; above that 7 dots, the end with more pages beyond it drawn smaller.
// Dots are read as separate ink runs against the corner pixel of the page-dots node.
private fun ComposeUiTest.checkDots(page: Int, count: Int) {
    val image = onNodeWithTag("page-dots", true).captureToImage().toPixelMap()
    val heights = (0 until image.width).map { x -> (0 until image.height).count { image[x, it] != image[0, 0] } }
    val runs = mutableListOf<Int>()
    heights.forEachIndexed { x, h -> if (h > 0) {
        if (x == 0 || heights[x - 1] == 0) runs += h else runs[runs.lastIndex] = maxOf(runs.last(), h)
    } }
    assertEquals("Dots drawn for page $page/$count", minOf(count, 7), runs.size)
    if (count <= 7 || (page != 1 && page != count)) return
    val normal = runs.sorted()[3]
    val (near, far) = if (page == 1) runs.first() to runs.last() else runs.last() to runs.first()
    assertTrue("End dot toward more pages is not smaller $page/$count: $runs", far < normal)
    assertTrue("End dot with nothing beyond is small $page/$count: $runs", near >= normal)
}

internal val SemanticsNode.fitTag get() = config.getOrNull(SemanticsProperties.TestTag).orEmpty()
internal val SemanticsNode.fitText get() = config.getOrNull(SemanticsProperties.Text)?.joinToString().orEmpty()
internal fun ComposeUiTest.fitNodes() = onAllNodes(SemanticsMatcher("content") {
    it.fitTag.isNotEmpty() || it.fitText.isNotEmpty() || SemanticsActions.OnClick in it.config ||
        SemanticsProperties.ContentDescription in it.config || SemanticsProperties.VerticalScrollAxisRange in it.config ||
        SemanticsActions.GetTextLayoutResult in it.config
}, true).fetchSemanticsNodes()

/** Called on every settled page before its check, for screenshots. */
internal var onFit: (ComposeUiTest.() -> Unit)? = null

internal fun ComposeUiTest.checkFit(large: Boolean = false) {
    onFit?.invoke(this)
    val nodes = fitNodes()
    assertTrue("Empty surface", nodes.isNotEmpty())
    val errors = linkedSetOf<String>()
    for (node in nodes) {
        // Adjacent pages can be precomposed. checkPages visits them after each snap.
        val pager = generateSequence(node.parent) { it.parent }
            .firstOrNull { SemanticsProperties.HorizontalScrollAxisRange in it.config }?.boundsInWindow
        val x = node.positionInWindow.x
        if (pager != null && (x + node.size.width <= pager.left + 1 || x >= pager.right - 1)) continue
        // At large fonts a group can span viewports. Visit its actual content individually.
        if (large && node.children.isNotEmpty() && node.fitText.isEmpty() &&
            SemanticsActions.OnClick !in node.config && SemanticsProperties.ContentDescription !in node.config) continue
        val name = node.fitTag.ifEmpty { node.fitText.take(40) }
        val vertical = node.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)
        if (!large && vertical != null && vertical.maxValue() > 0) errors += "$name scrolls " + vertical.maxValue()
        fun visible(): Boolean {
            val b = node.boundsInWindow
            return b.width > 0 && b.height > 0 && b.width >= node.size.width - 1 && b.height >= node.size.height - 1
        }
        // One scroll per ancestor, never a retry loop: performScrollTo oscillates on a child taller than its viewport.
        fun align(bottom: Boolean, done: () -> Boolean): Boolean {
            for (parent in generateSequence(node.parent) { it.parent }) {
                if (done()) break
                if (SemanticsProperties.VerticalScrollAxisRange !in parent.config) continue
                val dy = if (bottom) node.positionInWindow.y + node.size.height - parent.boundsInWindow.bottom
                    else node.positionInWindow.y - parent.boundsInWindow.top
                runOnUiThread { parent.config.getOrNull(SemanticsActions.ScrollBy)?.action?.invoke(0f, dy) }
                waitForIdle()
            }
            return done()
        }
        // R4: an item taller than the viewport is reachable when each of its two edges can be scrolled into view.
        fun edge(bottom: Boolean): Boolean {
            val b = node.boundsInWindow
            val y = node.positionInWindow.y
            return b.height > 0 && b.width >= node.size.width - 1 &&
                if (bottom) b.bottom >= y + node.size.height - 1 else b.top <= y + 1
        }
        fun reachable() = align(false, ::visible) ||
            (align(false) { edge(false) } && align(true) { edge(true) })
        if (!(if (large) reachable() else visible())) errors += "$name " + node.size + " clipped to " + node.boundsInWindow
        if (large) continue
        val layouts = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
        for (layout in layouts) {
            val text = layout.layoutInput.text.text
            // BasicText(String) can report a paragraph as wide as its parent for a short
            // single line. Check the occupied line span before declaring horizontal overflow.
            if (layout.didOverflowHeight || (0 until layout.lineCount).any { line ->
                    layout.isLineEllipsized(line) || layout.getLineRight(line) - layout.getLineLeft(line) > layout.size.width + 1
                } || (layout.lineCount > 0 && layout.getLineEnd(layout.lineCount - 1) < text.length))
                errors += "$name text overflow: $text at ${layout.layoutInput.style.fontSize} in ${layout.size}"
            for (line in 1 until layout.lineCount) {
                val i = layout.getLineStart(line)
                if (i in 1 until text.length && text[i - 1].isLetterOrDigit() && text[i].isLetterOrDigit())
                    errors += "$name word broken at $i"
            }
        }
    }
    assertTrue(errors.take(5).joinToString(), errors.isEmpty())
}

// D3. A page-dots node exposes one-based position/count as stateDescription.
// With a feedback recorder (R2) it also checks each page change's beat and the drawn dots (needs native graphics).
internal fun ComposeUiTest.checkPages(expected: List<String>, tag: String, large: Boolean = false,
    beats: MutableList<Beat>? = null) {
    fun items() = fitNodes().filter { it.boundsInWindow.width > 0 && it.boundsInWindow.height > 0 &&
        (if (tag == "archive:") it.fitTag.startsWith(tag) else it.fitTag == tag) }
        .sortedWith(compareBy({ it.boundsInRoot.top }, { it.boundsInRoot.left }))
        .map { if (tag == "archive:") it.fitTag else it.fitText }
    fun dots() = onAllNodesWithTag("page-dots", true).fetchSemanticsNodes()
    fun swipe(left: Boolean) {
        // The dots carry a horizontal axis too (D3): swipe the pager that holds the visible items.
        val item = fitNodes().first { it.boundsInWindow.width > 0 &&
            (if (tag == "archive:") it.fitTag.startsWith(tag) else it.fitTag == tag) }
        val pager = generateSequence(item.parent) { it.parent }
            .firstOrNull { SemanticsProperties.HorizontalScrollAxisRange in it.config }
        assertNotNull("No horizontal pager around $tag", pager)
        beats?.let { runOnIdle { it.clear() } }
        onNode(SemanticsMatcher("pager") { it.id == pager!!.id }, true)
            .performTouchInput { if (left) swipeLeft() else swipeRight() }
        waitForIdle()
        beats?.let { assertTrue("Page change without sound/haptic feedback on $tag", it.isNotEmpty()) }
    }
    val first = items()
    if (first == expected) {
        assertTrue("Unexpected dots on fitting $tag", dots().isEmpty())
        return checkFit(large)
    }
    val seen = mutableListOf<String>()
    var count = 0
    for (page in 1..expected.size) {
        val dot = dots().singleOrNull()
        assertNotNull("Missing page dots for $tag on page $page", dot)
        val state = dot!!.config.getOrNull(SemanticsProperties.StateDescription).orEmpty()
        val numbers = Regex("[0-9]+").findAll(state).map { it.value.toInt() }.toList()
        if (page == 1) count = numbers.lastOrNull() ?: 0
        assertTrue("Invalid page count $state", count in 2..expected.size)
        assertEquals("Wrong dot after swipe", listOf(page, count), numbers)
        assertTrue("page-dots has no horizontal axis", SemanticsProperties.HorizontalScrollAxisRange in dot.config)
        if (beats != null) checkDots(page, count)
        checkFit(large)
        val words = items()
        assertTrue("Empty page $page", words.isNotEmpty())
        seen += words
        assertEquals("Order on page $page", expected.take(seen.size), seen)
        if (page == count) break
        swipe(true)
        if (page == 1) {
            swipe(false)
            assertEquals("Reverse swipe", first, items())
            swipe(true)
        }
    }
    assertEquals("Unreachable $tag", expected, seen)
}

/** Checks every page of a surface that holds more than one list; returns what they show, in order, as tag to text. */
internal fun ComposeUiTest.sweepPages(beats: MutableList<Beat>): List<Pair<String, String>> {
    val seen = mutableListOf<Pair<String, String>>()
    for (page in 1..20) {
        checkFit()
        seen += fitNodes().filter { it.boundsInWindow.width > 0 && it.boundsInWindow.height > 0 }
            .sortedWith(compareBy({ it.boundsInRoot.top }, { it.boundsInRoot.left })).map { it.fitTag to it.fitText }
        val dot = onAllNodesWithTag("page-dots", true).fetchSemanticsNodes().singleOrNull()
        if (dot == null) {
            assertEquals("Page dots vanished", 1, page)
            return seen
        }
        val (at, count) = dot.config[SemanticsProperties.StateDescription].split('/').map(String::toInt)
        assertEquals("Wrong dot after swipe", page, at)
        checkDots(page, count)
        if (page == count) return seen
        runOnIdle { beats.clear() }
        onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange) and !hasTestTag("page-dots"), true)
            .performTouchInput { swipeLeft() }
        waitForIdle()
        assertTrue("Page change without sound/haptic feedback", beats.isNotEmpty())
    }
    throw AssertionError("More than 20 pages")
}
