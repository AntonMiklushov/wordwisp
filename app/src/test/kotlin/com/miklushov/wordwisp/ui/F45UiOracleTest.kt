package com.miklushov.wordwisp.ui

import com.miklushov.wordwisp.engine.Tier
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Insets
import android.view.View
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.WindowInsets as ComposeInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w360dp-h640dp-port-notnight-mdpi")
class F45UiOracleTest {
    @Test fun archiveSolveMarksCalendarComplete() = dailyCalendar(fromArchive = true)

    @Test fun dailySolvedAfterMidnightMarksCalendarComplete() = dailyCalendar(fromArchive = false)

    private fun dailyCalendar(fromArchive: Boolean) = withApp { fixture ->
        if (fromArchive) {
            runOnIdle { fixture.day.value = launchDate.plusDays(1) }
            tap("archive")
            tap("archive:1")
        } else tap("daily")
        await("wheel")
        if (!fromArchive) runOnIdle { fixture.day.value = launchDate.plusDays(1) }
        solve(fixture.level)
        tap("home")
        stats()
        assertEquals("Both routes count the solve", "1", tile("completed"))
        assertEquals("Both routes count as played", "1", tile("played"))
        for (id in listOf("streak", "best-streak")) {
            assertEquals("$id excludes off-date solves", "0", tile(id))
        }
        assertTrue(chart("time"), chart("time").contains("<1: 1, 1–2: 0, 2–3: 0, 3–5: 0, 5–10: 0, 10+: 0"))
        tag("stats-cal:$launchDate").assertExists()
        val cell = node("stats-cal:$launchDate")
        val state = cell.config.getOrNull(SemanticsProperties.StateDescription)
        assertTrue("Solved puzzle has calendar state '$state'", state?.startsWith("Completed") == true)
    }

    @Test fun endlessIncludesTheSolvedLevelBeforeNext() = withApp { fixture ->
        tap(f101Route("tier:EASY"))
        await("wheel")
        val store = ProgressStore(fixture.prefs, "en")
        solve(requireNotNull(store.level("endless:EASY:0")))
        tap("home")
        stats()
        assertTrue("Home is a valid exit from a solved level: ${chart("endless")}", chart("endless").contains("Easy: 1,"))
    }

    @Test fun recordedZeroScoreBloomIsADataPoint() = withApp { fixture ->
        tap("mode:bloom")
        await("hp")
        runOnIdle { fixture.now.longValue += 151_000 }
        await("bloom-result")
        assertEquals("0", node("score").texts().first())
        tap("home")
        stats()
        assertEquals("Bloom · Medium. 0", chart("bloom"))
        tag("stats-empty:bloom").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "ru-rRU-w320dp-h844dp-port-notnight-mdpi")
    fun russianLargeEndlessAndSingleBloom() = withApp("ru", 2f, seed = {
        it.putInt("ru:index:EASY", 10_000).putInt("ru:index:MEDIUM", 5_000).putInt("ru:index:HARD", 1)
            .putString("ru:bloom-top", "[[25,\"2026-11-30\"]]")
    }) { fixture ->
        stats()
        for (name in listOf("time", "endless", "bloom")) {
            tag("stats-chart:$name").performScrollTo()
            val id = onNodeWithTag("stats-chart:$name").fetchSemanticsNode().id
            val descriptions = runOnIdle {
                val provider = fixture.view.accessibilityNodeProvider
                val root = requireNotNull(provider.createAccessibilityNodeInfo(id))
                // Compose can expose a merged description on a virtual child.
                val getChildId = AccessibilityNodeInfo::class.java.getMethod("getChildId", Int::class.javaPrimitiveType)
                val getVirtualId = AccessibilityNodeInfo::class.java.getMethod("getVirtualDescendantId", Long::class.javaPrimitiveType)
                val children = (0 until root.childCount).mapNotNull { i ->
                    val packedId = getChildId.invoke(root, i)
                    provider.createAccessibilityNodeInfo(getVirtualId.invoke(null, packedId) as Int)
                }
                (listOf(root) + children).mapNotNull { it.contentDescription?.toString() }
            }
            println("$name Android descriptions: $descriptions")
            assertEquals("$name Android accessibility descriptions", listOf(chart(name)), descriptions)
        }
        tag("stats-chart:endless").performScrollTo()
        val medium = node("stats-bar:endless:MEDIUM").size.width
        val easy = node("stats-bar:endless:EASY").size.width
        assertEquals(easy / 2.0, medium.toDouble(), 1.0)
        assertEquals(1, node("stats-bar:endless:HARD").size.width)
        assertTrue(chart("endless").contains("Лёгкий: 10000, Средний: 5000, Сложный: 1, Эксперт: 0"))
        for (value in listOf("10000", "5000")) {
            val text = onNodeWithText(value, useUnmergedTree = true)
            text.assertIsDisplayed()
            val layouts = mutableListOf<TextLayoutResult>()
            text.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertEquals(1, layouts.single().lineCount)
            assertFalse(layouts.single().hasVisualOverflow)
        }
        tag("stats-chart:bloom").performScrollTo()
        assertEquals("Расцвет · Средний. 25", chart("bloom"))
        assertEquals("25", node("stats-bloom-best").texts().single())
        val bar = node("stats-bar:bloom:0").size
        assertTrue("A single Bloom bar should be vertical, measured ${bar.width}×${bar.height}", bar.width < bar.height)
    }

    @Test fun statsStopsRequestingFrames() = withApp { _ ->
        tap("stats")
        await("stats-screen")
        tag("stats-chart:time").assertExists()
        mainClock.advanceTimeBy(2_000)
        mainClock.autoAdvance = false
        val recomposers = Recomposer.runningRecomposers.value
        assertTrue(recomposers.isNotEmpty())
        val before = recomposers.sumOf { it.changeCount }
        var pending = 0
        repeat(63) {
            if (recomposers.any { it.hasPendingWork }) pending++
            mainClock.advanceTimeByFrame()
            runOnUiThread { mainClock.scheduler.runCurrent() }
        }
        val changes = recomposers.sumOf { it.changeCount } - before
        println("Stats after +2 s, 63 frames: $changes recompositions, $pending pending samples")
        assertEquals(0L, changes)
        assertEquals(0, pending)
    }

    @Test fun customImeWithGestureNavigation() = checkCustomIme(24, 300, 640)
    @Test fun customImeWithThreeButtonNavigation() = checkCustomIme(48, 324, 640)

    @Test
    @Config(qualifiers = "en-rUS-w640dp-h360dp-land-notnight-mdpi")
    fun customImeInLandscape() = checkCustomIme(24, 220, 360)

    @Test fun customImeKeepsImportUsableWithLargeTextAndEditorErrors() = withApp(fontScale = 2f) { fixture ->
        tap(f101Route("mode:custom"))
        await("code-input")
        applyInsets(fixture, nav = 48, ime = 0)
        for (cell in listOf("ecell:0:0", "ecell:0:1", "ecell:2:4")) tap(cell)
        tag("shape-errors").assertIsDisplayed()
        tap("code-input")
        tag("code-input").assertIsFocused()
        tag("code-input").performTextInput("invalid")
        tap("import")
        tag("code-error").assertIsDisplayed()
        tag("code-input").assertIsFocused()
        applyInsets(fixture, nav = 48, ime = 324)
        assertImeRow(limit = 316)
    }

    private fun checkCustomIme(nav: Int, keyboard: Int, height: Int) = withApp { fixture ->
        tap(f101Route("mode:custom"))
        await("code-input")
        val host = requireNotNull(activity)
        assertEquals(height, runOnIdle { host.window.decorView.height })
        applyInsets(fixture, nav, ime = 0)
        for (name in listOf("code-input", "import", "generate")) {
            assertAbove(name, height - nav)
        }
        tap("code-input")
        tag("code-input").assertIsFocused()
        applyInsets(fixture, nav, ime = keyboard)
        assertImeRow(limit = height - keyboard)
        tag("code-input").performTextInput("wordwisp")
        tag("code-input").assertIsFocused()
        assertImeRow(limit = height - keyboard)
    }

    private fun ComposeUiTest.assertImeRow(limit: Int) {
        val failures = listOf("code-input", "import").mapNotNull { name ->
            runCatching { assertAbove(name, limit) }.exceptionOrNull()?.message
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    private fun ComposeUiTest.assertAbove(name: String, limit: Int) {
        val n = node(name)
        val y = n.positionInWindow.y
        val bottom = y + n.size.height
        val visible = n.boundsInWindow.height
        println("$name: y=$y..$bottom, visible=$visible, limit=$limit")
        assertTrue("$name bounds $y..$bottom, visible=$visible, safe bottom=$limit",
            n.size.height >= 48 && y >= 24 && bottom <= limit && visible >= n.size.height)
    }

    private fun ComposeUiTest.applyInsets(fixture: Fixture, nav: Int, ime: Int) {
        runOnUiThread {
            fixture.view.dispatchApplyWindowInsets(WindowInsets.Builder()
                .setInsets(WindowInsets.Type.statusBars(), Insets.of(0, 24, 0, 0))
                .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, nav))
                .setInsets(WindowInsets.Type.ime(), Insets.of(0, 0, 0, ime))
                .setVisible(WindowInsets.Type.systemBars(), true)
                .setVisible(WindowInsets.Type.ime(), ime > 0)
                .build())
        }
        waitForIdle()
        runOnIdle {
            assertEquals("Compose navigation inset", nav, fixture.nav)
            assertEquals("Compose IME inset", ime, fixture.ime)
        }
    }

    private fun ComposeUiTest.tap(name: String) {
        val target = tag(name)
        val node = target.fetchSemanticsNode()
        if (node.boundsInWindow.height < node.size.height) target.performScrollTo()
        target.performTouchInput { click() }
        mainClock.advanceTimeBy(300)
    }

    private fun ComposeUiTest.stats() {
        tap("stats")
        await("stats-screen")
        mainClock.advanceTimeBy(1_000)
    }

    private fun ComposeUiTest.solve(level: Level) {
        for (word in level.words) {
            if (onAllNodes(hasTestTag("result")).fetchSemanticsNodes().isNotEmpty()) break
            val available = level.wheel.indices.map { node("letter:$it").texts().single().lowercase() to it }.toMutableList()
            val slots = word.word.map { ch -> available.removeAt(available.indexOfFirst { it.first == ch.toString() }).second }
            val wheel = tag("wheel")
            val origin = wheel.fetchSemanticsNode().boundsInRoot.topLeft
            val points = slots.map { node("letter:$it").boundsInRoot.center - origin }
            wheel.performTouchInput {
                down(points.first())
                for ((from, to) in points.zipWithNext()) {
                    for (i in 1..4) moveTo(lerp(from, center, i / 4f))
                    for (i in 1..4) moveTo(lerp(center, to, i / 4f))
                }
                up()
            }
        }
        await("result")
    }

    private fun ComposeUiTest.tag(name: String) = onNodeWithTag(name, useUnmergedTree = true)
    private fun ComposeUiTest.node(name: String) = tag(name).fetchSemanticsNode()
    private fun ComposeUiTest.await(name: String) =
        waitUntilAtLeastOneExists(hasTestTag(name), timeoutMillis = 5_000, useUnmergedTree = true)
    private fun SemanticsNode.texts(): List<String> =
        config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + children.flatMap { it.texts() }
    private fun ComposeUiTest.tile(name: String) = node("stats-tile:$name").texts().first()
    private fun ComposeUiTest.chart(name: String) =
        node("stats-chart:$name").config[SemanticsProperties.ContentDescription].single()

    private class Fixture(val prefs: SharedPreferences, val level: Level) {
        val day = mutableStateOf(launchDate)
        val now = mutableLongStateOf(10_000L)
        lateinit var view: View
        var nav = 0
        var ime = 0
    }

    private fun withApp(
        language: String = "en", fontScale: Float = 1f, seed: (SharedPreferences.Editor) -> Unit = {},
        test: AndroidComposeUiTest<ComponentActivity>.(Fixture) -> Unit,
    ) = runAndroidComposeUiTest<ComponentActivity> {
        val host = requireNotNull(activity)
        runOnUiThread { host.enableEdgeToEdge() }
        val engine = host.assets.readEngine(language)
        val prefs = host.getSharedPreferences("f45-player", Context.MODE_PRIVATE)
        check(prefs.edit().clear().putString("game-language", language).putBoolean("sound", false)
            .putBoolean("haptics", false).also(seed).commit())
        val fixture = Fixture(prefs, engine.daily(Tier.MEDIUM, 0))
        setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, fontScale)
            ) {
                val nav = ComposeInsets.navigationBars.getBottom(LocalDensity.current)
                val ime = ComposeInsets.ime.getBottom(LocalDensity.current)
                val view = LocalView.current
                SideEffect {
                    fixture.view = view
                    fixture.nav = nav
                    fixture.ime = ime
                }
                App(engine, prefs, { fixture.day.value }, { fixture.now.longValue }, { fixture.now.longValue }, { 1 })
            }
        }
        test(fixture)
    }
}
