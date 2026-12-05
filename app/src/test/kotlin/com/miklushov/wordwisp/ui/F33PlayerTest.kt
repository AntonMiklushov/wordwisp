package com.miklushov.wordwisp.ui

import com.miklushov.wordwisp.engine.Tier
import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ActivityScenario
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.*
import java.io.FileNotFoundException
import java.lang.reflect.InvocationTargetException
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystem

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-rUS-w450dp-h1100dp-port-notnight-mdpi")
class F33PlayerTest {
    private val endlessSalt = 1L

    @Test fun activeStaleDailyReopensWithOnlyItsOwnReveals() {
        val prefs = prepare("ru")
        val store = ProgressStore(prefs, "ru")
        val key = dailyKey(0, Tier.MEDIUM)
        val old = engine("en").daily(Tier.MEDIUM, 0)
        val fresh = engine("ru").daily(Tier.MEDIUM, 0)
        val stale = hintFor(old, fresh)
        store.rememberLevel(key, old, key)
        store.saveProgress(key, stale, key, 999_000)
        runEmptyComposeUiTest {
            repeat(2) {
                restoreActivityWithSeededRoute().use {
                    assertWheel(fresh.wheel)
                    assertEquals(GameProgress(fresh.reveal.toSet()), store.progress(key, fresh))
                    assertTrue("Stale Daily time survived", store.elapsed(key) < 999_000)
                }
            }
        }
    }

    @Test fun allEndlessTiersReplaceAndKeepTheirRussianCurrentAndPrefetchedBoards() {
        val prefs = prepare("ru")
        val store = ProgressStore(prefs, "ru")
        val english = engine("en")
        val russian = engine("ru")
        for (tier in Tier.entries) {
            store.advance(tier, 0, "endless:${tier.name}:0")
            for (index in 1..2) store.rememberLevel("endless:${tier.name}:$index", english.endless(tier, index))
        }
        runEmptyComposeUiTest {
            ActivityScenario.launch(MainActivity::class.java).use { activity ->
                for (tier in Tier.entries) {
                    val current = russian.endless(tier, 1, endlessSalt)
                    val next = russian.endless(tier, 2, endlessSalt)
                    repeat(2) {
                        open(f101Route("tier:${tier.name}"))
                        assertWheel(current.wheel)
                        waitUntil(timeoutMillis = 10_000) { store.level("endless:${tier.name}:2") == next }
                        assertEquals(current, store.level("endless:${tier.name}:1"))
                        activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                        await("home-screen")
                    }
                }
            }
        }
    }

    @Test fun completedStaleEndlessBoardOpensAsAnUnsolvedRussianBoard() {
        val store = ProgressStore(prepare("ru"), "ru")
        val tier = Tier.EASY
        val key = "endless:${tier.name}:0"
        val old = engine("en").endless(tier, 0)
        val fresh = engine("ru").endless(tier, 0, endlessSalt)
        val solved = GameProgress(old.words.flatMap { it.cells() }.toSet())
        store.rememberLevel(key, old, key)
        store.saveProgress(key, solved, key, 61_000)
        store.finish(key, null, launchDate, solved, 61_000)
        runEmptyComposeUiTest {
            restoreActivityWithSeededRoute().use {
                waitUntilAtLeastOneExists(hasTestTag("wheel") or hasTestTag("result"), 10_000, useUnmergedTree = true)
                assertFalse("A solved English board skipped the replacement Russian level", motionTagExists("result"))
                assertWheel(fresh.wheel)
            }
        }
    }

    @Test fun staleBloomIsReplacedWithoutChangingRecords() {
        val prefs = prepare("ru")
        val store = ProgressStore(prefs, "ru", bloomPrefs)
        val now = ShadowSystem.currentTimeMillis()
        val pending = BloomRun.start(engine("en"), seed = 42L, now = now)
        checkNotNull(runBlocking { store.saveBloom(BloomSave(pending, Stamp(now, 0, null)), false, null) })
        val records = "[[250,\"2026-11-29\"]]"
        check(bloomPrefs.edit().putString("ru:bloom-top", records).commit())
        store.openBoard("bloom")
        runEmptyComposeUiTest {
            repeat(2) {
                restoreActivityWithSeededRoute().use {
                    await("wheel")
                    val letters = wheel()
                    assertTrue("Russian Bloom resumed wheel '$letters'", Regex("[А-ЯЁ]+").matches(letters))
                    assertEquals(records, bloomPrefs.getString("ru:bloom-top", null))
                }
            }
        }
    }

    @Test fun englishRejectsRussianDailyAndPreservesExistingEnglishSave() {
        val prefs = prepare("en")
        val store = ProgressStore(prefs)
        val daily = engine("en").daily(Tier.MEDIUM, 0)
        val endless = "endless:EASY:0"
        store.rememberLevel(endless, engine("en").endless(Tier.EASY, 0))
        store.saveProgress(endless, GameProgress(setOf(Cell(0, 0))), endless, 61_000)
        val existing = prefs.all.filterKeys { it.endsWith(endless) }
        store.rememberLevel(dailyKey(0, Tier.MEDIUM), engine("ru").daily(Tier.MEDIUM, 0), dailyKey(0, Tier.MEDIUM))
        runEmptyComposeUiTest {
            restoreActivityWithSeededRoute().use {
                assertWheel(daily.wheel)
                assertEquals(existing, prefs.all.filterKeys { it.endsWith(endless) })
            }
        }
    }

    @Test fun englishShareCodeRestoresInRussianButColdStartClearsIt() {
        val prefs = prepare("ru")
        val store = ProgressStore(prefs, "ru")
        val code = shareCode("en")
        val decoded = ShareCode.decode(code)
        val level = (engine("en").custom(decoded.cells, decoded.seed) as CustomResult.Filled).level
        runEmptyComposeUiTest {
            ActivityScenario.launch(MainActivity::class.java).use {
                open(f101Route("mode:custom"))
                motionTag("code-input").assertIsDisplayed().performTextReplacement(code)
                motionTag("import").assertIsDisplayed().performClick()
                assertWheel(level.wheel)
                f101RevealHint()
                waitUntil(timeoutMillis = 10_000) {
                    store.activeRoute()?.let { prefs.contains("ru:progress:$it") } == true
                }
            }
            val route = checkNotNull(store.activeRoute())
            val progress = store.progress(route, level)
            assertTrue("The imported board has a saved hint", progress.hinted.isNotEmpty())
            restoreActivityWithSeededRoute().use {
                assertWheel(level.wheel)
                assertEquals(progress, store.progress(route, level))
            }
            ActivityScenario.launch(MainActivity::class.java).use {
                waitUntilAtLeastOneExists(hasTestTag("home-screen") or hasTestTag("wheel"),
                    10_000, useUnmergedTree = true)
                motionTag("home-screen").assertIsDisplayed()
                motionTag("wheel").assertDoesNotExist()
                assertNull(store.activeRoute())
                assertFalse(prefs.contains("ru:progress:$route"))
                assertFalse(prefs.contains("ru:elapsed:$route"))
            }
        }
    }

    @Test @Config(qualifiers = "en-rUS-w240dp-h480dp-port-notnight-mdpi",
        shadows = [F32PlayerTest.UnreadableRussianLexicon::class])
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun unavailableEngineDisplaysTheWholeExceptionInNarrowSplitScreen() {
        RuntimeEnvironment.setFontScale(2f)
        prepare("ru")
        runEmptyComposeUiTest {
            ActivityScenario.launch(MainActivity::class.java).use {
                val name = FileNotFoundException::class.java.simpleName
                waitUntilAtLeastOneExists(hasText("Головоломки недоступны", substring = true),
                    timeoutMillis = 10_000, useUnmergedTree = true)
                val layouts = mutableListOf<TextLayoutResult>()
                onNodeWithText(name, useUnmergedTree = true)
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                val layout = layouts.single()
                assertFalse("$name is clipped at ${layout.size.width}px", layout.didOverflowWidth)
            }
        }
    }

    @Test fun mixedAlphabetDailyWheelIsAbsent() {
        val store = ProgressStore(prepare("ru"), "ru", bloomPrefs)
        val daily = engine("ru").daily(Tier.MEDIUM, 0)
        store.rememberLevel("daily:0", daily.copy(wheel = "a" + daily.wheel.drop(1)))
        assertNull("Daily accepted a wheel containing a Latin letter", store.level("daily:0"))
    }

    @Test fun mixedAlphabetBloomWheelIsAbsent() {
        val store = ProgressStore(prepare("ru"), "ru", bloomPrefs)
        val start = BloomRun.start(engine("ru"), 42L, 0)
        val mixed = start.copy(stage = start.stage.copy(wheel = "a" + start.stage.wheel.drop(1)))
        assertNull("Bloom accepted a wheel containing a Latin letter", runBlocking {
            checkNotNull(store.saveBloom(BloomSave(mixed, Stamp(0, 0, null)), false, null))
            store.bloom()
        })
    }

    @Test fun f21RussianScenarioSeedsWithTheRussianDictionary() {
        val fixture = F21PlayerTest()
        val withApp = fixture.javaClass.declaredMethods.single { it.name == "withApp" }
        withApp.isAccessible = true
        val seed: (ProgressStore, Engine) -> Unit = { _, engine ->
            assertEquals("F21's Russian phone scenarios seed their scored Bloom run with this engine", "ru", engine.language)
        }
        val body: (AndroidComposeUiTest<ComponentActivity>, ProgressStore, Engine) -> Unit = { _, _, _ -> }
        try {
            withApp.invoke(fixture, 1f, "ru", seed, body)
        } catch (failure: InvocationTargetException) {
            throw failure.targetException
        }
    }

    private val context get() = RuntimeEnvironment.getApplication()
    private val bloomPrefs get() = context.getSharedPreferences("wordwisp-bloom", Context.MODE_PRIVATE)

    private fun prepare(language: String): SharedPreferences {
        val prefs = context.getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)
        check(prefs.edit().clear().putString(LANGUAGE_KEY, language).putLong(ENDLESS_SALT_KEY, endlessSalt)
            .putBoolean("sound", false).putBoolean("haptics", false).commit())
        check(bloomPrefs.edit().clear().commit())
        SystemClock.setCurrentTimeMillis(launchDate.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
        return prefs
    }

    private fun engine(language: String) = context.assets.readEngine(language)

    private fun hintFor(old: Level, fresh: Level): GameProgress {
        val cell = old.words.flatMap { it.cells() }.first { it !in fresh.reveal }
        return GameProgress(setOf(cell), setOf(cell), listOf("stone"))
    }

    private fun shareCode(language: String): String {
        val plus = (0..4).flatMap { listOf(Cell(it, 2), Cell(2, it)) }.toSet()
        return ShareCode.encode(plus, seed = 1, language = language)
    }

    private fun ComposeUiTest.await(tag: String) =
        waitUntilAtLeastOneExists(hasTestTag(tag), timeoutMillis = 10_000, useUnmergedTree = true)

    private fun ComposeUiTest.open(tag: String) {
        await(tag)
        waitForIdle()
        motionTag(tag).performScrollTo().performClick()
    }

    private fun ComposeUiTest.assertWheel(expected: String) {
        await("wheel")
        assertEquals(expected.uppercase().toList().sorted(), wheel().toList().sorted())
    }

    private fun ComposeUiTest.wheel() = onAllNodes(SemanticsMatcher("wheel letter tags") {
        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("letter:") == true
    }, useUnmergedTree = true).fetchSemanticsNodes().joinToString("") { node ->
        node.config[SemanticsProperties.Text].single().text
    }
}
