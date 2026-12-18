package com.miklushov.wordwisp.ui

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextLayoutResult
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

private val sectionTitles = listOf(
    "Wordwisp",
    "Russian word data",
    "SCOWL 2020.12.07",
    "ENABLE2K / enable1",
    "Google Books Ngram Viewer",
    "LDNOOBW English list",
    "dsojevic profanity-list (English)",
    "Libraries (Apache License 2.0)",
    "Golos Text variable font",
    "SIL OPEN FONT LICENSE Version 1.1 - 26 February 2007",
    "GNU GENERAL PUBLIC LICENSE",
    "Apache License",
    "Word definitions (design/definitions)",
    "Princeton WordNet licence"
)
private val fontTitles = setOf("Lexend variable font", GolosPin.TITLE)
/** The font entry: its title through the line before the dash rule that opens the OFL section. */
private fun fontEntryRange(lines: List<String>): IntRange {
    val start = lines.indexOfFirst { it.removePrefix("# ").trim() in fontTitles }
    check(start >= 0) { "no font entry" }
    val end = (start + 1 until lines.size).first { dashRule.matches(lines[it].trim()) }
    return start until end
}
internal fun fontEntry(lines: List<String>) = lines.slice(fontEntryRange(lines)).map(String::trim).filter(String::isNotEmpty)
private const val gplTitle = "GNU GENERAL PUBLIC LICENSE"
private val dashRule = Regex("-+")
private val whitespace = Regex("[\\s\\p{Z}]+")
private val SemanticsNode.texts get() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

internal fun assertNoProseHardWraps(lines: List<String>) {
    val protected = ProtectedNoticeBlock.entries.map { it.rangeIn(lines) }
    val email = Regex("""\S+@\S+""")
    val wraps = lines.zipWithNext().mapIndexedNotNull { index, (line, next) ->
        if (protected.any { index in it && index + 1 in it }) return@mapIndexedNotNull null
        val last = line.lastOrNull()
        val continuation = next.trimStart()
        val lowercaseContinuation = last != null && (last.isLetterOrDigit() || last == ',' || last == '-') &&
            continuation.firstOrNull()?.isLowerCase() == true &&
            !continuation.startsWith("http") && !email.matches(continuation.trimEnd())
        val sectionReference = line.trimEnd().endsWith(" section") && continuation.firstOrNull()?.isDigit() == true
        if (lowercaseContinuation || sectionReference) {
            "${index + 1}/${index + 2}: '${line.takeLast(48)}' / '${next.take(48)}'"
        } else null
    }
    assertTrue("${wraps.size} hard-wrap candidates. First: ${wraps.take(3)}", wraps.isEmpty())
}

class F162NoticesFileOracleTest {
    private val asset = File("src/main/assets/NOTICES.txt")

    @Test fun licenceTokensMatchBase() {
        val base = checkNotNull(javaClass.getResource("/F162-NOTICES-0904164.txt")).readText()
        // Only the font entry (title through its end) may be excluded from the comparison.
        val baseEntry = fontEntry(base.lines())
        assertEquals("Base font entry", listOf("Lexend variable font", "https://github.com/google/fonts/tree/beda156f5a2abc96ec52442f60bb1ab4d122e38d/ofl/lexend"),
            baseEntry.take(2))
        assertEquals("Excluded span holds only the entry: title, URL, copyright, 3 licence lines", 6, baseEntry.size)
        assertEquals("Excluded span in NOTICES.txt must be the same size", 6, fontEntry(asset.readLines()).size)
        val definitions = "The Russian file ru/definitions.bin is distributed under CC BY-SA 4.0."
        val expected = tokens(base
            .replaceFirst("from these sources.", "from these sources. The optional Russian dictionary distinguishes е and ё.")
            .replaceFirst(definitions, "$definitions The Russian file ru/yo-definitions.bin is distributed under CC BY-SA 4.0."))
        val actual = tokens(asset.readText())
        val firstDifference = expected.zip(actual).indexOfFirst { (before, after) -> before != after }
        assertEquals("First differing token (zero-based)", -1, firstDifference)
        assertEquals("Token count", expected.size, actual.size)
        println("${actual.size} licence tokens match 0904164 plus the ё notices in order")
    }

    @Test fun fontEntryIsExactlyPinnedGolosText() = assertEquals(GolosPin.noticeEntry, fontEntry(asset.readLines()))

    @Test fun proseHasNoHardWraps() = assertNoProseHardWraps(asset.readLines())

    @Test fun intentionalLineBreaksAreKept() {
        val groups = listOf(
            listOf("Grady Ward", "3449 Martha Ct.", "Arcata, CA  95521-4884"),
            listOf("grady@netcom.com", "grady@northcoast.com"),
            listOf(
                "OpenCorpora dictionary, revision 417127, © OpenCorpora contributors.",
                "https://opencorpora.org/",
                "CC BY-SA 3.0 (https://creativecommons.org/licenses/by-sa/3.0/)."
            ),
            listOf("https://kaikki.org/ruwiktionary/rawdata.html", "https://ru.wiktionary.org/wiki/"),
            listOf(gplTitle, "Version 3, 29 June 2007")
        )
        val lines = asset.readLines().map { it.trim().removePrefix("# ").trimStart() }
        for (group in groups) {
            assertTrue("Expected consecutive separate lines: $group", lines.asSequence().windowed(group.size).any { it == group })
        }
    }

    // The font entry is replaced by design (the base fixture still says Lexend); its body is checked in FontOracleTest.
    private fun tokens(text: String) = text.lines().let { it.filterIndexed { i, _ -> i !in fontEntryRange(it) } }.asSequence()
        .map(String::trim)
        .filterNot { it.isEmpty() || dashRule.matches(it) }
        .map { line ->
            val title = line.drop(1).trimStart()
            if (line.startsWith("#") && line.getOrNull(1)?.isWhitespace() == true && title in sectionTitles) title else line
        }
        .flatMap { it.splitToSequence(whitespace) }
        .toList()
}

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F162NoticesOracleTest {
    @Test fun sectionHeadingsAreExposedInOrder() = withNotices {
        val headings = linkedMapOf<Pair<Int, String>, String>()
        walkPage { _, nodes, _ ->
            for (node in nodes) {
                if (node.config.getOrNull(SemanticsProperties.Heading) == null) continue
                val label = (node.texts.ifEmpty { node.children.flatMap { it.texts } }).joinToString(" ")
                headings[node.id to label] = label
            }
        }
        assertEquals("Heading semantics from top to bottom", sectionTitles, headings.values.toList())
    }

    @Test fun textHasNoStrayIndentationOrDashRules() = withNotices {
        val texts = linkedSetOf<String>()
        walkPage { _, nodes, _ -> nodes.forEach { texts += it.texts } }
        fun offending(values: Sequence<String>) = values.distinct()
            .filter { it.startsWith(' ') || dashRule.matches(it.trim()) }.toList()
        // Each explicit line of a multiline node also appears on the page.
        val badNodes = offending(texts.asSequence())
        val badLines = offending(texts.asSequence().flatMap { it.lineSequence() })
        assertTrue(
            "${badNodes.size} offending whole node values, ${badLines.size} distinct offending rendered lines. " +
                "First indented line: '${badLines.firstOrNull { it.startsWith(' ') }}'. " +
                "First dash rule: '${badLines.firstOrNull { dashRule.matches(it.trim()) }}'",
            badNodes.isEmpty() && badLines.isEmpty()
        )
    }

    @Test fun textFitsPageContentAt360Dp() = withNotices {
        val evidence = System.getenv("F162_EVIDENCE_DIR")?.let(::File)
        if (evidence != null) screenshot(File(evidence, "base-360dp-top.png"))
        val checked = mutableSetOf<Triple<Int, List<String>, Int>>()
        val overflows = mutableSetOf<String>()
        var capturedGpl = false
        var contentWidth = 0
        walkPage { viewport, nodes, layouts ->
            contentWidth = viewport.size.width
            for ((index, node) in nodes.withIndex()) {
                val texts = node.texts
                if (texts.isEmpty()) continue
                val gplOffset = if (evidence != null && !capturedGpl) {
                    texts.first().lineSequence().firstOrNull { it.trim() == gplTitle }
                        ?.let { texts.first().indexOf(it) }
                } else null
                val firstVisit = checked.add(Triple(node.id, texts, node.size.width))
                if (!firstVisit && gplOffset == null) continue
                val results = mutableListOf<TextLayoutResult>()
                if (node.config.getOrNull(SemanticsActions.GetTextLayoutResult) != null) {
                    layouts[index].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
                }
                if (node.size.width > contentWidth || results.any { it.didOverflowWidth }) {
                    overflows += "'${texts.first().take(65)}' (${node.size.width}px, content ${contentWidth}px)"
                }
                if (gplOffset != null && results.isNotEmpty()) {
                    val gpl = results.first()
                    val y = node.positionInRoot.y + gpl.getLineTop(gpl.getLineForOffset(gplOffset))
                    val bounds = viewport.boundsInRoot
                    if (y in (bounds.top + 8)..(bounds.bottom - 120)) {
                        screenshot(File(checkNotNull(evidence), "base-360dp-gpl.png"))
                        capturedGpl = true
                    }
                }
            }
        }
        assertTrue("No text nodes were inspected", checked.isNotEmpty())
        assertTrue("Text exceeds content width: $overflows", overflows.isEmpty())
        println("${checked.size} text nodes fit the ${contentWidth}px content width at 360dp")
        if (evidence != null) assertTrue("GPL heading never reached the screenshot viewport", capturedGpl)
    }

    private fun withNotices(test: ComposeUiTest.() -> Unit) = f101Window(F101Window(360, 640, 1f, "en")) { prefs ->
        check(prefs.edit().putString("theme", "light").commit())
        f101App(prefs)
        f101Tap("settings")
        f101Tap("licences")
        val bodyLoaded = hasAnyAncestor(hasTestTag("notices")) and hasText("GPL-3.0", substring = true)
        waitUntilAtLeastOneExists(bodyLoaded, 5_000, useUnmergedTree = true)
        test()
    }

    private fun ComposeUiTest.walkPage(
        visit: (SemanticsNode, List<SemanticsNode>, List<SemanticsNodeInteraction>) -> Unit
    ) {
        val inPage = hasAnyAncestor(hasTestTag("notices"))
        val scroller = onNode(inPage and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange),
            useUnmergedTree = true)
        val pageNodes = onAllNodes(inPage, useUnmergedTree = true)
        repeat(500) {
            val viewport = scroller.fetchSemanticsNode()
            val nodes = pageNodes.fetchSemanticsNodes()
            val visible = nodes.indices.filter { nodes[it].boundsInRoot.let { b -> b.width > 0 && b.height > 0 } }
                .sortedWith(compareBy({ nodes[it].boundsInRoot.top }, { nodes[it].boundsInRoot.left }))
            visit(viewport, visible.map { nodes[it] }, visible.map { pageNodes[it] })
            val axis = viewport.config[SemanticsProperties.VerticalScrollAxisRange]
            if (runOnIdle { axis.value() >= axis.maxValue() }) return
            scroller.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, viewport.size.height * .65f) }
            waitForIdle()
        }
        error("Licence scroll did not reach the end")
    }

    private fun ComposeUiTest.screenshot(file: File) {
        val image = onRoot().captureToImage().asAndroidBitmap()
        assertEquals("Screenshot width at mdpi", 360, image.width)
        assertEquals("Screenshot height at mdpi", 640, image.height)
        file.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }
}
