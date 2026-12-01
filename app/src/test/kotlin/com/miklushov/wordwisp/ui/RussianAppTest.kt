package com.miklushov.wordwisp.ui

import android.content.Context
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.miklushov.wordwisp.MainActivity
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w450dp-h1100dp-port-notnight-mdpi")
class RussianAppTest {
    @Test fun a1FirstLaunchRussianOpensCyrillicDailyAndEndless() = withRussianApp { store ->
        val contents = mutableListOf<String>()
        for ((mode, tag) in listOf("Daily" to "daily", "Endless" to "tier:EASY")) {
            openPuzzle(tag)
            val wheel = letters("letter:").joinToString("")
            val saved = runOnIdle { store.activeRoute()?.let(store::level) }
            checkNotNull(saved) { "$mode never stored the board opened by MainActivity" }
            motionTag("hint").performClick()
            waitForIdle()
            val revealed = letters("cell:").filter(String::isNotBlank)
            val words = saved.words.map { it.word }
            if (!foldedCyrillic.matches(wheel) || words.isEmpty() || words.any { !foldedCyrillic.matches(it) }
                || revealed.isEmpty() || revealed.any { !foldedCyrillic.matches(it) }) {
                contents += "$mode wheel=$wheel grid=$words visible=$revealed"
            }
            runOnUiThread { requireNotNull(activity).onBackPressedDispatcher.onBackPressed() }
            await("home-screen")
            waitForIdle()
        }
        assertTrue("Русский must open Cyrillic puzzles. ${contents.joinToString()}", contents.isEmpty())
    }

    @Test fun a2RussianNounRuleIsShownBeforeTracing() = withRussianApp {
        if (!motionTagExists("rule-hint")) openPuzzle("daily")
        val hint = motionTag("rule-hint")
        assertTrue("No rule-hint on Russian home or first Daily puzzle", motionTagExists("rule-hint"))
        hint.assertIsDisplayed()
        val rule = Regex("существительные\\s+в\\s+начальной\\s+форме", RegexOption.IGNORE_CASE)
        assertTrue("rule-hint must teach ‘существительные в начальной форме’", rule.containsMatchIn(hint.labels()))
    }

    @Test fun a3TracingRussianInflectionListsTheBonusAndIncrementsTheCounter() = withRussianApp(seed = { store ->
        // A saved board makes КОТА traceable regardless of the first generated wheel.
        val level = Level(Tier.HARD, "карточка", "карточка",
            listOf(Placed("карточка", 0, 0, 0), Placed("кот", 0, 0, 1)), emptyList(), emptyList(), 0.0, 0, 0)
        val route = "endless:HARD:0"
        store.rememberLevel(route, level, route)
    }) {
        await("wheel")
        waitForIdle()
        val inGame = hasAnyAncestor(hasTestTag("game"))
        onNode(hasText("0") and inGame, useUnmergedTree = true).assertIsDisplayed()
        motionTrace("КОТА")
        waitForIdle()
        assertTrue("Tracing КОТА must increment the bonus counter from 0 to 1",
            onAllNodes(hasText("1") and inGame, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        motionTag("bonus words").performClick()
        onNodeWithText("КОТА", ignoreCase = true, useUnmergedTree = true).assertIsDisplayed()
    }

    private fun withRussianApp(
        seed: (ProgressStore) -> Unit = {},
        test: AndroidComposeUiTest<MainActivity>.(ProgressStore) -> Unit,
    ) {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("wordwisp", Context.MODE_PRIVATE)
        check(prefs.edit().clear().putBoolean("sound", false).putBoolean("haptics", false).commit())
        val store = ProgressStore(prefs, "ru")
        seed(store)
        val launch = LocalDate.of(2026, 11, 30).atTime(12, 0).atZone(ZoneId.systemDefault())
        SystemClock.setCurrentTimeMillis(launch.toInstant().toEpochMilli())
        runAndroidComposeUiTest<MainActivity> {
            motionTag("lang:ru").assertIsDisplayed().assertTextEquals("Русский").performClick()
            // A seeded active board opens directly; otherwise first launch shows the tutorial.
            fun shown(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            waitUntil(timeoutMillis = 10_000) { shown("tutorial-close") || shown("wheel") }
            if (shown("tutorial-close")) closeTutorial()
            test(store)
        }
    }

    private fun ComposeUiTest.openPuzzle(tag: String) {
        await(tag)
        waitForIdle()
        motionTag(tag).performScrollTo().performClick()
        await("wheel")
        waitForIdle()
        motionTag("grid").assertIsDisplayed()
    }

    private fun ComposeUiTest.await(tag: String) =
        waitUntilAtLeastOneExists(hasTestTag(tag), timeoutMillis = 10_000, useUnmergedTree = true)

    private fun ComposeUiTest.letters(prefix: String) = onAllNodes(SemanticsMatcher("tags starting with $prefix") {
        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true
    }, useUnmergedTree = true).fetchSemanticsNodes().map { node ->
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("") { it.text }
    }

    private fun SemanticsNodeInteraction.labels(): String = generateSequence(listOf(fetchSemanticsNode())) { nodes ->
        nodes.flatMap { it.children }.takeIf { it.isNotEmpty() }
    }.flatten().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().asSequence() }
        .joinToString(" ") { it.text }

    private val foldedCyrillic = Regex("[А-Яа-я]+")
}
