package com.miklushov.wordwisp.ui

import android.content.SharedPreferences
import android.os.Looper
import androidx.activity.OnBackPressedCallback
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.StateRestorationTester
import androidx.compose.ui.test.hasText
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.R
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class F145PageHandoffOracleTest {
    @Test fun boardLoadReleasedOneFrameAfterBackCannotRestoreRoute() =
        f101Window(effectContext = F111ReadGate.ReadJob) { prefs ->
            val gate = LateContentMotionOracleTest.WorkerGate()
            val host = requireNotNull(activity)
            val store = ProgressStore(prefs)
            val engine = host.assets.readEngine("en")
            val tier = Tier.MEDIUM
            val index = store.endlessIndex(tier)
            val route = "endless:${tier.name}:$index"
            val levelKey = "level:$route"
            store.rememberLevel(route, engine.endless(tier, index, 1L))
            val delayed = object : SharedPreferences by prefs {
                override fun getString(key: String?, defValue: String?): String? {
                    if (key == levelKey && !gate.isReleased) {
                        if (Looper.myLooper() == Looper.getMainLooper()) return defValue
                        gate.hold()
                    }
                    return prefs.getString(key, defValue)
                }
            }
            try {
                f101App(delayed)
                f101Tap("mode:endless")
                assertTrue("The puzzle must still be loading", motionTagExists("loading"))
                mainClock.autoAdvance = false
                runOnUiThread { host.onBackPressedDispatcher.onBackPressed() }
                mainClock.advanceTimeByFrame()
                assertNull("Back closes the active board", store.activeRoute())
                gate.release()
                mainClock.advanceTimeBy(400)
                mainClock.autoAdvance = true
                waitUntil("Home remains visible", 5_000) { motionTagExists("home-screen") }
                assertNull("The outgoing load must not persist its route after Back", store.activeRoute())
            } finally {
                gate.unblock()
                mainClock.autoAdvance = true
            }
        }

    @Test fun twoBackEventsBetweenFramesReachHomeAndTheActivity() = f101Window { prefs ->
        val host = requireNotNull(activity)
        var activityBacks = 0
        runOnUiThread {
            host.onBackPressedDispatcher.addCallback(object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() { activityBacks++ }
            })
        }
        f101App(prefs)
        f101Tap("settings")
        mainClock.autoAdvance = false
        try {
            runOnUiThread {
                host.onBackPressedDispatcher.onBackPressed()
                host.onBackPressedDispatcher.onBackPressed()
            }
            mainClock.autoAdvance = true
            waitUntil("The first Back opens Home", 5_000) { motionTagExists("home-screen") }
            assertEquals("The second Back should reach the activity", 1, activityBacks)
        } finally {
            mainClock.autoAdvance = true
        }
    }

    @Test fun androidSavedCustomRouteWithoutItsBoardOpensHome() = f101Window { prefs ->
        val route = "custom:missing"
        val store = ProgressStore(prefs)
        val host = requireNotNull(activity)
        val engine = host.assets.readEngine("en")
        val level = engine.endless(Tier.EASY, 0, 1L)
        store.rememberLevel(route, level, route)
        val restored = StateRestorationTester(this)
        restored.setContent { App(engine, prefs, today = { launchDate.plusDays(5) }) }
        waitUntil("The Custom board is visible", 5_000) { motionTagExists("game") }
        check(prefs.edit().remove("level:$route").commit())
        assertNull("The persisted route guard rejects the missing board", store.resumeRoute())
        restored.emulateSaveAndRestore()
        val unavailable = onAllNodes(hasText(host.getString(R.string.puzzle_unavailable)), useUnmergedTree = true)
        waitUntil("Restored Home or Puzzle unavailable", 5_000) {
            motionTagExists("home-screen") || unavailable.fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue("Restoring the Custom route without its board should open Home, Puzzle unavailable=${unavailable.fetchSemanticsNodes().isNotEmpty()}",
            motionTagExists("home-screen"))
    }
}
