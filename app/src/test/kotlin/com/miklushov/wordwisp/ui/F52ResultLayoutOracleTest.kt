package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.miklushov.wordwisp.ENDLESS_SALT_KEY
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.ShareCode
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F52ResultLayoutOracleTest {
    private val engines by lazy {
        listOf("en", "ru").associateWith(RuntimeEnvironment.getApplication().assets::readEngine)
    }

    @Test fun resultActionsFitAndStayPinnedAcrossWindowAndFontSizes() = watchdog("F52 result", 600) {
        val errors = mutableListOf<String>()
        var checked = 0
        for (height in listOf(400, 640, 900)) for (scale in listOf(1f, 1.5f, 2f)) {
            withWindow(height, scale) { host, engines ->
                val cases = listOf("en", "ru").flatMap { language ->
                    listOf("daily", "endless", "custom").flatMap { mode ->
                        listOf(0, 2, 30).map { count ->
                            seedResult(host, engines.getValue(language), language, mode, count)
                        }
                    }
                }
                val selected = mutableIntStateOf(0)
                setContent { key(selected.intValue) { showApp(cases[selected.intValue], engines) } }
                for ((index, fixture) in cases.withIndex()) {
                    runOnIdle { selected.intValue = index }
                    try {
                        awaitResult()
                        val initial = actionBounds(fixture.action)
                        val section = motionTag("result-bonus")
                        if (fixture.words.isEmpty()) {
                            section.assertDoesNotExist()
                        } else {
                            section.assertExists()
                            val row = onNode(hasTestTag("result-bonus-word") and hasText(fixture.words.last()),
                                useUnmergedTree = true)
                            val title = titleBounds(fixture)
                            assertTrue("Bonus section extends above the title",
                                section.getUnclippedBoundsInRoot().top.value >= title.bottom)
                            if (scale <= 1.3f || motionTagExists("page-dots"))
                                checkPages(fixture.words, "result-bonus-word", scale > 1.3f)
                            else row.performScrollTo().assertIsDisplayed()
                            assertEquals("Buttons moved while reading bonuses", initial, actionBounds(fixture.action))
                        }
                        if (height == 640 && scale == 1f && fixture.mode == "daily" && fixture.words.size == 2) {
                            motionTag("home").performClick()
                            waitUntilAtLeastOneExists(hasTestTag("home-screen"), timeoutMillis = 10_000)
                            motionTag("daily").performClick()
                            awaitResult()
                            val reopened = onAllNodesWithTag("result-bonus-word", useUnmergedTree = true)
                                .fetchSemanticsNodes().map { it.config[SemanticsProperties.Text].single().text }
                            assertEquals("Reopening a solved Daily keeps its found bonus words", fixture.words, reopened)
                        }
                        checked++
                    } catch (failure: AssertionError) {
                        errors += "${height}dp @ ${scale}x ${fixture.language}/${fixture.mode}/${fixture.words.size}: ${failure.message}"
                    }
                }
            }
        }
        println("Result action matrix: $checked passed, ${errors.size} failed (162 cases)")
        assertTrue(errors.joinToString("\n"), errors.isEmpty())
        assertEquals(162, checked)
    }

    private fun ComposeUiTest.actionBounds(primary: String): List<Rect> {
        val page = motionTag("result").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val section = onAllNodesWithTag("result-bonus", useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()
        val actions = listOf("home", primary).map { tag ->
            val node = motionTag(tag).assertIsDisplayed().assertHasClickAction().fetchSemanticsNode()
            val bounds = node.boundsInRoot
            assertTrue("$tag $bounds is clipped or outside $page (measured size ${node.size})",
                bounds.width >= node.size.width - 1 && bounds.height >= node.size.height - 1 &&
                    bounds.left >= page.left && bounds.right <= page.right &&
                    bounds.top >= page.top && bounds.bottom <= page.bottom)
            if (section != null && section.boundsInRoot.height > 0) {
                assertTrue("$tag $bounds overlaps bonus section ${section.boundsInRoot}",
                    bounds.top >= section.boundsInRoot.bottom)
            }
            bounds
        }
        assertTrue("Home and $primary overlap: $actions", !actions[0].overlaps(actions[1]))
        assertTrue("Home leaves the bottom half: "+actions[0], actions[0].center.y >= page.center.y)
        assertTrue("$primary is away from the bottom edge: ${actions[1]} in $page", page.bottom - actions[1].bottom <= 24)
        return actions
    }

    private fun ComposeUiTest.titleBounds(fixture: Fixture) =
        onNode(hasAnyAncestor(hasTestTag("result")) and hasText(if (fixture.language == "ru") "Решено" else "Solved"),
            useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.awaitResult() {
        waitUntilAtLeastOneExists(hasTestTag("result"), timeoutMillis = 10_000, useUnmergedTree = true)
        waitForIdle()
    }

    private fun withWindow(
        height: Int, scale: Float, test: AndroidComposeUiTest<ComponentActivity>.(ComponentActivity, Map<String, Engine>) -> Unit,
    ) {
        val qualifiers = RuntimeEnvironment.getQualifiers()
        val fontScale = RuntimeEnvironment.getFontScale()
        RuntimeEnvironment.setQualifiers("en-rUS-w320dp-h${height}dp-port-notnight-mdpi")
        RuntimeEnvironment.setFontScale(scale)
        try {
            runAndroidComposeUiTest<ComponentActivity> {
                val host = requireNotNull(activity)
                runOnIdle {
                    assertEquals(320, host.window.decorView.width)
                    assertEquals(height, host.window.decorView.height)
                    assertEquals(scale, host.resources.configuration.fontScale, .001f)
                }
                test(host, engines)
            }
        } finally {
            RuntimeEnvironment.setQualifiers(qualifiers)
            RuntimeEnvironment.setFontScale(fontScale)
        }
    }

    internal data class Fixture(
        val prefs: SharedPreferences, val language: String, val mode: String,
        val words: List<String>, val action: String, val date: LocalDate,
    )

    @Composable
    private fun showApp(fixture: Fixture, engines: Map<String, Engine>) {
        App(fixture.prefs, today = { fixture.date }) { Result.success(engines.getValue(it)) }
    }

    private fun preferences(host: Context, language: String, name: String) =
        host.getSharedPreferences("f52-$language-$name", Context.MODE_PRIVATE).also { prefs ->
            check(prefs.edit().clear().putBoolean("yo", false).currentTestInstall().putString(LANGUAGE_KEY, language).putLong(ENDLESS_SALT_KEY, 1L)
                .putBoolean("sound", false).putBoolean("haptics", false).commit())
        }

    internal fun seedResult(host: Context, engine: Engine, language: String, mode: String, count: Int): Fixture {
        val prefs = preferences(host, language, "$mode-$count")
        val store = ProgressStore(prefs, language)
        val daily = if (language == "en") 10 else 2
        // Find a generated wheel with enough listed bonuses for the long-list fixtures.
        val (day, level, bonuses) = (daily..daily + 120).asSequence().map { day ->
            val level = engine.daily(Tier.MEDIUM, day)
            val bonuses = spellings(level.wheel).distinct()
                .filter { engine.classify(level, it, emptySet()) == Trace.Bonus }
                .take(if (count < 0) Int.MAX_VALUE else count).map(String::uppercase).toList()
            Triple(day, level, bonuses)
        }.first { if (count < 0) it.third.size >= 30 else it.third.size == count }
        val shape = level.words.flatMap { it.cells() }.toSet()
        val route = when (mode) {
            "daily", "overlay" -> dailyKey(day, Tier.MEDIUM)
            "endless" -> "endless:${level.tier.name}:0"
            else -> "custom:${ShareCode.encode(shape, seed = 1, language = language)}"
        }
        val action = when (mode) {
            "daily" -> "share"
            "endless" -> "next"
            else -> "share-code"
        }
        check(bonuses.distinct().size == bonuses.size)
        check(bonuses.all { engine.classify(level, it, emptySet()) == Trace.Bonus })
        if (mode != "daily" && mode != "overlay") store.rememberLevel(route, level, route)
        if (mode == "endless") store.rememberLevel("endless:${level.tier.name}:1", level)
        val progress = GameProgress(if (mode == "overlay") emptySet() else shape, bonus = bonuses)
        store.saveProgress(route, progress, route, 65_000)
        if (mode != "overlay") store.finish(route, day = null, now = launchDate, progress = progress, millis = 65_000)
        return Fixture(prefs, language, mode, bonuses, action, launchDate.plusDays(day.toLong()))
    }
    private fun spellings(letters: String, prefix: String = ""): Sequence<String> = sequence {
        if (prefix.length >= 3) yield(prefix)
        for (index in letters.indices) {
            if (letters.indexOf(letters[index]) == index)
                yieldAll(spellings(letters.removeRange(index, index + 1), prefix + letters[index]))
        }
    }

}
