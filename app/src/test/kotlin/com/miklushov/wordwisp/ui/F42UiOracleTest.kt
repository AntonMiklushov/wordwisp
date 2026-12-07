package com.miklushov.wordwisp.ui

/*
 * Stats contract for the Worker (unmerged semantics):
 * stats-tile:<played|completed|streak|best-streak> contains number and caption text.
 * stats-cal:<ISO date> tags each of the 35 slots, including dimmed/undrawn slots. English StateDescription:
 * "Completed clean", "Completed with hints", "Played", "Unplayed", or "Unavailable". Localize for TalkBack.
 * stats-bar:time:<lt1|1-2|2-3|3-5|5-10|10plus>, stats-bar:endless:<TIER>, stats-bar:bloom:<i> (0-based,
 * oldest first) tag the actual animated fill bounds. Empty Bloom may use as few as one stub.
 * stats-chart:<time|endless|bloom> carries one ContentDescription listing its values in bar order.
 * stats-empty:<time|endless|bloom> tags the visible hint text; stats-bloom-best tags the visible best number.
 */

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Insets
import android.view.View
import android.view.WindowInsets
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.WindowInsets as ComposeInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.encode
import com.miklushov.wordwisp.engine.Cell
import com.miklushov.wordwisp.engine.CustomResult
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.ShareCode
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.readEngine
import java.time.LocalDate
import kotlin.math.abs
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
class F42UiOracleTest {
    private val launch = LocalDate.of(2026, 11, 30)
    private val statsDate = launch.plusDays(149)
    private val bucketIds = listOf("lt1", "1-2", "2-3", "3-5", "5-10", "10plus")
    private val bucketCounts = listOf(11, 13, 15, 17, 19, 21)
    private val endlessCounts = listOf(15, 45, 30, 60)
    private val bloomScores = listOf(180, 420, 120, 300, 240, 600, 360, 480, 540, 660)
    private val completed = (124..128).toList() + (147..149)
    private val clean = (124..127).toList() + 149
    private val playedOnly = listOf(130, 146)
    private val chartIds = listOf("time", "endless", "bloom")

    @Test fun o1ThumbZone390x844() = thumbZone(844)

    @Test
    @Config(qualifiers = "en-rUS-w360dp-h640dp-port-notnight-mdpi")
    fun o1ThumbZone360x640() = thumbZone(640)

    @Test fun shortArchiveThumbZone390x844() = thumbZone(844, archiveDays = 2)

    @Test
    @Config(qualifiers = "en-rUS-w360dp-h640dp-port-notnight-mdpi")
    fun shortArchiveThumbZone360x640() = thumbZone(640, archiveDays = 2)

    private fun thumbZone(expectedHeight: Int, archiveDays: Int = 60) = withApp(
        date = launch.plusDays(archiveDays.toLong()),
    ) { app ->
        val nav = 24
        val host = requireNotNull(activity)
        val archive = Screen("Archive ($archiveDays days)", "archive", "archive-screen",
            if (archiveDays == 2) listOf("home", "archive:2", "archive:1") else listOf("home"))
        val screens = if (archiveDays == 2) listOf(archive) else listOf(
            Screen("Language chooser", "home", "lang:en", listOf("lang:en", "lang:ru")),
            Screen("Endless result", "endless:MEDIUM:1", "result", listOf("home", "next"), "next"),
            Screen("Daily result", "daily:60", "result", listOf("home", "share"), "share"),
            Screen("Custom result", "custom:${app.code}", "result", listOf("home", "share-code"), "share-code"),
            Screen("Bloom end", "bloom", "bloom-result", listOf("home", "share", "bloom-again"), "bloom-again"),
            Screen("Stats", "stats", "stats-screen", listOf("home")),
            Screen("Settings", "settings", "settings-screen", listOf("about", "licences", "home")),
            Screen("About", "about", "about-screen", listOf("home")),
            Screen("Licences", "notices", "notices", listOf("home")),
            archive,
            Screen("Custom", "custom", "custom-screen", listOf("generate", "play-custom", "share-code", "import")),
        )
        val errors = mutableListOf<String>()
        for (screen in screens) {
            app.open(screen.route, language = if (screen.name == "Language chooser") null else "en") { edit ->
                when (screen.route) {
                    "endless:MEDIUM:1" -> edit.putString("level:${screen.route}", app.engine.endless(Tier.MEDIUM, 1).encode())
                        .putString("result:${screen.route}", "[139,0]")
                    "daily:60" -> edit.putString("result:${screen.route}", "[139,1]")
                    "bloom" -> app.seedBloomEnd()
                    "custom:${app.code}" -> edit.putString("level:${screen.route}", app.customLevel)
                        .putString("result:${screen.route}", "[139,0]")
                    "custom" -> edit.putString("custom-editor:shape", app.customShape)
                        .putString("custom-editor:fill", "[${app.customLevel},\"${app.code}\"]")
                }
            }
            await(screen.root)
            if (screen.route == "notices") {
                waitUntil(timeoutMillis = 5_000) { texts().any { "GPL" in it } }
            }
            if (screen.route == "archive") await("archive:$archiveDays")
            runOnUiThread {
                app.view.dispatchApplyWindowInsets(WindowInsets.Builder()
                    .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, nav))
                    .setVisible(WindowInsets.Type.navigationBars(), true).build())
            }
            waitForIdle()
            assertEquals("Compose navigation-bar inset", nav, app.navBottom)
            val height = runOnIdle { host.window.decorView.height }
            assertEquals("Window fixture", expectedHeight, height)
            val zoneTop = height * .55f
            val navTop = height - nav
            val nodes = onAllNodes(hasClickAction(), useUnmergedTree = true).fetchSemanticsNodes()
            val failures = mutableListOf<String>()
            val actions = nodes.filterNot { it.isInteractiveContent(screen.route) }
            if (screen.route == "bloom") {
                val mislabeled = actions.filter { it.tag?.startsWith("unfound-word") == true }
                for (node in mislabeled) failures += "${node.tag} is a screen action outside the scrolling Bloom panel"
                val actionTop = actions.minOfOrNull { it.positionInWindow.y }
                val heading = onAllNodes(hasText("Not found"), useUnmergedTree = true)
                    .fetchSemanticsNodes().singleOrNull()
                if (heading != null && actionTop != null) {
                    val panel = checkNotNull(heading.layoutInfo.parentInfo).coordinates.boundsInWindow()
                    val viewport = heading.bloomScrollAncestor()?.boundsInWindow
                    if (panel.height > 0 && panel.bottom > actionTop) {
                        failures += "Unfound panel ends at y=${panel.bottom} and overlaps the action row starting at y=$actionTop"
                    }
                    if (viewport == null || viewport.bottom > actionTop) {
                        failures += "Unfound panel scroll viewport must end above the action row: $viewport vs y=$actionTop"
                    }
                }
            }
            for (required in screen.required) {
                if (nodes.none { it.tag == required && it.boundsInWindow.height > 0 }) {
                    failures += "$required missing or off-screen on entry"
                }
            }
            for (node in nodes) {
                val top = node.positionInWindow.y
                val bottom = top + node.size.height
                val visible = node.boundsInWindow
                if (node in actions && (top < zoneTop || bottom > navTop || visible.height < node.size.height - 1)) {
                    failures += "${node.tag ?: node.texts().joinToString()} y=$top..$bottom (visible=${visible.height})"
                } else if (visible.height > 0 && visible.bottom > navTop + 1) {
                    failures += "${node.tag} visible to y=${visible.bottom} behind navigation"
                }
            }
            screen.primary?.let { primary ->
                val home = actions.firstOrNull { it.tag == "home" }
                val main = actions.firstOrNull { it.tag == primary }
                if (home != null && main != null) {
                    val mainBounds = main.boundsInWindow
                    if (actions.any { action ->
                            action != main && !action.boundsInWindow.let { other ->
                                other.bottom <= mainBounds.top ||
                                    (other.right <= mainBounds.left &&
                                        other.top < mainBounds.bottom && mainBounds.top < other.bottom)
                            }
                        }) failures += "$primary must be last in reading order"
                }
            }
            if (failures.isNotEmpty()) errors += "${screen.name} [allowed y=$zoneTop..$navTop]: ${failures.joinToString()}"
        }
        assertTrue("Thumb-zone actions:\n${errors.joinToString("\n")}", errors.isEmpty())
    }

    private data class Screen(val name: String, val route: String, val root: String, val required: List<String>, val primary: String? = null)

    // All click targets are measured. Only the page actions must occupy the thumb zone.
    private fun SemanticsNode.isInteractiveContent(route: String) = when (route) {
        "bloom" -> tag?.startsWith("unfound-word") == true && bloomScrollAncestor() != null
        "archive" -> tag?.startsWith("archive:") == true
        "settings" -> tag?.startsWith("setting:") == true || tag in listOf("about", "licences")
        "custom" -> tag?.startsWith("ecell:") == true || tag == "code-input"
        else -> tag?.startsWith("cell:") == true && generateSequence(parent) { it.parent }.any { it.tag == "result" }
    }

    private fun SemanticsNode.bloomScrollAncestor() = generateSequence(parent) { it.parent }
        .takeWhile { it.tag != "bloom-result" }
        .firstOrNull { SemanticsProperties.VerticalScrollAxisRange in it.config }

    @Test
    @Config(qualifiers = "en-rUS-w390dp-h2200dp-port-notnight-mdpi")
    fun o2SeededStats() = withApp { app ->
        app.seedStats("en")
        app.enterStats()
        val tiles = listOf(
            Triple("played", "Played", 98), Triple("completed", "Completed", 96),
            Triple("streak", "Streak", 3), Triple("best-streak", "Best streak", 5),
        )
        val byTag = taggedStats()
        val expectedTags = tiles.map { "stats-tile:${it.first}" } + calendarTags() + bars().keys + chartIds.map { "stats-chart:$it" } +
            "stats-bloom-best"
        requireStatsTags(byTag, expectedTags)
        for ((id, caption, number) in tiles) {
            val display = byTag.getValue("stats-tile:$id").texts()
            assertTrue("$id tile should show $number and $caption, found $display",
                number.toString() in display && display.any { it.equals(caption, ignoreCase = true) })
        }
        assertGrid(tiles.map { byTag.getValue("stats-tile:${it.first}") }, columns = 2)
        val days = calendarTags().map(byTag::getValue)
        assertEquals("Calendar slot count", 35, byTag.keys.count { it.startsWith("stats-cal:") })
        assertGrid(days, columns = 7)
        for ((offset, cell) in days.withIndex()) {
            val day = 119 + offset
            val state = when {
                day > 149 -> "Unavailable"
                day in clean -> "Completed clean"
                day in completed -> "Completed with hints"
                day in playedOnly -> "Played"
                else -> "Unplayed"
            }
            assertEquals(cell.tag, state, cell.config.getOrNull(SemanticsProperties.StateDescription))
        }
        for ((chart, values) in listOf(bucketCounts, endlessCounts, bloomScores).let { chartIds.zip(it) }) {
            val dimensions = bars().keys.filter { it.startsWith("stats-bar:$chart:") }
                .map { byTag.getValue(it).barLength() }
            assertProportional(chart, values, dimensions)
            val descriptions = byTag.getValue("stats-chart:$chart").config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
            assertEquals("$chart TalkBack description count", 1, descriptions.size)
            val numbers = Regex("\\d+").findAll(descriptions.single()).map { it.value.toInt() }.toList()
            assertEquals("$chart TalkBack values in bar order: $descriptions", values, numbers.filter { it in values })
        }
        assertTrue("Bloom's visible best score", "660" in byTag.getValue("stats-bloom-best").texts())
    }

    @Test
    @Config(qualifiers = "en-rUS-w390dp-h2200dp-port-notnight-mdpi")
    fun o2EmptyStats() = withApp(date = launch) { app ->
        app.enterStats()
        val byTag = taggedStats()
        requireStatsTags(byTag, chartIds.map { "stats-empty:$it" })
        for (chart in chartIds) {
            val hint = byTag.getValue("stats-empty:$chart")
            assertTrue("$chart empty hint must be visible", hint.boundsInWindow.height > 0 && hint.texts().any { it.isNotBlank() })
            val stubs = byTag.values.filter { it.tag.orEmpty().startsWith("stats-bar:$chart:") }
            assertTrue("$chart has no visible empty stubs", stubs.isNotEmpty() && stubs.all {
                it.barLength() in 1..12 && it.boundsInWindow.width > 0 && it.boundsInWindow.height > 0
            })
            assertTrue("$chart empty stubs have unequal lengths", stubs.map { it.barLength() }.toSet().size == 1)
        }
    }

    @Test
    @Config(qualifiers = "en-rUS-w390dp-h2200dp-port-notnight-mdpi")
    fun o3BarsGrowAndSettle() = withApp { app ->
        app.seedStats("en")
        app.open("home")
        await("stats")
        mainClock.autoAdvance = false
        tag("stats").performClick()
        waitUntil(timeoutMillis = 5_000) {
            if (onAllNodes(hasTestTag("stats-screen"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()) true
            else { mainClock.advanceTimeByFrame(); false }
        }
        fun lengths(): Map<String, Int> {
            val nodes = taggedStats()
            requireStatsTags(nodes, bars().keys)
            return bars().keys.associateWith { nodes.getValue(it).barLength() }
        }
        val first = lengths()
        mainClock.advanceTimeBy(1_000)
        val settled = lengths()
        mainClock.advanceTimeBy(500)
        assertEquals("Bar dimensions must settle by 1 s", settled, lengths())
        val static = first.keys.filter { first.getValue(it) >= settled.getValue(it) }
        assertTrue("Bars must start shorter (initial → 1 s): ${static.associateWith { "${first[it]} → ${settled[it]}" }}", static.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "en-rUS-w320dp-h844dp-port-notnight-mdpi")
    fun o4StatsAt200PercentEn() = statsAt200Percent("en")

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "ru-rRU-w320dp-h844dp-port-notnight-mdpi")
    fun o4StatsAt200PercentRu() = statsAt200Percent("ru")

    private fun statsAt200Percent(language: String) {
        val original = RuntimeEnvironment.getFontScale()
        RuntimeEnvironment.setFontScale(2f)
        try {
            withApp(language = language) { app ->
                app.seedStats(language)
                app.open("stats", language)
                await("stats-screen")
                assertEquals("Font scale", 2f, density.fontScale, .001f)
                assertEquals("320 dp window at mdpi", 320, runOnIdle { requireNotNull(activity).window.decorView.width })
                val checkedText = mutableSetOf<String>()
                val seen = mutableSetOf<String>()
                val problems = linkedSetOf<String>()
                val layouts = SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)
                val horizontal = SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange)
                val scroll = SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and
                    SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollBy)
                val vertical = onAllNodes(scroll, useUnmergedTree = true)
                var reachedEnd = false
                for (step in 0..39) {
                    seen += taggedStats().filterValues {
                        it.boundsInWindow.width > 0 && it.boundsInWindow.height > 0
                    }.keys
                    val horizontalNodes = onAllNodes(horizontal, useUnmergedTree = true).fetchSemanticsNodes()
                    if (horizontalNodes.isNotEmpty()) problems += "A horizontal scroll axis is exposed"
                    val nodes = onAllNodes(layouts, useUnmergedTree = true)
                    for ((i, node) in nodes.fetchSemanticsNodes().withIndex()) {
                        val results = mutableListOf<TextLayoutResult>()
                        nodes[i].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
                        for (result in results) {
                            val input = result.layoutInput
                            val text = input.text.text
                            if (text.isBlank()) continue
                            checkedText += text
                            val width = if (input.softWrap) {
                                (0 until result.lineCount).maxOf { result.getLineRight(it) - result.getLineLeft(it) }
                            } else {
                                TextMeasurer(input.fontFamilyResolver, input.defaultLocaleList, input.density, input.layoutDirection)
                                    .measure(input.text, input.style, softWrap = false, maxLines = 1).size.width.toFloat()
                            }
                            val bounds = node.boundsInWindow
                            val truncated = (0 until result.lineCount).any(result::isLineEllipsized) ||
                                (input.softWrap && result.multiParagraph.didExceedMaxLines)
                            if (truncated || width > result.size.width + 1 ||
                                result.multiParagraph.height > result.size.height + 1 ||
                                (bounds.height > 0 && bounds.width + 1 < node.size.width)) {
                                problems += "\"$text\" needs ${width}×${result.multiParagraph.height}, has ${result.size} (truncated=$truncated, visible width ${bounds.width}/${node.size.width})"
                            }
                        }
                    }
                    val container = vertical.fetchSemanticsNodes().singleOrNull()
                    if (container == null) {
                        reachedEnd = true
                        break
                    }
                    val range = container.config[SemanticsProperties.VerticalScrollAxisRange]
                    if (runOnIdle { range.value() >= range.maxValue() - .01f }) {
                        reachedEnd = true
                        break
                    }
                    vertical[0].performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 300f) }
                    waitForIdle()
                }
                assertTrue("No stats text layouts inspected", checkedText.isNotEmpty())
                assertTrue("Could not reach the end of Stats", reachedEnd)
                val missing = chartIds.map { "stats-chart:$it" }.filterNot(seen::contains)
                if (missing.isNotEmpty()) problems += "Redesigned charts unavailable at 320 dp: $missing"
                assertTrue("Stats at 320 dp / 200% ($language):\n${problems.joinToString("\n")}", problems.isEmpty())
            }
        } finally {
            RuntimeEnvironment.setFontScale(original)
        }
    }

    private fun calendarTags() = (119..153).map { "stats-cal:${launch.plusDays(it.toLong())}" }

    private fun bars() = (bucketIds.map { "stats-bar:time:$it" }.zip(bucketCounts) +
        Tier.entries.map { "stats-bar:endless:${it.name}" }.zip(endlessCounts) +
        bloomScores.mapIndexed { i, score -> "stats-bar:bloom:$i" to score }).toMap()

    private fun SemanticsNode.barLength() = if (tag.orEmpty().startsWith("stats-bar:endless:")) size.width else size.height

    private fun assertProportional(chart: String, values: List<Int>, dimensions: List<Int>) {
        val maxLength = dimensions.max()
        assertTrue("$chart must have visible bars", maxLength > 0)
        for ((value, actual) in values.zip(dimensions)) {
            val expected = maxLength * value.toFloat() / values.max()
            assertTrue("$chart value $value: expected ${expected}px, found ${actual}px",
                abs(actual - expected) <= maxOf(1f, .02f * expected))
        }
    }

    private fun assertGrid(nodes: List<SemanticsNode>, columns: Int) {
        val rows = nodes.chunked(columns)
        for (row in rows) {
            val centers = row.map { it.boundsInWindow.center }
            assertTrue("Grid row is out of order or misaligned: $centers", centers.zipWithNext().all { (a, b) ->
                a.x < b.x && abs(a.y - b.y) <= 1f
            })
        }
        for ((above, below) in rows.zipWithNext()) {
            assertTrue("Grid columns are out of order or misaligned", above.zip(below).all { (a, b) ->
                val top = a.boundsInWindow.center
                val bottom = b.boundsInWindow.center
                top.y < bottom.y && abs(top.x - bottom.x) <= 1f
            })
        }
    }

    private fun ComposeUiTest.requireStatsTags(found: Map<String, SemanticsNode>, expected: Collection<String>) {
        val missing = expected.filterNot(found::containsKey)
        assertTrue("Missing stats elements (${missing.size}): ${missing.take(6)}. Screen text: ${texts()}", missing.isEmpty())
    }

    private val SemanticsNode.tag get() = config.getOrNull(SemanticsProperties.TestTag)
    private fun SemanticsNode.texts(): List<String> =
        config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + children.flatMap { it.texts() }

    private fun ComposeUiTest.texts() = onRoot(useUnmergedTree = true).fetchSemanticsNode().texts()
    private fun ComposeUiTest.tag(name: String) = onNodeWithTag(name, useUnmergedTree = true)
    private fun ComposeUiTest.await(name: String) =
        waitUntilAtLeastOneExists(hasTestTag(name), timeoutMillis = 10_000, useUnmergedTree = true)

    private fun ComposeUiTest.taggedStats() = onAllNodes(SemanticsMatcher("Stats element tag") {
        it.tag?.startsWith("stats-") == true
    }, useUnmergedTree = true).fetchSemanticsNodes().associateBy { requireNotNull(it.tag) }

    private fun ComposeUiTest.enterStats(app: Fixture, language: String) {
        app.open("home", language)
        await("stats")
        tag("stats").performClick()
        await("stats-screen")
    }

    private fun Fixture.enterStats(language: String = "en") = ui.enterStats(this, language)

    private inner class Fixture(val ui: AndroidComposeUiTest<ComponentActivity>, val engine: Engine, val prefs: SharedPreferences,
                                val bloom: SharedPreferences, val remount: () -> Unit) {
        private val shape = (0..4).flatMap { listOf(Cell(2, it), Cell(it, 2)) }.toSet()
        val code = ShareCode.encode(shape, 1)
        val customShape = JSONArray(shape.map { it.r * 16 + it.c }).toString()
        val customLevel by lazy { (engine.custom(shape, 1) as CustomResult.Filled).level.encode() }
        lateinit var view: View
        var navBottom = 0

        fun open(route: String, language: String? = "en", seed: (SharedPreferences.Editor) -> Unit = {}) {
            val edit = prefs.edit().currentTestInstall().putString("game-language", language)
            val prefix = if (language == "ru") "ru:" else ""
            if (route == "home") edit.remove("${prefix}active-board") else edit.putString("${prefix}active-board", route)
            seed(edit)
            check(edit.commit())
            remount()
        }

        fun seedBloomEnd() {
            val stage = "[1,\"START\",\"cats\",[[\"cat\",0,0,0]],[],[],[],[\"cat\"],0,0]"
            val ended = "[1,$stage,0,0,0,1000,0,[],[],0,\"\",0,1000,1000,1000,[],1,false]"
            check(bloom.edit().putString("bloom-run", ended).commit())
        }

        fun seedStats(language: String) {
            val prefix = if (language == "ru") "ru:" else ""
            val resultDays = (0..87).toList() + completed
            val edit = prefs.edit()
            for ((name, days) in listOf("played" to (resultDays + playedOnly), "completed" to completed, "clean" to clean)) {
                edit.putStringSet("${prefix}daily:$name", days.map(Int::toString).toSet())
            }
            val limits = listOf(0 to 59, 60 to 119, 120 to 179, 180 to 299, 300 to 599, 600 to 720)
            val seconds = bucketCounts.zip(limits).flatMap { (n, range) -> List(n - 1) { range.first } + range.second }
            assertEquals("One result per seeded solve", resultDays.size, seconds.size)
            for ((day, time) in resultDays.zip(seconds)) edit.putString("${prefix}result:daily:$day", "[$time,0]")
            for ((tier, count) in Tier.entries.zip(endlessCounts)) edit.putInt("${prefix}index:${tier.name}", count)
            check(edit.commit())
            val top = bloomScores.mapIndexed { i, score -> score to statsDate.minusDays(9L - i) }.sortedByDescending { it.first }
            val records = JSONArray(top.map { (score, date) -> JSONArray(listOf(score, date.toString())) })
            check(bloom.edit().putString("${prefix}bloom-top", records.toString()).commit())
        }
    }

    private fun withApp(date: LocalDate = statsDate, language: String = "en",
                        test: AndroidComposeUiTest<ComponentActivity>.(Fixture) -> Unit) {
        runAndroidComposeUiTest<ComponentActivity> {
            val host = requireNotNull(activity)
            runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
            val engine = host.assets.readEngine(language)
            val prefs = host.getSharedPreferences("wordwisp", Context.MODE_PRIVATE)
            val bloom = host.getSharedPreferences("wordwisp-bloom", Context.MODE_PRIVATE)
            check(prefs.edit().clear().putString("game-language", language)
                .putBoolean("sound", false).putBoolean("haptics", false).commit())
            check(bloom.edit().clear().commit())
            val generation = mutableIntStateOf(0)
            val app = Fixture(this, engine, prefs, bloom) { runOnIdle { generation.intValue++ } }
            setContent {
                val view = LocalView.current
                val inset = ComposeInsets.navigationBars.getBottom(LocalDensity.current)
                SideEffect { app.view = view; app.navBottom = inset }
                key(generation.intValue) {
                    App(engine, prefs, today = { date }, now = { 1_000L }, monotonic = { 1_000L }, bootCount = { 1 })
                }
            }
            test(app)
        }
    }
}
