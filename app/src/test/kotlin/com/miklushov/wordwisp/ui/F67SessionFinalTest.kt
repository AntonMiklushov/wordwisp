package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.test.core.app.ActivityScenario
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.MainActivity
import com.miklushov.wordwisp.PROGRESS_PREFS
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class F67SessionFinalTest {
    @Test fun failedBloomStartOverKeepsTheOriginalRun() = runAndroidComposeUiTest<ComponentActivity> {
        val app = RuntimeEnvironment.getApplication()
        val disk = app.getSharedPreferences("f67-restart", Context.MODE_PRIVATE)
        val engine = app.assets.readEngine("en")
        val stamp = Stamp(1_800_000_000_000, 10_000, 1)
        val original = BloomRun.start(engine, 67, stamp.wall).copy(score = 180)
        disk.edit().putString(LANGUAGE_KEY, "en").putBoolean("sound", false)
            .putBoolean("haptics", false).apply()
        val store = ProgressStore(disk)
        runBlocking { checkNotNull(store.saveBloom(BloomSave(original, stamp), false, null)) }
        store.openBoard("bloom")

        val attemptedEnd = AtomicBoolean()
        val prefs = object : SharedPreferences by disk {
            override fun edit(): SharedPreferences.Editor {
                val delegate = disk.edit()
                return object : SharedPreferences.Editor by delegate {
                    private var recording = false

                    override fun putString(key: String, value: String?) = apply {
                        delegate.putString(key, value)
                        recording = recording || key == "bloom-top"
                    }

                    override fun remove(key: String) = apply { delegate.remove(key) }

                    override fun commit(): Boolean {
                        if (!recording) return delegate.commit()
                        // A failed disk commit still publishes its edit to in-memory preferences.
                        delegate.apply()
                        attemptedEnd.set(true)
                        return false
                    }
                }
            }
        }
        fun tap(tag: String) {
            waitUntilAtLeastOneExists(hasTestTag(tag), timeoutMillis = 5000)
            onNodeWithTag(tag, useUnmergedTree = true).performClick()
        }
        fun persistedSeed() = disk.getString("bloom-run", null)?.let { JSONArray(it).getLong(0) }

        setContent { App(engine, prefs, { launchDate }, { stamp.wall }, { stamp.mono }, { stamp.boot }) }
        tap("game-menu")
        tap("menu-restart")
        waitUntil("The Bloom ending commit was attempted", 5000) { attemptedEnd.get() }
        val deadline = System.nanoTime() + 2_000_000_000L
        waitUntil("The restart settles after the failed commit", 5000) {
            val seed = persistedSeed()
            (seed != null && seed != original.seed) || System.nanoTime() >= deadline
        }

        assertEquals("Failed Start over must retain the scored run's seed", original.seed, persistedSeed())
        assertEquals(original.score, runBlocking { store.bloom()?.run?.score })
        assertFalse("The failed ending must not add a score", disk.contains("bloom-top"))
    }

    @Test fun acceptedDailyRestartSurvivesRecreationDuringTheSheetExit() = runEmptyComposeUiTest {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)
        prefs.edit().putString(LANGUAGE_KEY, "en").putBoolean("tutorial-done", true)
            .putBoolean("sound", false).putBoolean("haptics", false).apply()
        fun tap(tag: String) {
            waitUntilAtLeastOneExists(hasTestTag(tag), timeoutMillis = 5000)
            onNodeWithTag(tag, useUnmergedTree = true).performClick()
        }
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            tap("daily")
            tap("hint")
            val key = prefs.all.keys.single { it.startsWith("progress:") }
            val before = GameProgress.decode(checkNotNull(prefs.getString(key, null)))
            assertEquals("The fixture must contain a hint", 1, before.hinted.size)
            tap("game-menu")
            waitUntilAtLeastOneExists(hasTestTag("menu-restart"), timeoutMillis = 5000)
            waitForIdle()
            mainClock.autoAdvance = false
            try {
                tap("menu-restart")
                mainClock.advanceTimeBy(48)
                onNodeWithTag("menu-restart", useUnmergedTree = true).assertExists()
                activity.recreate()
            } finally {
                mainClock.autoAdvance = true
            }
            waitUntilAtLeastOneExists(hasTestTag("wheel"), timeoutMillis = 5000)
            val after = prefs.getString(key, null)?.let(GameProgress::decode)
            assertEquals("A selected Start over must clear hints across recreation", 0, after?.hinted?.size ?: 0)
        }
    }
}
