package com.miklushov.wordwisp.ui

import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class F136HandoffOracleTest {
    @Test fun nearlyInvisibleStatsHomeCannotNavigate() = f101Window(effectContext = F111ReadGate.ReadJob) { prefs ->
        val gate = LateContentMotionOracleTest.WorkerGate()
        val slow = object : SharedPreferences by prefs {
            override fun getAll(): MutableMap<String, *> {
                if (Thread.currentThread().stackTrace.any {
                    it.methodName == "history" && it.className.endsWith(".ProgressStore")
                }) gate.hold()
                return prefs.all
            }
        }
        f101App(slow)
        val statsTile = onNodeWithTag("stats", useUnmergedTree = true)
        val tile = statsTile.fetchSemanticsNode()
        if (tile.boundsInRoot.height < tile.size.height) statsTile.performScrollTo()
        fun find(tag: String) = onAllNodes(hasTestTag(tag), useUnmergedTree = true)
            .fetchSemanticsNodes().singleOrNull()

        mainClock.autoAdvance = false
        try {
            statsTile.performTouchInput { click() }
            mainClock.advanceTimeBy(608)
            val loader = checkNotNull(find("loading"))
            check(runOnUiThread { loader.computeEffectiveAlpha() } >= .99f)
            check(find("stats-screen") == null)
            gate.release()
            val release = mainClock.currentTime
            var homeAlpha = 0f
            for (frame in 1..12) {
                mainClock.advanceTimeByFrame()
                val home = find("home") ?: continue
                homeAlpha = runOnUiThread { home.computeEffectiveAlpha() }
                if (homeAlpha > 0f) break
            }
            check(homeAlpha in 0f..0.15f && homeAlpha > 0f) { "No nearly invisible Home button: alpha=$homeAlpha" }
            val tapTime = mainClock.currentTime - release
            onNodeWithTag("home", useUnmergedTree = true).performTouchInput { click() }
            mainClock.advanceTimeBy(320)
            val navigated = find("home-screen") != null
            val result = "One physical tap at ${tapTime} ms with Stats Home alpha=$homeAlpha: navigated to Home=$navigated"
            println(result)
            assertFalse(result, navigated)

            onNodeWithTag("home", useUnmergedTree = true).performTouchInput { click() }
            mainClock.advanceTimeBy(320)
            assertTrue("A tap after the handoff must navigate to Home", find("home-screen") != null)
        } finally {
            gate.unblock()
            mainClock.autoAdvance = true
        }
    }

    @Test fun startupLoaderDoesNotStartAppearingAfterSuccess() = f101Window { prefs ->
        val engine = requireNotNull(activity).assets.readEngine("en")
        val result = mutableStateOf<Result<Engine>?>(null)
        fun alpha(tag: String): Float? {
            val node = onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()
            return runOnUiThread { node?.computeEffectiveAlpha() }
        }
        mainClock.autoAdvance = false
        try {
            setContent { App(prefs, today = { launchDate.plusDays(5) }) { result.value } }
            mainClock.advanceTimeBy(208)
            check(alpha("loading") == 0f && alpha("home-screen") == null)
            runOnUiThread { result.value = Result.success(engine) }
            val frames = List(20) {
                mainClock.advanceTimeByFrame()
                (alpha("loading") ?: 0f) to (alpha("home-screen") ?: 0f)
            }
            check(frames.last().second >= .99f)
            val peak = frames.filter { it.second > 0f }.maxOf { it.first }
            val observed = "Startup loader alpha before engine success=0.0; peak while successful Home was visible=$peak"
            println(observed)
            assertTrue(observed, peak == 0f)
        } finally {
            mainClock.autoAdvance = true
        }
    }

    @Test fun failedStatsHistoryReadDoesNotCrash() = f101Window(effectContext = F111ReadGate.ReadJob) { prefs ->
        val gate = LateContentMotionOracleTest.WorkerGate()
        val unreadable = object : SharedPreferences by prefs {
            override fun getAll(): MutableMap<String, *> {
                if (Thread.currentThread().stackTrace.any {
                    it.methodName == "history" && it.className.endsWith(".ProgressStore")
                }) {
                    gate.hold()
                    error("Injected Stats history read failure")
                }
                return prefs.all
            }
        }
        f101App(unreadable)
        try {
            f101Tap("stats")
            gate.release()
            mainClock.advanceTimeBy(640)
            waitForIdle()
        } finally {
            gate.unblock()
        }
    }
}
