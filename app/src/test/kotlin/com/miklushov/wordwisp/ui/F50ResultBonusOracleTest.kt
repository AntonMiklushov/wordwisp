package com.miklushov.wordwisp.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.test.core.app.ActivityScenario
import com.miklushov.wordwisp.ENDLESS_SALT_KEY
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.MainActivity
import com.miklushov.wordwisp.PROGRESS_PREFS
import com.miklushov.wordwisp.ProgressStore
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
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
class F50ResultBonusOracleTest {
    private val stone = Level(Tier.MEDIUM, "stone", "stone",
        listOf(Placed("stone", 0, 0, 0), Placed("note", 0, 3, 1)),
        emptyList(), emptyList(), 0.0, 0, 0)
    private val stare = stone.copy(wheel = "stare", root = "stare",
        words = listOf(Placed("stare", 0, 0, 0), Placed("seat", 0, 0, 1)))
    private val many = ("ens eon eons nest net nets noes nos nose not notes oes one ones ons onset ose sen sent " +
        "set seton snot son sone sot steno ten tens toe toes").split(' ').map(String::uppercase)
    private val daily = dailyKey(0, Tier.MEDIUM)
    private val endless = "endless:MEDIUM:0"
    private val foundOrder = listOf("TONE", "NEST")
    private val section = "result-bonus"
    private val row = "result-bonus-word"

    @Test fun dailyListsExactlyTheFoundBonusesInUppercaseAndInFindOrder() = withApp(setup = {
        it.rememberLevel(daily, stone)
    }) { store ->
        open("daily")
        solve(stone, foundOrder)
        assertEquals("The player found both bonuses", foundOrder, runOnIdle { store.progress(daily, stone).bonus })
        expectBonus("Daily", foundOrder)
    }

    @Test fun zeroFoundHidesTheSectionWhileOneFoundShowsIt() = withApp(setup = { store ->
        store.rememberLevel(daily, stone)
        store.rememberLevel(endless, stone)
    }) {
        open("daily")
        solve(stone, emptyList())
        motionTag(section).assertDoesNotExist()
        motionTag(row).assertDoesNotExist()

        open("home")
        open(f101Route("tier:MEDIUM"))
        solve(stone, listOf("TONE"))
        expectBonus("One found after verifying the empty result", listOf("TONE"))
    }

    @Test fun crudeBonusIsListedOnTheResult() = withApp(setup = { it.rememberLevel(daily, stare) }) { store ->
        open("daily")
        solve(stare, listOf("ARSE", "EAST"))
        val saved = runOnIdle { store.progress(daily, stare) }
        val expected = listOf("ARSE", "EAST")
        expectBonus("Daily with a crude bonus", expected)
        assertEquals("Both words were saved during play", expected, saved.bonus)
        onNode(hasText("+2") and hasAnyAncestor(hasTestTag("result")), useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun archiveDailyListsTheFoundBonuses() = withApp(today = launchDate.plusDays(1), setup = {
        it.rememberLevel(daily, stone)
    }) {
        open("archive")
        open("archive:1")
        solve(stone, foundOrder)
        expectBonus("Archived Daily", foundOrder)
    }

    @Test fun endlessListsTheFoundBonuses() = withApp(setup = { it.rememberLevel(endless, stone) }) {
        open(f101Route("tier:MEDIUM"))
        solve(stone, foundOrder)
        expectBonus("Endless", foundOrder)
    }

    @Test fun customListsTheFoundBonuses() {
        val shape = stone.words.flatMap { it.cells() }.toSet()
        val route = "custom:${ShareCode.encode(shape, seed = 1)}"
        withApp(setup = { it.rememberLevel(route, stone, route) }) {
            solve(stone, foundOrder)
            expectBonus("Custom", foundOrder)
        }
    }

    @Test fun theSameFoundBonusesSurviveActivityRecreation() {
        val store = ProgressStore(activityPrefs(language = "en"))
        store.rememberLevel(endless, stone)
        runEmptyComposeUiTest {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                open(f101Route("tier:MEDIUM"))
                solve(stone, foundOrder)
                assertEquals("Both found bonuses were saved before recreation", foundOrder,
                    runOnIdle { store.progress(endless, stone).bonus })
                val before = resultWords()
                scenario.recreate()
                awaitResult()
                assertEquals("Result bonus words before and after ActivityScenario.recreate()",
                    listOf(foundOrder, foundOrder), listOf(before, resultWords()))
                motionTag(section).assertIsDisplayed()
            }
        }
    }

    @Test
    @Config(qualifiers = "en-rUS-w320dp-h400dp-port-notnight-mdpi")
    fun aLongListScrollsBetweenTheTitleAndTheFullyVisibleButtons() = withApp(setup = { store ->
        val engine = RuntimeEnvironment.getApplication().assets.readEngine("en")
        assertEquals(30, many.distinct().size)
        many.forEach { assertEquals("Long-list fixture word $it", Trace.Bonus, engine.classify(stone, it, emptySet())) }
        store.rememberLevel(daily, stone)
    }) { store ->
        store.saveProgress(daily, GameProgress(emptySet(), bonus = many), daily, 0)
        open("daily")
        solve(stone, emptyList())

        val list = motionTag(section).assertExists("30 found words must have a result-bonus viewport")
        val page = motionTag("result").fetchSemanticsNode().boundsInRoot
        fun buttons(): List<Rect> {
            val title = onNode(inResult and hasText("Solved"), useUnmergedTree = true)
                .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val viewport = list.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue("Bonus list $viewport overlaps title $title", viewport.top >= title.bottom)
            return listOf("home", "share").map { tag ->
                val node = motionTag(tag).assertIsDisplayed().assertHasClickAction().fetchSemanticsNode()
                val bounds = node.boundsInRoot
                assertTrue("$tag $bounds is clipped or outside $page",
                    bounds.width >= node.size.width - 1 && bounds.height >= node.size.height - 1 &&
                        bounds.left >= page.left && bounds.right <= page.right &&
                        bounds.top >= page.top && bounds.bottom <= page.bottom)
                assertTrue("$tag $bounds overlaps the bonus list $viewport", bounds.top >= viewport.bottom)
                bounds
            }
        }

        val initialButtons = buttons()
        val first = hasTestTag(row) and hasText(many.first())
        val firstWord = onNode(first, useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode()
        val last = hasTestTag(row) and hasText(many.last())
        val lastWord = onNode(last, useUnmergedTree = true)
        lastWord.assertIsNotDisplayed()
        if (onAllNodes(last, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()) {
            lastWord.performScrollTo()
        } else {
            val scroller = generateSequence(firstWord.parent) { it.parent }
                .firstOrNull { SemanticsActions.ScrollBy in it.config }
            assertTrue("The bonus list must scroll to its remaining words", scroller != null)
            onNode(SemanticsMatcher("bonus list scroller") { it.id == scroller?.id }, useUnmergedTree = true)
                .performScrollToNode(last)
        }
        lastWord.assertIsDisplayed()
        assertEquals("Result buttons stay pinned after scrolling", initialButtons, buttons())
    }

    @Test fun russianResultListsTheFoundCyrillicBonusUnderTheRussianHeading() {
        val store = ProgressStore(activityPrefs(), "ru")
        val level = stone.copy(tier = Tier.HARD, wheel = "карточка", root = "карточка",
            words = listOf(Placed("карточка", 0, 0, 0), Placed("кот", 0, 0, 1)))
        val route = "endless:HARD:0"
        runAndroidComposeUiTest<MainActivity> {
            selectFirstLaunchLanguage("ru")
            runOnIdle { store.rememberLevel(route, level) }
            open(f101Route("tier:HARD"))
            solve(level, listOf("КОТА"))
            assertEquals("The Russian board accepted the inflection", listOf("КОТА"),
                runOnIdle { store.progress(route, level).bonus })
            expectBonus("Russian", listOf("КОТА"), heading = "Бонусные слова")
        }
    }

    private fun activityPrefs(language: String? = null) =
        RuntimeEnvironment.getApplication().getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE).also { prefs ->
            check(prefs.edit().clear().putBoolean("yo", false).currentTestInstall().putString(LANGUAGE_KEY, language).putLong(ENDLESS_SALT_KEY, 1L)
                .putBoolean("sound", false).putBoolean("haptics", false).commit())
        }

    private fun withApp(
        today: LocalDate = launchDate,
        setup: (ProgressStore) -> Unit = {},
        test: ComposeUiTest.(ProgressStore) -> Unit,
    ) {
        val prefs = activityPrefs(language = "en")
        val store = ProgressStore(prefs)
        setup(store)
        runAndroidComposeUiTest<ComponentActivity> {
            val assets = requireNotNull(activity).assets
            val engines = listOf("en", "ru").associateWith(assets::readEngine)
            setContent { App(prefs, today = { today }) { Result.success(engines.getValue(it)) } }
            test(store)
        }
    }

    private fun ComposeUiTest.open(tag: String) {
        waitUntilAtLeastOneExists(hasTestTag(tag), timeoutMillis = 10_000, useUnmergedTree = true)
        motionTag(tag).performClick()
    }

    private fun ComposeUiTest.solve(level: Level, bonuses: List<String>) {
        waitUntilAtLeastOneExists(hasTestTag("wheel"), timeoutMillis = 10_000, useUnmergedTree = true)
        waitForIdle()
        bonuses.forEach { motionTrace(it); waitForIdle() }
        level.words.forEach { motionTrace(it.word); waitForIdle() }
        awaitResult()
    }

    private fun ComposeUiTest.awaitResult() {
        waitUntilAtLeastOneExists(hasTestTag("result"), timeoutMillis = 10_000, useUnmergedTree = true)
        waitForIdle()
        motionTag("result").assertIsDisplayed()
    }

    private val inResult = hasAnyAncestor(hasTestTag("result"))

    private fun ComposeUiTest.resultWords() =
        onAllNodes(hasTestTag(row) and hasAnyAncestor(hasTestTag(section)), useUnmergedTree = true)
            .fetchSemanticsNodes().map { it.config[SemanticsProperties.Text].single().text }

    private fun ComposeUiTest.expectBonus(context: String, words: List<String>, heading: String = "Bonus words") {
        assertEquals("$context result bonus words", words, resultWords())
        motionTag(section).assertIsDisplayed()
        val inSection = hasTestTag(section) or hasAnyAncestor(hasTestTag(section))
        onNode(inSection and hasText(heading), useUnmergedTree = true).assertIsDisplayed()
    }
}
