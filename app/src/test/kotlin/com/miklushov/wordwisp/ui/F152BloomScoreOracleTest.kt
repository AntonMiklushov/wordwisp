package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.MainActivity
import com.miklushov.wordwisp.PROGRESS_PREFS
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.bloomPreferences
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestName
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F152BloomScoreOracleTest {
    @get:Rule val testName = TestName()

    @Test fun startOver() = ordinary { _, store ->
        restartAndWait(store)
    }

    @Test fun startOverThenBackDuringExit() = ordinary { activity, _ ->
        duringExit {
            activity.onActivity { f154SystemBack() }
        }
        await("home-screen")
    }

    @Test fun startOverThenMenuHome() = ordinary { _, store ->
        restartAndWait(store)
        f101Tap("game-menu")
        f101Tap("menu-home")
        await("home-screen")
    }

    @Test fun startOverThenActivityStop() = ordinary { activity, store ->
        restartAndWait(store)
        activity.moveToState(Lifecycle.State.CREATED)
        assertEquals(Lifecycle.State.CREATED, activity.state)
    }

    @Test fun activityStopsDuringStartOverExit() = ordinary { activity, store ->
        duringExit { activity.moveToState(Lifecycle.State.CREATED) }
        assertEquals(Lifecycle.State.CREATED, activity.state)
        waitForIdle()
        println("${testName.methodName} rows at stop: ${store.readBloomScores().map { it.score }}")
    }

    @Test fun menuHomeTapDuringStartOverExit() = ordinary { _, store ->
        val home = motionTag("menu-home").f156ScreenCenter()
        duringExit {
            InstrumentationRegistry.getInstrumentation().runOnMainSync { f154ScreenTap(home) }
        }
        awaitFreshRun(store)
    }

    @Test fun explicitEnglishWinsOverRussianProgress() = storedLanguageWins("en", "ru:bloom-top")
    @Test fun explicitRussianWinsOverEnglishProgress() = storedLanguageWins("ru", "bloom-top")

    private fun storedLanguageWins(language: String, oppositeScoreKey: String) = runEmptyComposeUiTest {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)
        check(prefs.edit().clear().putBoolean("yo", false).currentTestInstall().putString(LANGUAGE_KEY, language).commit())
        check(app.bloomPreferences(prefs).edit().clear().putString(oppositeScoreKey, "[]").commit())
        ActivityScenario.launch(MainActivity::class.java).use {
            await("home-screen")
            val bloom = if (language == "en") "Bloom" else "Расцвет"
            waitUntilAtLeastOneExists(hasTestTag("mode:bloom") and hasText(bloom), 10_000, useUnmergedTree = false)
            assertEquals(language, prefs.getString(LANGUAGE_KEY, null))
        }
    }

    @Test fun twoDistinctRunsWithEqualScoresAreBothRecorded() = ordinary(expected = listOf(175, 175)) { _, store ->
        restartAndWait(store)
        f101Tap("game-menu")
        f101Tap("menu-home")
        await("home-screen")
        val replacement = requireNotNull(runBlocking { store.bloom() })
        check(replacement.run.seed != originalSeed)
        checkNotNull(runBlocking { store.saveBloom(replacement.copy(run = replacement.run.copy(score = 175)), false, null) })
        f101Tap("mode:bloom")
        await("wheel")
        f101Tap("game-menu")
        restartAndWait(store, previousSeed = replacement.run.seed)
    }

    @Test fun backAfterScoreCommitBeforeRestartReturnsRecordsOnlyOnce() = runEmptyComposeUiTest {
        val app = RuntimeEnvironment.getApplication()
        val board = app.getSharedPreferences("f152-board", Context.MODE_PRIVATE)
        val scores = app.getSharedPreferences("f152-scores", Context.MODE_PRIVATE)
        check(board.edit().clear().commit())
        check(scores.edit().clear().commit())
        val committed = CountDownLatch(1)
        val release = CountDownLatch(1)
        val secondCommit = CountDownLatch(1)
        val delayed = object : SharedPreferences by scores {
            override fun edit(): SharedPreferences.Editor {
                val real = scores.edit()
                return object : SharedPreferences.Editor by real {
                    private var writesScores = false
                    override fun remove(key: String): SharedPreferences.Editor = apply { real.remove(key) }
                    override fun putString(key: String, value: String?): SharedPreferences.Editor = apply {
                        writesScores = writesScores || key == "bloom-top"
                        real.putString(key, value)
                    }
                    override fun commit(): Boolean {
                        val ok = real.commit()
                        if (ok && writesScores) {
                            if (committed.count != 0L) {
                                committed.countDown()
                                check(release.await(15, TimeUnit.SECONDS)) { "Test did not release the first score commit" }
                            } else secondCommit.countDown()
                        }
                        return ok
                    }
                }
            }
        }
        val store = ProgressStore(board, bloomPrefs = delayed)
        val engine = app.assets.readEngine("en")
        seed(store, engine)
        val playing = mutableStateOf(true)
        ActivityScenario.launch(ComponentActivity::class.java).use { activity ->
            activity.onActivity { host ->
                host.setContent {
                    if (playing.value) {
                        BackHandler { playing.value = false }
                        BloomScreen(engine, store, { stamp.wall }, { stamp.mono }, { stamp.boot },
                            home = { playing.value = false }, dismiss = { playing.value = false })
                    } else Box(Modifier.fillMaxSize().testTag("returned-home"))
                }
            }
            try {
                await("wheel")
                f101Tap("game-menu")
                f101Tap("menu-restart")
                waitUntil("The queued Start over must commit the first score", 5_000) { committed.count == 0L }
                assertTrue("Score must already be committed before Back", scores.contains("bloom-top"))
                waitUntil("The game menu has closed while Start over is still saving", 5_000) {
                    !motionTagExists("menu-continue")
                }
                assertTrue("Bloom must display its hint control while Start over finishes", motionTagExists("hint"))
                // The retiring board cannot accept input while its replacement is being saved.
                motionTag("hint").assertIsNotEnabled()
                activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                await("returned-home")
            } finally {
                release.countDown()
            }
            secondCommit.await(2, TimeUnit.SECONDS)
            assertScores(store, listOf(175))
        }
    }


    @Test fun recreationDuringAWordCommitMustNotLoseItsPointsOnQueuedStartOver() = runEmptyComposeUiTest {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences("f152-recreate", Context.MODE_PRIVATE)
        check(prefs.edit().clear().commit())
        val committed = CountDownLatch(1)
        val release = CountDownLatch(1)
        val delayed = object : SharedPreferences by prefs {
            override fun edit(): SharedPreferences.Editor {
                val real = prefs.edit()
                return object : SharedPreferences.Editor by real {
                    override fun putString(key: String, value: String?) = apply { real.putString(key, value) }
                    override fun commit(): Boolean {
                        val ok = real.commit()
                        if (ok && prefs.contains("bloom-confirmed")) {
                            committed.countDown()
                            check(release.await(15, TimeUnit.SECONDS))
                        }
                        return ok
                    }
                }
            }
        }
        val store = ProgressStore(prefs, bloomPrefs = delayed)
        val engine = app.assets.readEngine("en")
        seed(store, engine)
        val run = runBlocking { requireNotNull(store.bloom()).run }
        val word = run.stage.words.first().word
        val expected = run.submit(engine, word, stamp.wall).first.score
        check(expected > run.score)
        ActivityScenario.launch(ComponentActivity::class.java).use { activity ->
            fun mount() = activity.onActivity { host ->
                host.setContent {
                    BloomScreen(engine, store, { stamp.wall }, { stamp.mono }, { stamp.boot }, home = {}, dismiss = {})
                }
            }
            mount()
            await("wheel")
            try {
                motionTrace(word)
                waitUntil("Word is on disk", 5_000) { committed.count == 0L }
                f101Tap("game-menu")
                f101Tap("menu-restart")
                waitUntil("Menu closed", 5_000) { !motionTagExists("menu-continue") }
                activity.recreate()
            } finally {
                release.countDown()
            }
            waitUntil("Restart recorded the run", 5_000) { prefs.contains("bloom-top") }
            mount()
            await("wheel")
            assertScores(store, listOf(expected))
        }
    }

    private fun ordinary(
        expected: List<Int> = listOf(175),
        action: ComposeUiTest.(ActivityScenario<ComponentActivity>, ProgressStore) -> Unit,
    ) = runEmptyComposeUiTest {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences("f152-app", Context.MODE_PRIVATE)
        check(prefs.edit().clear().currentTestInstall().putString("game-language", "en")
            .putBoolean("sound", false).putBoolean("haptics", false).commit())
        val store = ProgressStore(prefs)
        val engine = app.assets.readEngine("en")
        seed(store, engine)
        ActivityScenario.launch(ComponentActivity::class.java).use { activity ->
            activity.onActivity { host ->
                host.setContent {
                    App(engine, prefs, { launchDate.plusDays(1) }, { stamp.wall }, { stamp.mono }, { stamp.boot })
                }
            }
            await("home-screen")
            f101Tap("mode:bloom")
            await("wheel")
            f101Tap("game-menu")
            action(activity, store)
            waitUntil(timeoutMillis = 5_000) { prefs.contains("bloom-top") }
        }
        assertScores(store, expected)
    }

    private fun seed(store: ProgressStore, engine: Engine) {
        val run = BloomRun.start(engine, originalSeed, stamp.wall).copy(score = 175)
        checkNotNull(runBlocking { store.saveBloom(BloomSave(run, stamp), false, null) })
    }

    private fun ComposeUiTest.duringExit(action: () -> Unit) {
        mainClock.autoAdvance = false
        try {
            val restart = motionTag("menu-restart").f156ScreenCenter()
            InstrumentationRegistry.getInstrumentation().runOnMainSync { f154ScreenTap(restart) }
            mainClock.advanceTimeBy(48)
            motionTag("menu-continue").assertExists("Input must arrive while the menu is exiting")
            action()
        } finally {
            mainClock.autoAdvance = true
        }
    }

    private fun ComposeUiTest.restartAndWait(store: ProgressStore, previousSeed: Long = originalSeed) {
        f101Tap("menu-restart")
        awaitFreshRun(store, previousSeed)
    }

    private fun ComposeUiTest.awaitFreshRun(store: ProgressStore, previousSeed: Long = originalSeed) {
        waitUntil(timeoutMillis = 10_000) { runBlocking { store.bloom()?.run?.seed?.let { it != previousSeed } == true } }
        waitUntilAtLeastOneExists(hasTestTag("score") and hasText("0"), 10_000, useUnmergedTree = true)
    }


    private fun assertScores(store: ProgressStore, expected: List<Int>) {
        val rows = store.readBloomScores().map { it.score }
        println("${testName.methodName} stored Bloom scores: $rows")
        assertEquals("Stored Bloom scores", expected, rows)
    }

    private val stamp = Stamp(1000L, 1000L, 42)
    private val originalSeed = 60L
}
