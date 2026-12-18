package com.miklushov.wordwisp.ui

import com.miklushov.wordwisp.engine.Tier
import org.junit.Assert.assertTrue
import androidx.compose.runtime.remember
import com.miklushov.wordwisp.readEngine
import android.content.Context
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.core.view.WindowCompat
import androidx.test.core.app.ActivityScenario
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Engine
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w360dp-h640dp-port-notnight-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F21PlayerTest {
    @Test fun russianPhoneAt100Percent() = russianPhone(1f)

    @Test fun russianPhoneAt200Percent() = russianPhone(2f)

    @Test fun russianSwitchAndBloomExposeRussianAndroidAccessibilityStates() = withApp { _, _ ->
        fun state(tag: String): String {
            val id = motionTag(tag).fetchSemanticsNode().id
            return runOnIdle {
                requireNotNull(composeView.accessibilityNodeProvider.createAccessibilityNodeInfo(id)).stateDescription.toString()
            }
        }
        click("settings")
        val toggleState = state("setting:tapMode")
        backToHome()
        click("mode:bloom")
        await("hp")
        val bloomState = state("hp")
        assertTrue("Russian tap-entry switch and Bloom HP expose '$toggleState' and '$bloomState' to TalkBack",
            listOf(toggleState, bloomState).none { Regex("[A-Za-z]").containsMatchIn(it) || it == "null" })
    }

    @Test fun russianAboutRetainsTheDisplayedLicenceIdentifier() = withApp { _, _ ->
        click("settings")
        click("about")
        await("about-screen")
        onNodeWithText("Версия", substring = true, useUnmergedTree = true).assertExists()
        onNodeWithText("GPL-3.0", substring = true, useUnmergedTree = true)
            .assertExists("The Russian About screen should display the same licence as the English one")
    }

    @Test fun russianLicencesLocalizeTheWordwispIntroduction() = withApp { _, _ ->
        click("settings")
        click("licences")
        val page = hasAnyAncestor(hasTestTag("notices")) and hasText("GPL-3.0", substring = true)
        waitUntilAtLeastOneExists(page, timeoutMillis = 5_000, useUnmergedTree = true)
        // The introduction is its own text above the licence paragraphs.
        val introductions = onAllNodes(hasAnyAncestor(hasTestTag("notices")), useUnmergedTree = true).fetchSemanticsNodes().flatMap { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().map {
                it.text.lineSequence().take(8).joinToString(" ")
            }
        }
        assertTrue("Russian Licences opens with ${introductions.first().take(130)}",
            introductions.any { Regex("[А-Яа-яЁё]").containsMatchIn(it) })
    }

    @Test fun russianChoiceSurvivesActivityRecreationAndColdLaunch() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("wordwisp", Context.MODE_PRIVATE)
        check(prefs.edit().clear().putBoolean("yo", false).putBoolean("sound", false).putBoolean("haptics", false).commit())
        runEmptyComposeUiTest {
            fun russianHome() {
                await("home-screen")
                onNodeWithText("Настройки", useUnmergedTree = true).assertExists()
                motionTag("lang:ru").assertDoesNotExist()
            }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                await("lang:en")
                click("lang:ru")
                await("tutorial-close")
                click("tutorial-close")
                russianHome()
                scenario.recreate()
                russianHome()
            }
            ActivityScenario.launch(MainActivity::class.java).use {
                russianHome()
            }
        }
    }

    @Test fun switchingAwayDoesNotResetOrCrossChargeLiveBloomRuns() = withApp { _, _ ->
        click("mode:bloom")
        await("hp")
        backToHome()
        runOnIdle { now.longValue = clock + 20_000 }
        changeLanguage()
        click("mode:bloom")
        await("hp")
        backToHome()
        runOnIdle { now.longValue = clock + lifetime + 5_000 }
        changeLanguage()
        click("mode:bloom")
        await("bloom-result")
        onNodeWithText("Время ${lifetime / 60_000}:${(lifetime / 1_000 % 60).toString().padStart(2, '0')}", useUnmergedTree = true).assertExists()
        backToHome()
        changeLanguage()
        click("mode:bloom")
        await("hp")
        val hp = motionTag("hp").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
        val elapsed = (lifetime + 5_000 - 20_000) / 1_000.0 // the English run started 20 s after the Russian one
        assertEquals("Only $elapsed seconds have elapsed in the English run",
            (.5 - elapsed * com.miklushov.wordwisp.engine.BloomRules.drainPerSecond(1)).toFloat(), hp, 0.01f)
    }

    @Test fun legacyDailyResumesInEnglishAndKeepsItsHintAcrossSwitches() = withApp(
        language = null,
        seed = { store, engine ->
            store.saveDifficulty(Tier.EASY)
            val daily = engine.daily(Tier.EASY, 0)
            val cell = daily.words.first().cells().first()
            store.saveProgress(dailyKey(0, Tier.EASY), GameProgress(setOf(cell), setOf(cell)), dailyKey(0, Tier.EASY), 12_000)
        },
    ) { _, engine ->
        await("wheel")
        val cell = engine.daily(Tier.EASY, 0).words.first().cells().first()
        val cellTag = "cell:${cell.r}:${cell.c}"
        fun state() = motionTag(cellTag).fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        assertEquals("Revealed", state())
        backToHome()
        changeLanguage()
        click("daily")
        await("wheel")
        // The Russian Daily is its own board: none of its cells carries the English hint.
        val russianStates = onAllNodes(SemanticsMatcher("cells") {
            it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("cell:") == true
        }, useUnmergedTree = true).fetchSemanticsNodes().map { it.config[SemanticsProperties.StateDescription] }
        val ownReveals = RuntimeEnvironment.getApplication().assets.readEngine("ru").daily(Tier.EASY, 0).reveal.size
        assertTrue("Russian Daily cells: $russianStates", russianStates.isNotEmpty() &&
            russianStates.count { it != "Пусто" } == ownReveals)
        backToHome()
        changeLanguage()
        click("daily")
        await("wheel")
        assertEquals("Revealed", state())
    }

    @Test fun englishPuzzleCounterAgreesWithTheTotalAfterOneWord() = withApp(
        language = "en",
        seed = { store, engine ->
            val level = engine.daily(Tier.MEDIUM, 0)
            store.saveProgress(dailyKey(0, Tier.MEDIUM), GameProgress(level.words.first().cells().toSet()), dailyKey(0, Tier.MEDIUM), 0)
        },
    ) { _, engine ->
        await("wheel")
        val total = engine.daily(Tier.MEDIUM, 0).words.size
        val description = onNodeWithText("1/$total", useUnmergedTree = true)
            .fetchSemanticsNode().parent!!.config[SemanticsProperties.ContentDescription].single()
        assertEquals("TalkBack progress after one word in a $total-word puzzle", "1 of $total words found", description)
    }

    private fun russianPhone(scale: Float) = withApp(
        scale = scale,
        seed = { store, engine ->
            val daily = engine.daily(Tier.MEDIUM, 0)
            store.finish(dailyKey(0, Tier.MEDIUM), 0, launchDate, GameProgress(daily.words.flatMap { it.cells() }.toSet()), 754_000)
            val start = BloomRun.start(engine, clock, clock)
            val word = start.stage.words.maxBy { it.word.length }.word
            val run = start.submit(engine, word, clock).first
            val prior = run.advance(clock + 3_600_000) /* v2: ended */.copy(score = run.score / 2)
            runBlocking {
                store.saveBloom(BloomSave(prior, Stamp(clock + 60_000, 60_000, 1)), true, null)
                store.saveBloom(BloomSave(run, Stamp(clock, 0, 1)), false, null)
            }
        },
    ) { store, _ ->
        val clipped = mutableListOf<String>()
        fun inspect(screen: String) {
            await(screen)
            val getLayout = SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)
            val nodes = onAllNodes(getLayout and hasAnyAncestor(hasTestTag(screen)), useUnmergedTree = true)
            for (index in nodes.fetchSemanticsNodes().indices) {
                val layouts = mutableListOf<TextLayoutResult>()
                nodes[index].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                for (layout in layouts) {
                    val input = layout.layoutInput
                    if (input.text.isBlank()) continue
                    val width = if (input.softWrap) {
                        (0 until layout.lineCount).maxOf(layout::getLineRight).toInt()
                    } else {
                        val measurer = TextMeasurer(input.fontFamilyResolver, input.defaultLocaleList, input.density, input.layoutDirection)
                        measurer.measure(input.text, input.style, softWrap = false, maxLines = 1).size.width
                    }
                    if (width > layout.size.width + 1 || layout.multiParagraph.height > layout.size.height + 1) {
                        clipped += "$screen: \"${input.text}\" needs ${width}px, has ${layout.size.width}px"
                    }
                }
            }
        }
        waitUntilAtLeastOneExists(hasText("Решено · 12:34"), timeoutMillis = 5_000, useUnmergedTree = true)
        onNodeWithText("понедельник", useUnmergedTree = true).assertExists()
        inspect("home-screen")
        click("settings")
        inspect("settings-screen")
        click("home")
        click("daily")
        inspect("result")
        click("home")
        click("mode:bloom")
        await("hp")
        inspect("game")
        runOnIdle { now.longValue += 3_600_000 }
        await("bloom-result")
        inspect("bloom-result")
        val ended = requireNotNull(runBlocking { store.bloom() }?.run?.ended)
        val date = Instant.ofEpochMilli(ended).atZone(ZoneId.systemDefault()).toLocalDate()
        val russianDate = "${date.dayOfMonth.toString().padStart(2, '0')}.${date.monthValue.toString().padStart(2, '0')}.${date.year}"
        motionTag("bloom-top:0").assertTextContains(russianDate, substring = true)
        assertTrue("Russian at 360×640, ${(scale * 100).toInt()}% text: ${clipped.joinToString()}", clipped.isEmpty())
    }

    private fun withApp(
        scale: Float = 1f,
        language: String? = "ru",
        seed: (ProgressStore, Engine) -> Unit = { _, _ -> },
        test: AndroidComposeUiTest<ComponentActivity>.(ProgressStore, Engine) -> Unit,
    ) {
        val original = RuntimeEnvironment.getFontScale()
        RuntimeEnvironment.setFontScale(scale)
        try {
            runAndroidComposeUiTest<ComponentActivity> {
                val host = requireNotNull(activity)
                runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
                // Each language gets its own engine (Director ruling, F32/F33: never an English board under Russian).
                val english = host.motionEngine()
                val russian = host.assets.readEngine("ru")
                val engine = if (language == "ru") russian else english
                val prefs = host.getSharedPreferences("f21", Context.MODE_PRIVATE)
                check(prefs.edit().clear().putBoolean("yo", false).currentTestInstall().putString(LANGUAGE_KEY, language).commit())
                val store = ProgressStore(prefs, language ?: "en")
                store.saveSettings(GameSettings(sound = false, haptics = false))
                seed(store, engine)
                setContent {
                    val view = LocalView.current
                    SideEffect { composeView = view }
                    App(prefs, { launchDate }, { now.longValue }, { now.longValue - clock }, { 1 }) {
                        Result.success(if (it == "ru") russian else english)
                    }
                }
                test(store, engine)
            }
        } finally {
            RuntimeEnvironment.setFontScale(original)
        }
    }

    /** A fresh run's lifetime at stage 1 under the current Bloom rules (v2: 150 s). */
    private val lifetime = (.5 / com.miklushov.wordwisp.engine.BloomRules.drainPerSecond(1) * 1_000).toLong()

    private fun ComposeUiTest.await(tag: String) =
        waitUntilAtLeastOneExists(hasTestTag(tag), timeoutMillis = 5_000, useUnmergedTree = true)

    private fun ComposeUiTest.click(tag: String) {
        await(tag)
        val target = motionTag(tag)
        if (!target.isDisplayed()) target.performScrollTo()
        target.performClick()
        waitForIdle()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.backToHome() {
        runOnUiThread { requireNotNull(activity).onBackPressedDispatcher.onBackPressed() }
        await("home-screen")
        waitForIdle()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.changeLanguage() {
        click("settings")
        click("setting:language")
        backToHome()
    }

    private val clock = 1_800_000_000_000L
    private val now = mutableLongStateOf(clock)
    private lateinit var composeView: View
}
