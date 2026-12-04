package com.miklushov.wordwisp.ui

import android.content.Context
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.ENDLESS_SALT_KEY
import com.miklushov.wordwisp.MainActivity
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.engine.Cell
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
import java.io.InputStream
import java.time.LocalDate
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers.ClassParameter

private const val TEST_ENDLESS_SALT = 1L
private val launch = LocalDate.of(2026, 11, 30)
private val engineAssets = listOf("lexicon.bin", "certified.bin", "dailies.bin")

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
class AppShellTest {
    @Test
    @Config(shadows = [BootEngineShadow::class], instrumentedPackages = ["com.miklushov.wordwisp.engine"])
    fun activityShowsLoadingWhileBuildingRealEngineOffMainThenOpensHome() {
        check(RuntimeEnvironment.getApplication().getSharedPreferences("wordwisp", Context.MODE_PRIVATE)
            .edit().putString(LANGUAGE_KEY, "en").putLong(ENDLESS_SALT_KEY, TEST_ENDLESS_SALT).commit())
        val gate = CountDownLatch(1)
        BootEngineShadow.builds.clear()
        BootEngineShadow.gate = gate
        try {
            runAndroidComposeUiTest<MainActivity> {
                waitUntil(timeoutMillis = 5_000) { BootEngineShadow.builds.isNotEmpty() }
                val boot = BootEngineShadow.builds.first()
                assertFalse("The engine constructor ran on main", boot.onMain)
                tag("loading").assertIsDisplayed()
                gate.countDown()
                waitUntilAtLeastOneExists(hasTestTag("daily"), timeoutMillis = 10_000)
                assertHome()
                tag("loading").assertDoesNotExist()
                val assets = requireNotNull(activity).assets
                for ((name, bytes) in engineAssets.zip(boot.assets)) {
                    assertTrue("Engine boot did not use bundled $name", assets.open(name).use { it.readBytes() }.contentEquals(bytes))
                }
                openPuzzle(f101Route("tier:EASY"))
                tag("wheel").assertIsDisplayed()
            }
        } finally {
            gate.countDown()
            BootEngineShadow.gate = null
        }
    }

    @Test fun launchDayClampsAndTheSameDateReopensTheSameDaily() = withApp(launch.minusDays(2)) { shell ->
        val first = shell.engine.daily(0)
        assertHome()
        assertDailyCard(1, "Mon")
        assertClickableTargets()
        openPuzzle("daily")
        assertBoard(first)
        backToHome()

        shell.restart(launch)
        assertDailyCard(1, "Mon")
        repeat(2) {
            openPuzzle("daily")
            assertBoard(first)
            backToHome()
        }
        shell.restart(launch.plusDays(1))
        assertDailyCard(2, "Tue")
        openPuzzle("daily")
        assertBoard(shell.engine.daily(1))
        backToHome()
        click("archive")
        tag("archive:1").assertIsDisplayed()
        tag("archive:2").assertDoesNotExist()
        backToHome()
    }

    @Test fun endlessResumesProgressAndKeepsIndependentTierIndicesAcrossAppRestart() = withApp { shell ->
        val easy0 = shell.engine.endless(Tier.EASY, 0, TEST_ENDLESS_SALT)
        val easy1 = shell.engine.endless(Tier.EASY, 1, TEST_ENDLESS_SALT)
        val medium0 = shell.engine.endless(Tier.MEDIUM, 0, TEST_ENDLESS_SALT)
        openPuzzle(f101Route("tier:EASY"))
        assertBoard(easy0)
        val first = easy0.words.first { !easy0.reveal.containsAll(it.cells()) }
        drag(first.word, easy0)
        assertBoard(easy0, easy0.reveal.toSet() + first.cells())
        val hinted = hint(easy0)
        val progress = easy0.reveal.toSet() + first.cells() + hinted
        backToHome()
        openPuzzle(f101Route("tier:EASY"))
        assertBoard(easy0, progress)

        shell.restart()
        awaitBoard()
        assertBoard(easy0, progress)
        backToHome()
        openPuzzle(f101Route("tier:EASY"))
        assertBoard(easy0, progress)
        solve(easy0)
        tag("result").assertIsDisplayed()
        assertClickableTargets()
        openPuzzle("next")
        assertBoard(easy1)
        backToHome()
        openPuzzle(f101Route("tier:MEDIUM"))
        assertBoard(medium0)
        backToHome()
        assertEquals(Stats(0, 0, 0, 0), stats())
        backToHome()
        shell.restart()
        assertHome()
        openPuzzle(f101Route("tier:EASY"))
        assertBoard(easy1)
    }

    @Test fun dailyHistoryShareAndArchiveApplyLocalDateAndHintRules() = withApp { shell ->
        val first = shell.engine.daily(0)
        val firstWord = first.words.first()
        openPuzzle("daily")
        drag(firstWord.word, first)
        shell.restart()
        awaitBoard()
        assertBoard(first, first.reveal.toSet() + firstWord.cells())
        backToHome()
        val started = stats()
        assertEquals(1, started.played)
        assertEquals(0, started.completed)
        backToHome()
        openPuzzle("daily")
        solve(first)
        assertShare(first, 1, "Mon", 0, 1)
        assertClickableTargets()
        backToHome()

        val second = shell.engine.daily(1)
        shell.restart(launch.plusDays(1))
        openPuzzle("daily")
        solve(second)
        backToHome()
        assertEquals(Stats(2, 2, 2, 2), stats())
        backToHome()

        val third = shell.engine.daily(2)
        shell.restart(launch.plusDays(2))
        openPuzzle("daily")
        // Owner decision 2026-12-02: a Daily has no hints, so every Daily solve is clean.
        tag("hint").assertDoesNotExist()
        val bonus = bonusWord(shell.engine, third)
        drag(bonus, third)
        solve(third)
        assertShare(third, 3, "Wed", 1, 3)
        backToHome()
        assertEquals(Stats(3, 3, 3, 3), stats())
        backToHome()

        shell.restart(launch.plusDays(4))
        val missed = stats()
        assertEquals(Stats(3, 3, 0, 3), missed)
        backToHome()
        click("archive")
        for (number in 1..4) tag("archive:$number").assertIsDisplayed()
        tag("archive:5").assertDoesNotExist()
        openPuzzle("archive:4")
        tag("hint").assertDoesNotExist()
        val archived = shell.engine.daily(3)
        assertBoard(archived)
        solve(archived)
        tag("result").assertIsDisplayed()
        backToHome()
        val afterArchive = stats()
        assertEquals(missed.copy(played = afterArchive.played, completed = afterArchive.completed), afterArchive)
        backToHome()
    }

    @Test fun settingsPersistAndTapModeSupportsUndoSubmitAndDragging() = withApp { shell ->
        click("settings")
        tag("settings-screen").assertIsDisplayed()
        assertClickableTargets()
        val toggles = listOf("tapMode", "sound", "haptics")
        val initial = toggles.associateWith { toggle(it) }
        for (name in toggles) {
            click("setting:$name")
            assertEquals("$name changes on click", !initial.getValue(name), toggle(name))
        }
        val persisted = toggles.associateWith { toggle(it) }
        val themeOptions = setOf("system", "light", "dark")
        assertTrue(theme() in themeOptions)
        for (option in themeOptions - theme()) selectTheme(option)
        val persistedTheme = theme()
        click("licences")
        tag("notices").assertIsDisplayed()
        val notices = label("notices")
        for (term in listOf("SCOWL", "Google Books", "CC BY", "SIL Open Font License", "GPL")) {
            assertTrue("Notices missing $term: $notices", term in notices)
        }
        backToHome()

        shell.restart()
        click("settings")
        assertEquals(persisted, toggles.associateWith { toggle(it) })
        assertEquals(persistedTheme, theme())
        if (!toggle("tapMode")) click("setting:tapMode")
        backToHome()
        openPuzzle("daily")
        val level = shell.engine.daily(0)
        // Tap mode: tap a word, undo its last letter by tapping it again, re-add it, submit; then drag another.
        val (tapped, dragged) = level.words.filter { !level.reveal.containsAll(it.cells()) }.take(2)
        val slots = slots(tapped.word, level)
        for (slot in slots + slots.last() + slots.last()) tag("letter:$slot").performTouchInput { click() }
        assertBoard(level)
        click("submit")
        val afterTap = level.reveal.toSet() + tapped.cells()
        assertBoard(level, afterTap)
        drag(dragged.word, level)
        assertBoard(level, afterTap + dragged.cells())
        backToHome()
    }

    /** The first bonus word spelled by distinct wheel slots, found by brute force (data-independent). */
    private fun bonusWord(engine: Engine, level: Level): String {
        fun spell(prefix: String, left: String): Sequence<String> = sequence {
            if (prefix.length >= 3) yield(prefix)
            if (prefix.length < 5) for (i in left.indices) yieldAll(spell(prefix + left[i], left.removeRange(i, i + 1)))
        }
        return spell("", level.wheel.lowercase()).first { engine.classify(level, it, emptySet()) == Trace.Bonus }
    }

    private data class Shell(val engine: Engine, val restart: (LocalDate) -> Unit, val date: () -> LocalDate) {
        fun restart() = restart(date())
    }

    private fun withApp(date: LocalDate = launch, test: AndroidComposeUiTest<ComponentActivity>.(Shell) -> Unit) {
        runAndroidComposeUiTest<ComponentActivity> {
            val host = requireNotNull(activity)
            runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
            val prefs = host.getSharedPreferences("app-shell-oracle", Context.MODE_PRIVATE)
            check(prefs.edit().clear().putString(LANGUAGE_KEY, "en")
                .putLong(ENDLESS_SALT_KEY, TEST_ENDLESS_SALT).commit())
            val assets = engineAssets.map { host.assets.open(it).use(InputStream::readBytes) }
            val engine = Engine(assets[0], assets[1], assets[2])
            val mounted = mutableStateOf(true)
            var today = date
            setContent { if (mounted.value) App(engine = engine, prefs = prefs, today = { today }) }
            test(Shell(engine, restart = { next ->
                runOnIdle { mounted.value = false }
                waitForIdle()
                runOnIdle { today = next; mounted.value = true }
                waitForIdle()
            }, date = { today }))
        }
    }

    private fun ComposeUiTest.tag(name: String) = onNodeWithTag(name, useUnmergedTree = true)
    private fun ComposeUiTest.click(name: String) = tag(name).performClick()

    private fun ComposeUiTest.openPuzzle(name: String) {
        click(name)
        awaitBoard()
    }

    private fun ComposeUiTest.awaitBoard() {
        waitUntilAtLeastOneExists(hasTestTag("grid"), timeoutMillis = 5_000, useUnmergedTree = true)
        waitUntilAtLeastOneExists(hasTestTag("wheel"), timeoutMillis = 5_000, useUnmergedTree = true)
    }

    private fun ComposeUiTest.label(name: String) = tag(name).fetchSemanticsNode().labels().joinToString(" ")

    private fun SemanticsNode.nodes(): List<SemanticsNode> = listOf(this) + children.flatMap { it.nodes() }

    private fun SemanticsNode.labels(): List<String> = nodes().flatMap { node ->
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
            listOfNotNull(node.config.getOrNull(SemanticsProperties.StateDescription))
    }

    private fun ComposeUiTest.assertHome() {
        val tags = listOf("daily", "streak", "archive", "stats", "settings") + if (motionTagExists("difficulty")) listOf("difficulty", "mode:endless") else Tier.entries.map { "tier:${it.name}" }
        for (name in tags) {
            if (!tag(name).isDisplayed()) tag(name).performScrollTo()
            tag(name).assertIsDisplayed()
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.backToHome() {
        val dispatcher = requireNotNull(activity).onBackPressedDispatcher
        runOnUiThread { dispatcher.onBackPressed() }
        assertHome()
    }

    private fun ComposeUiTest.assertDailyCard(number: Int, weekday: String) {
        val daily = label("daily")
        assertTrue(daily, Regex("#$number\\b").containsMatchIn(daily))
        assertTrue(daily, Regex("\\b$weekday\\b").containsMatchIn(daily))
    }

    private fun ComposeUiTest.assertClickableTargets() {
        val minimum = with(density) { 48.dp.toPx() }
        val targets = onAllNodes(hasClickAction(), useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue("The screen has no clickable semantics", targets.isNotEmpty())
        for (node in targets) {
            val bounds = node.touchBoundsInRoot
            val name = node.config.getOrNull(SemanticsProperties.TestTag) ?: node.labels().joinToString(" ")
            assertTrue("$name touch bounds $bounds are smaller than 48 dp", bounds.width >= minimum && bounds.height >= minimum)
        }
    }

    private fun Level.letters(): Map<Cell, String> = words.flatMap { it.cells().zip(it.word.map { c -> c.uppercase() }) }.toMap()
    private fun Cell.tagName() = "cell:$r:$c"

    private fun ComposeUiTest.board(): Map<String, String> {
        val cellTag = SemanticsMatcher("grid cell tag") {
            it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("cell:") == true
        }
        return onAllNodes(cellTag, useUnmergedTree = true).fetchSemanticsNodes().associate { node ->
            node.config[SemanticsProperties.TestTag] to node.nodes().flatMap {
                it.config.getOrNull(SemanticsProperties.Text).orEmpty()
            }.joinToString("")
        }
    }

    private fun ComposeUiTest.assertBoard(level: Level, revealed: Set<Cell> = level.reveal.toSet()) {
        assertEquals(level.wheel.uppercase().toList().sorted(), wheel(level).flatMap { it.toList() }.sorted())
        assertEquals(level.letters().entries.associate { (cell, letter) ->
            cell.tagName() to if (cell in revealed) letter else ""
        }, board())
    }

    private fun ComposeUiTest.wheel(level: Level) = level.wheel.indices.map { i ->
        tag("letter:$i").fetchSemanticsNode().nodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }
            .joinToString("")
    }

    private fun ComposeUiTest.slots(word: String, level: Level): List<Int> {
        val available = wheel(level).mapIndexed { i, letter -> i to letter }.toMutableList()
        return word.uppercase().map { character ->
            val index = available.indexOfFirst { it.second == character.toString() }
            assertTrue("Wheel cannot trace $word at $character: $available", index >= 0)
            available.removeAt(index).first
        }
    }

    private fun ComposeUiTest.drag(word: String, level: Level) {
        val wheelNode = tag("wheel")
        val bounds = wheelNode.fetchSemanticsNode().boundsInRoot
        val centres = slots(word, level).map { tag("letter:$it").fetchSemanticsNode().boundsInRoot.center - bounds.topLeft }
        wheelNode.performTouchInput {
            down(centres.first())
            // Radial segments stay clear of intervening letters on the ring.
            for ((from, to) in centres.zipWithNext()) {
                for (i in 1..4) moveTo(lerp(from, center, i / 4f))
                for (i in 1..4) moveTo(lerp(center, to, i / 4f))
            }
            up()
        }
    }

    private fun ComposeUiTest.solve(level: Level) {
        for (word in level.words) {
            val shown = board()
            if (shown.isEmpty()) break
            if (word.cells().any { shown.getValue(it.tagName()).isEmpty() }) drag(word.word, level)
        }
        waitUntilAtLeastOneExists(hasTestTag("result"), timeoutMillis = 5_000)
        tag("result").assertIsDisplayed()
    }

    private fun ComposeUiTest.hint(level: Level): Cell {
        val before = board()
        f101RevealHint()
        val changed = board().filter { (tag, text) -> before.getValue(tag) != text }
        assertEquals("A hint should reveal exactly one cell", 1, changed.size)
        val cell = level.letters().keys.single { it.tagName() in changed }
        assertEquals("", before.getValue(cell.tagName()))
        assertEquals(level.letters().getValue(cell), changed.getValue(cell.tagName()))
        return cell
    }

    private fun ComposeUiTest.assertShare(level: Level, number: Int, weekday: String, bonus: Int, streak: Int) {
        tag("result").assertIsDisplayed()
        val expected = "Wordwisp #$number · $weekday\n${"🟩".repeat(level.words.size)}  ${level.words.size}/${level.words.size}\n" +
            "+$bonus bonus · streak $streak"
        val descriptions = tag("share").fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        assertTrue("Expected exact share description:\n$expected\nActual:\n$descriptions", expected in descriptions)
    }

    private data class Stats(val played: Int, val completed: Int, val streak: Int, val best: Int)

    private fun ComposeUiTest.stats(): Stats {
        click("stats")
        waitUntilAtLeastOneExists(hasTestTag("stats-screen"), timeoutMillis = 5_000, useUnmergedTree = true)
        tag("stats-screen").assertIsDisplayed()
        fun value(id: String) = tag("stats-tile:$id").fetchSemanticsNode().labels().firstNotNullOf(String::toIntOrNull)
        // Owner decision 2026-12-03: no clean-streak tiles, since every Daily solve is clean.
        for (id in listOf("clean-streak", "best-clean")) tag("stats-tile:$id").assertDoesNotExist()
        return Stats(value("played"), value("completed"), value("streak"), value("best-streak"))
    }

    private fun ComposeUiTest.toggle(name: String): Boolean {
        val node = tag("setting:$name").fetchSemanticsNode()
        val state = node.nodes().firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.ToggleableState) }
        if (state != null) return state == ToggleableState.On
        val labels = node.labels().joinToString(" ")
        val word = Regex("(?i)\\b(on|off|enabled|disabled)\\b").find(labels)?.value?.lowercase()
        return when (word) {
            "on", "enabled" -> true
            "off", "disabled" -> false
            else -> error("Missing toggle state for $name: $labels")
        }
    }

    private fun ComposeUiTest.theme(): String {
        val node = tag("setting:theme").fetchSemanticsNode()
        val pattern = Regex("(?i)\\b(system|light|dark)\\b")
        val selected = node.nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.Selected) == true ||
            it.config.getOrNull(SemanticsProperties.ToggleableState) == ToggleableState.On }
        val labels = (selected ?: node).labels().joinToString(" ")
        return checkNotNull(pattern.find(labels)) { "Missing selected theme: $labels" }.value.lowercase()
    }

    private fun ComposeUiTest.selectTheme(target: String) {
        repeat(3) {
            if (theme() == target) return
            val option = hasText(target, ignoreCase = true) and hasClickAction()
            if (onAllNodes(option).fetchSemanticsNodes().size == 1) onNode(option).performClick()
            else {
                click("setting:theme")
                if (theme() != target && onAllNodes(option).fetchSemanticsNodes().size == 1) onNode(option).performClick()
            }
        }
        assertEquals(target, theme())
    }
}

@Implements(Engine::class, isInAndroidSdk = false)
class BootEngineShadow {
    @RealObject private lateinit var engine: Engine

    @Implementation
    protected fun __constructor__(lexicon: ByteArray, certified: ByteArray, dailies: ByteArray) {
        val onMain = Looper.myLooper() == Looper.getMainLooper()
        builds.add(Build(onMain, listOf(lexicon, certified, dailies)))
        if (!onMain) check(gate?.await(15, TimeUnit.SECONDS) != false) { "Timed out waiting for loading assertion" }
        Shadow.invokeConstructor(Engine::class.java, engine, ClassParameter.from(ByteArray::class.java, lexicon),
            ClassParameter.from(ByteArray::class.java, certified), ClassParameter.from(ByteArray::class.java, dailies))
    }

    data class Build(val onMain: Boolean, val assets: List<ByteArray>)

    companion object {
        val builds = ConcurrentLinkedQueue<Build>()
        @Volatile var gate: CountDownLatch? = null
    }
}
