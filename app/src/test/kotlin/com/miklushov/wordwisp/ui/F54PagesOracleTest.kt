package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import androidx.activity.ComponentActivity
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.R
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import java.util.Locale
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F54PagesOracleTest {
    private val languages = listOf("en", "ru")
    private val themes = listOf("light", "dark")
    private val toggles = listOf("setting:tapMode", "setting:sound", "setting:haptics")
    private val settings = toggles + listOf("setting:theme", "setting:language", "setting:chaos")
    private val settingsTiles = settings + listOf("setting:howto", "about", "licences")
    private val engines by lazy {
        languages.associateWith(RuntimeEnvironment.getApplication().assets::readEngine)
    }

    @Test fun settingsLayout() = checkMatrix("settings") { checks, words, window, language ->
        val tiles = settingsTiles.map { tag(it).fetchSemanticsNode() }
        checks.verify("Settings starts under the title") {
            val first = settingsTiles.minBy { tag(it).getUnclippedBoundsInRoot().top }
            startsBelow(R.string.settings, words, first)
        }
        checks.verify("Settings Home is at the bottom edge") { pinnedHome("settings") }
        checks.verify("Settings Home is outside the grid and scroll content") {
            val home = tag("home").fetchSemanticsNode()
            val scroll = SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
            val scrollingHome = onAllNodes(hasTestTag("home") and hasAnyAncestor(scroll), useUnmergedTree = true)
            assertTrue("Home belongs to a vertically scrollable section", scrollingHome.fetchSemanticsNodes().isEmpty())
            assertTrue("Home shares a row with or overlaps a tile",
                tiles.filter { it.boundsInRoot.height > 0 }.all { it.boundsInRoot.bottom <= home.boundsInRoot.top + 1 })
        }
        checks.verify("Six equal Settings tiles") {
            equalTileSizes(settings)
        }
        checks.verify("Most Settings columns that keep words whole") {
            val rows = settings.groupBy { tag(it).getUnclippedBoundsInRoot().top }
            // Measured at 16sp in the test renderer: "language" and "Виброотклик" are the widest words.
            val widestWord = if (language == "en") {
                if (window.scale == 1f) 76 else 95
            } else {
                if (window.scale == 1f) 99 else 124
            }
            // The page has 40dp of horizontal margins, a 12dp gap, and 24dp of padding per tile.
            val twoColumnWordSpace = (window.width - 40 - 12) / 2f - 24
            val columns = if (twoColumnWordSpace >= widestWord) 2 else 1
            assertEquals("Settings row populations", settings.chunked(columns).map { it.size }, rows.values.map { it.size })
        }
        // Regression guard: a combined caption and value also exposes the current value.
        checks.verify("Current Settings values are visible") {
            val expected = listOf(R.string.off, R.string.off, R.string.off,
                if (window.theme == "light") R.string.theme_light else R.string.theme_dark,
                if (language == "en") R.string.english else R.string.russian, R.string.off)
            settings.zip(expected).forEach { (name, value) -> visibleValue(name, words.getString(value)) }
        }
        for (name in settingsTiles) checks.verify("$name wraps only at word boundaries") {
            assertWordBoundaries(name)
        }
        // Regression guard: existing action tags still identify clickable controls.
        checks.verify("Settings tags") {
            (settingsTiles + "home").forEach { tag(it).assertExists().assertHasClickAction() }
        }
    }

    // Failure prevented: the Golos Text swap (wider Cyrillic than the 6f2f204 fallback font) drops Russian tile columns,
    // so tiles slide under Home or leave an orphan row, or keeps the columns by breaking or cutting a word.
    @Test fun russianPinnedCellsKeepColumns() {
        val errors = mutableListOf<String>()
        val top = settings to 2
        val bottom = listOf("setting:howto", "about", "licences") to 3
        for ((window, group) in listOf(
            Window(384, 1.3f, "light", 800, 420) to bottom, // Licences was cut under Home
            Window(384, 1.5f, "light", 800, 420) to top,
            Window(384, 1.5f, "light", 800, 560) to top,
            Window(393, 1.5f, "light", 800, 420) to top,
            Window(360, 1.3f, "light", 800, 420) to top,
            Window(320, 1f, "light", 800, 560) to bottom, // orphan row at the default font size
        )) withPage(window, "settings", 6) { language, _ ->
            if (language != "ru") return@withPage
            val (tiles, columns) = group
            val cell = "ru ${window.width}dp @${window.scale} ${window.dpi}dpi"
            val rows = tiles.groupBy { tag(it).getUnclippedBoundsInRoot().top }.values.map { it.size }
            if (rows != tiles.chunked(columns).map { it.size }) errors += "$cell ${tiles.first()}: rows $rows, want $columns columns"
            val checks = Checks(cell, errors)
            tiles.forEach { checks.verify("$it words") { assertWordBoundaries(it) } }
        }
        // "Не сыграно" and the rest of an unplayed day stay whole in the narrowest Archive.
        withPage(Window(320, 1.3f, "light", 800, 420), "archive", 6) { language, _ ->
            if (language == "ru") Checks("ru archive 320dp @1.3", errors).verify("archive:6 words") {
                assertWordBoundaries("archive:6")
            }
        }
        assertTrue(errors.joinToString("\n"), errors.isEmpty())
    }

    @Test fun toggleValuesAndTints() = checkMatrix("settings", windows = themes.map { Window(411, 1f, it) }) {
        checks, words, _, _ ->
        val off = words.getString(R.string.off)
        val on = words.getString(R.string.on)
        // Regression guard: the displayed value changes in both directions.
        for (name in toggles) {
            val before = fill(name)
            checks.verify("$name shows Off before the press") { visibleValue(name, off) }
            tag(name).performClick()
            mainClock.advanceTimeBy(500)
            checks.verify("$name shows On after the press") { visibleValue(name, on) }
            val enabled = fill(name)
            checks.verify("$name changes from neutral to tinted fill") {
                assertTrue("Off #${before.toUInt().toString(16)} -> On #${enabled.toUInt().toString(16)}",
                    chroma(enabled) > chroma(before))
            }
            tag(name).performClick()
            mainClock.advanceTimeBy(500)
            checks.verify("$name restores Off and its fill") {
                visibleValue(name, off)
                assertEquals("Restored Off fill", before, fill(name))
            }
        }
    }

    @Test fun archiveLayout() = checkMatrix("archive") { checks, words, _, _ ->
        val days = (6 downTo 1).map { "archive:$it" }
        checks.verify("Archive starts under the title") { startsBelow(R.string.archive, words, days.first()) }
        checks.verify("Archive Home is pinned") { pinnedHome("archive") }
        // Regression guards: day tags, tile sizing and newest-first visual order.
        checks.verify("Archive tags") { days.forEach { tag(it).assertIsDisplayed().assertHasClickAction() } }
        checks.verify("Equal Archive tiles") { equalTileSizes(days) }
        val positions = days.associateWith { tag(it).getUnclippedBoundsInRoot() }
        checks.verify("Newest first in visual reading order") {
            assertEquals(days, positions.entries.sortedWith(compareBy({ it.value.top }, { it.value.left })).map { it.key })
        }
        checks.verify("Three Archive columns") {
            val rows = positions.values.groupBy { it.top }.values
            assertEquals("Archive row populations", listOf(3, 3), rows.map { it.size })
            assertTrue("Archive tiles overlap: $positions",
                rows.all { row -> row.sortedBy { it.left }.zipWithNext().all { (a, b) -> a.right <= b.left + 1.dp } })
        }
    }

    // Regression guard: a long Archive scrolls all the way to its oldest entry.
    @Test fun longArchiveScrollsWithoutMovingHome() =
        checkMatrix("archive", days = 60, windows = listOf(Window(320, 1.3f, "light"), Window(411, 1f, "dark"))) {
            checks, _, _, _ ->
            val home = tag("home").getUnclippedBoundsInRoot()
            val oldest = hasTestTag("archive:1")
            val viewport = onNode(
                hasAnyAncestor(hasTestTag("archive-screen")) and
                    SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollBy),
                useUnmergedTree = true,
            )
            checks.verify("Long Archive scrolls from newest to oldest with Home fixed") {
                tag("archive:60").assertIsDisplayed()
                assertTrue("Oldest daily already visible", !tag("archive:1").isDisplayed())
                viewport.performScrollToNode(oldest)
                tag("archive:1").assertIsDisplayed()
                pinnedHome("archive")
                assertEquals("Home moved on scroll", home, tag("home").getUnclippedBoundsInRoot())
            }
        }

    @Test fun pagesShots() {
        val path = System.getProperty("wordwisp.pagesShotsDir")
        assumeTrue("Set -Dwordwisp.pagesShotsDir to record PNGs", path != null)
        for (theme in themes) for (page in listOf("settings", "archive")) {
            withPage(Window(411, 1f, theme, height = 844), page, 6) { language, _ ->
                val image = onRoot().captureToImage().asAndroidBitmap()
                assertEquals("Screenshot width", 411, image.width)
                assertEquals("Screenshot height", 844, image.height)
            }
        }
    }

    private fun ComposeUiTest.startsBelow(title: Int, words: Resources, tile: String) {
        val heading = onNodeWithText(words.getString(title), useUnmergedTree = true)
            .assertIsDisplayed().getUnclippedBoundsInRoot()
        val top = tag(tile).assertIsDisplayed().getUnclippedBoundsInRoot().top
        val gap = (top - heading.bottom).value
        assertTrue("Title-to-$tile gap ${gap}dp; expected 0..24dp", gap in 0f..24f)
    }

    private fun ComposeUiTest.pinnedHome(page: String) {
        val pageBottom = tag("$page-screen").getUnclippedBoundsInRoot().bottom
        val home = tag("home").assertIsDisplayed().getUnclippedBoundsInRoot()
        val gap = (pageBottom - home.bottom).value
        val visibleHeight = tag("home").fetchSemanticsNode().boundsInRoot.height
        val measuredHeight = (home.bottom - home.top).value
        assertTrue("Home gap ${gap}dp; visible height ${visibleHeight}px of $measuredHeight",
            gap in 0f..24f && abs(visibleHeight - measuredHeight) <= 1)
    }

    private fun ComposeUiTest.equalTileSizes(names: List<String>) {
        val sizes = names.associateWith { tag(it).fetchSemanticsNode().size }
        val widths = sizes.values.map { it.width }
        val heights = sizes.values.map { it.height }
        assertTrue("Tile sizes $sizes", widths.max() - widths.min() <= 1 && heights.max() - heights.min() <= 1)
    }

    private fun ComposeUiTest.visibleValue(name: String, value: String) {
        val text = onNode(inTile(name) and hasText(value, substring = true), useUnmergedTree = true)
        if (!text.isDisplayed()) text.performScrollTo()
        text.assertIsDisplayed()
    }

    private fun ComposeUiTest.assertWordBoundaries(name: String) {
        val labels = onAllNodes(inTile(name) and SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
            useUnmergedTree = true)
        val layouts = mutableListOf<TextLayoutResult>()
        for (i in labels.fetchSemanticsNodes().indices) {
            labels[i].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        }
        assertTrue("No text layout for $name", layouts.isNotEmpty())
        for (layout in layouts) {
            val text = layout.layoutInput.text.text
            assertTrue("Clipped label '$text'", !layout.hasVisualOverflow)
            for (line in 1 until layout.lineCount) {
                val start = layout.getLineStart(line)
                val left = text.getOrNull(start - 1)
                val right = text.getOrNull(start)
                assertTrue("'$text' breaks at '${text.take(start)}|${text.drop(start)}'",
                    listOfNotNull(left, right).any { it.isWhitespace() || it == '-' || it == '‑' || it == '‐' })
            }
        }
    }

    private fun ComposeUiTest.fill(name: String): Int {
        val pixels = tag(name).captureToImage().toPixelMap()
        val counts = mutableMapOf<Int, Int>()
        for (y in 0 until pixels.height step 3) for (x in 0 until pixels.width step 3) {
            val color = pixels[x, y].toArgb()
            counts[color] = (counts[color] ?: 0) + 1
        }
        return counts.maxBy { it.value }.key
    }

    private fun chroma(argb: Int): Int {
        val channels = listOf(argb shr 16 and 255, argb shr 8 and 255, argb and 255)
        return channels.max() - channels.min()
    }

    private fun inTile(name: String) = hasTestTag(name) or hasAnyAncestor(hasTestTag(name))

    private data class Window(val width: Int, val scale: Float, val theme: String, val height: Int = 720, val dpi: Int = 160)

    private val matrix = listOf(320, 360, 368, 411).flatMap { width ->
        listOf(1f, 1.3f).flatMap { scale -> themes.map { Window(width, scale, it) } }
    }

    private class Checks(private val prefix: String, private val errors: MutableList<String>) {
        fun verify(criterion: String, check: () -> Unit) {
            try {
                check()
            } catch (failure: AssertionError) {
                errors += "$prefix $criterion: ${failure.message}"
            }
        }
    }

    private fun checkMatrix(
        page: String, days: Int = 6, windows: List<Window> = matrix,
        test: ComposeUiTest.(Checks, Resources, Window, String) -> Unit,
    ) {
        val errors = mutableListOf<String>()
        for (window in windows) withPage(window, page, days) { language, words ->
            test(Checks("$language ${window.width}dp @${window.scale} ${window.theme}", errors), words, window, language)
        }
        assertTrue(errors.joinToString("\n"), errors.isEmpty())
    }

    private fun withPage(
        window: Window, page: String, days: Int, test: ComposeUiTest.(String, Resources) -> Unit,
    ) {
        val qualifiers = RuntimeEnvironment.getQualifiers()
        val scale = RuntimeEnvironment.getFontScale()
        val night = if (window.theme == "dark") "night" else "notnight"
        RuntimeEnvironment.setQualifiers("en-rUS-w${window.width}dp-h${window.height}dp-port-$night-${window.dpi}dpi")
        RuntimeEnvironment.setFontScale(window.scale)
        try {
            runAndroidComposeUiTest<ComponentActivity> {
                val host = requireNotNull(activity)
                runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
                val prefs = languages.associateWith { language ->
                    host.getSharedPreferences("f54-$page-$language", Context.MODE_PRIVATE).also {
                        check(it.edit().clear().putBoolean("yo", false).currentTestInstall().putString(LANGUAGE_KEY, language).commit())
                        val store = ProgressStore(it, language)
                        store.saveSettings(GameSettings(sound = false, haptics = false, theme = window.theme))
                        store.openBoard(page)
                    }
                }
                val selected = mutableStateOf(languages.first())
                setContent {
                    key(selected.value) {
                        App(prefs.getValue(selected.value), today = { launchDate.plusDays(days.toLong()) }) {
                            Result.success(engines.getValue(it))
                        }
                    }
                }
                runOnIdle {
                    assertEquals(window.width * window.dpi / 160f, host.window.decorView.width.toFloat(), 1f)
                    assertEquals(window.height * window.dpi / 160f, host.window.decorView.height.toFloat(), 1f)
                    assertEquals(window.scale, host.resources.configuration.fontScale, .001f)
                }
                for (language in languages) {
                    runOnIdle { selected.value = language }
                    tag("$page-screen").assertIsDisplayed()
                    val config = Configuration(host.resources.configuration).apply {
                        setLocale(Locale.forLanguageTag(language))
                    }
                    test(language, host.createConfigurationContext(config).resources)
                }
            }
        } finally {
            RuntimeEnvironment.setQualifiers(qualifiers)
            RuntimeEnvironment.setFontScale(scale)
        }
    }
}
