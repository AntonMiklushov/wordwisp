package com.miklushov.wordwisp.ui

import android.content.Context
import androidx.activity.OnBackPressedCallback
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.lifecycle.Lifecycle
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.ENDLESS_SALT_KEY
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.MainActivity
import com.miklushov.wordwisp.PROGRESS_PREFS
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
class F146BackOracleTest {
    @Test fun stoppedActivityDoesNotConsumeBack() = runEmptyComposeUiTest {
        preparePrefs()
        Robolectric.buildActivity(MainActivity::class.java).create().use { host ->
            var fallbackBacks = 0
            val dispatcher = host.get().onBackPressedDispatcher
            runOnUiThread {
                dispatcher.addCallback(object : OnBackPressedCallback(true) {
                    override fun handleOnBackPressed() { fallbackBacks++ }
                })
                host.start().resume().visible()
            }
            await("settings")
            f101Tap("settings")
            await("settings-screen")
            runOnUiThread {
                host.pause().stop()
                try {
                    assertEquals(Lifecycle.State.CREATED, host.get().lifecycle.currentState)
                    dispatcher.onBackPressed()
                    assertEquals("Back reached the Activity fallback while the app was stopped", 1, fallbackBacks)
                } finally {
                    host.restart().start().resume().visible()
                }
            }
        }
    }

    @Test fun innerBackHandlersWinAfterResumeAndRecreation() = runEmptyComposeUiTest {
        val prefs = preparePrefs()
        Robolectric.buildActivity(MainActivity::class.java).setup().use { host ->
            await("mode:endless")
            val route = "endless:MEDIUM:0"
            val solved = Placed("stone", 0, 0, 0)
            val level = Level(Tier.MEDIUM, "stone", "stone",
                listOf(solved, Placed("tone", 0, 1, 1), Placed("net", 0, 3, 1)),
                emptyList(), emptyList(), 0.0, 0, 0)
            val store = ProgressStore(prefs)
            store.rememberLevel(route, level)
            store.saveProgress(route, GameProgress(solved.cells().toSet()), route, 0)
            f101Tap("mode:endless")
            await("wheel")
            f101Tap("game-menu")
            await("menu-continue")
            runOnUiThread { host.pause().stop().restart().start().resume().visible() }
            await("menu-continue")
            fun back() = runOnUiThread { host.get().onBackPressedDispatcher.onBackPressed() }
            back()
            waitForIdle()
            motionTag("menu-continue").assertDoesNotExist()
            motionTag("wheel").assertExists()

            val previous = host.get()
            val previousDispatcher = previous.onBackPressedDispatcher
            runOnUiThread { host.recreate() }
            assertNotSame(previous, host.get())
            await("wheel")
            runOnUiThread {
                assertEquals(Lifecycle.State.DESTROYED, previous.lifecycle.currentState)
                assertFalse("The destroyed Activity dispatcher must release its enabled app handler",
                    previousDispatcher.hasEnabledCallbacks())
            }

            motionTag("cell:0:0").performTouchInput { click() }
            await("definition")
            back()
            waitForIdle()
            motionTag("definition").assertDoesNotExist()
            motionTag("wheel").assertExists()
            back()
            await("home-screen")

            f101Tap("settings")
            f101Tap("setting:language")
            onNodeWithText("Настройки", useUnmergedTree = true).assertExists()
            back()
            await("home-screen")
            runOnUiThread {
                assertFalse("Home leaves Back to the Activity", host.get().onBackPressedDispatcher.hasEnabledCallbacks())
            }
        }
    }

    @Test fun bloomResultBackConsumesTheCompletedRunBeforeLeaving() = f101Window { prefs ->
        val host = requireNotNull(activity)
        val engine = host.assets.readEngine("en")
        val store = ProgressStore(prefs)
        val ended = 1_000_000L
        val run = BloomRun.start(engine, 42, ended - 150_000)
            .copy(score = 120, hp = 0.0, at = ended, ended = ended)
        runBlocking { checkNotNull(store.saveBloom(BloomSave(run, Stamp(ended, ended, 1)), true, null)) }
        store.openBoard("bloom")
        setContent { App(engine, prefs, { launchDate.plusDays(5) }, { ended }, { ended }, { 1 }) }
        await("bloom-result")
        assertEquals(run, runBlocking { store.bloom() }?.run)
        runOnUiThread { host.onBackPressedDispatcher.onBackPressed() }
        await("home-screen")
        assertNull("Back on the result must clear the completed Bloom run", runBlocking { store.bloom() })
    }

    private fun preparePrefs() =
        RuntimeEnvironment.getApplication().getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE).also {
            check(it.edit().clear().putString(LANGUAGE_KEY, "en").putLong(ENDLESS_SALT_KEY, 1)
                .putBoolean("sound", false).putBoolean("haptics", false).commit())
        }

    private fun ComposeUiTest.await(tag: String) =
        waitUntilAtLeastOneExists(hasTestTag(tag), 10_000, useUnmergedTree = true)
}
