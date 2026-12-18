package com.miklushov.wordwisp.ui

import android.content.Context
import android.os.SystemClock
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.test.core.app.ActivityScenario
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.MainActivity
import com.miklushov.wordwisp.PROGRESS_PREFS
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.dailyDate
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.level
import com.miklushov.wordwisp.readEngine
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONArray
import org.junit.Assert.assertEquals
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

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h900dp")
@OptIn(ExperimentalTestApi::class)
class F125DailyTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)

    @Test
    @Config(shadows = [F125DailyShadow::class], instrumentedPackages = ["com.miklushov.wordwisp.engine"])
    fun rotationReusesInFlightHomeDaily() = runEmptyComposeUiTest {
        prepare(8)
        val generation = CountDownLatch(1)
        val secondGeneration = CountDownLatch(1)
        F125DailyShadow.release = generation
        F125DailyShadow.duplicate = secondGeneration
        F125DailyShadow.calls.set(0)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { activity ->
                waitUntil(timeoutMillis = 15_000) { F125DailyShadow.calls.get() >= 1 }
                activity.recreate()
                waitUntil(timeoutMillis = 15_000) { motionTagExists("home-screen") }
                val duplicate = secondGeneration.await(3, TimeUnit.SECONDS)
                generation.countDown()
                waitUntil(timeoutMillis = 15_000) { prefs.contains("level:daily:8") }
                assertEquals("Rotation of one Home Daily starts one generation (duplicate in flight: ${duplicate})",
                    1, F125DailyShadow.calls.get())
            }
        } finally {
            generation.countDown()
            F125DailyShadow.release = null
            F125DailyShadow.duplicate = null
        }
    }

    @Test
    @Config(shadows = [F125DailyShadow::class], instrumentedPackages = ["com.miklushov.wordwisp.engine"])
    fun languageSwitchAndColdStartKeepDailyKeysIsolated() = runEmptyComposeUiTest {
        prepare(8)
        val expectedRussian = app.assets.readEngine("ru").daily(Tier.EASY, 8)
        val generation = CountDownLatch(1)
        val englishGenerated = CountDownLatch(1)
        F125DailyShadow.release = generation
        F125DailyShadow.generated = englishGenerated
        F125DailyShadow.calls.set(0)
        val englishKey = "level:daily:8"
        val russianKey = "ru:level:daily:8"
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                waitUntil(timeoutMillis = 15_000) { F125DailyShadow.calls.get() >= 1 }
                for (tag in listOf("settings", "setting:language", "home")) {
                    waitUntil(timeoutMillis = 15_000) { motionTagExists(tag) }
                    onNodeWithTag(tag, useUnmergedTree = true).performClick()
                }
                waitUntil(timeoutMillis = 15_000) { prefs.contains(russianKey) }
                assertTrue("The English generation is still blocked", !prefs.contains(englishKey))
            }
            ActivityScenario.launch(MainActivity::class.java).use {
                waitUntil(timeoutMillis = 15_000) { motionTagExists("home-screen") }
                generation.countDown()
                assertTrue("The old generation finishes after the cold start", englishGenerated.await(15, TimeUnit.SECONDS))
                assertEquals("The new session sees its own pinned puzzle", expectedRussian,
                    JSONArray(requireNotNull(prefs.getString(russianKey, null))).level())
            }
        } finally {
            generation.countDown()
            F125DailyShadow.release = null
            F125DailyShadow.generated = null
        }
    }

    private fun prepare(day: Int) {
        check(prefs.edit().clear().putBoolean("yo", false).putString(LANGUAGE_KEY, "en").putBoolean("tutorial-done", true)
            .putBoolean("sound", false).putBoolean("haptics", false).commit())
        ProgressStore(prefs).saveDifficulty(Tier.EASY)
        val noon = dailyDate(day).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        check(SystemClock.setCurrentTimeMillis(noon))
    }
}

@Implements(Engine::class, isInAndroidSdk = false)
class F125DailyShadow {
    @RealObject private lateinit var engine: Engine

    @Implementation
    protected fun daily(tier: Tier, day: Int): Level {
        val gate = release?.takeIf { engine.language == "en" }
        gate?.let {
            if (calls.incrementAndGet() == 2) duplicate?.countDown()
            check(gate.await(40, TimeUnit.SECONDS)) { "Test never released Daily generation" }
        }
        val board: Level = Shadow.directlyOn(engine, Engine::class.java, "daily",
            ClassParameter.from(Tier::class.java, tier), ClassParameter.from(Int::class.javaPrimitiveType!!, day))
        if (gate != null) generated?.countDown()
        return board
    }

    companion object {
        val calls = AtomicInteger()
        @Volatile var duplicate: CountDownLatch? = null
        @Volatile var release: CountDownLatch? = null
        @Volatile var generated: CountDownLatch? = null
    }
}
