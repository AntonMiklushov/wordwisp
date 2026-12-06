package com.miklushov.wordwisp.ui

import android.content.SharedPreferences
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSystemClock

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class F143PageHandoffOracleTest {
    @Test fun outgoingSettingsKeepsItsLanguageUntilInvisible() = f101Window { prefs ->
        f101App(prefs)
        f101Tap("settings")
        motionTag("setting:language").performScrollTo()
        val original = settingsTitles().single().first
        withManualFrames {
            motionTag("setting:language").performTouchInput { click() }
            val overlap = (1..25).firstNotNullOfOrNull {
                mainClock.advanceTimeByFrame()
                settingsTitles().takeIf { titles ->
                    titles.size == 2 && titles.all { (_, alpha) -> alpha in .01f..0.99f }
                }
            }
            assertTrue("Both Settings pages should be visible during a language switch", overlap != null)
            assertTrue("Outgoing Settings must still say '$original' during the fade, got $overlap",
                overlap.orEmpty().any { (title, _) -> title == original })
        }
    }

    @Test fun puzzleTimerStopsWhenBackLeavesThePuzzle() = f101Window { prefs ->
        val host = requireNotNull(activity)
        val engine = host.assets.readEngine("en")
        val store = ProgressStore(prefs)
        val route = "endless:EASY:0"
        store.rememberLevel(route, engine.endless(Tier.EASY, 0, 1L), route)
        setContent { App(engine, prefs, today = { launchDate.plusDays(5) }) }
        waitUntil("settled puzzle", 5_000) { motionTagExists("game") }
        waitForIdle()
        ShadowSystemClock.advanceBy(Duration.ofSeconds(4))
        withManualFrames {
            back()
            val alpha = outgoingAlpha("game")
            val elapsedDuringFade = store.elapsed(route)
            ShadowSystemClock.advanceBy(Duration.ofMillis(200))
            mainClock.advanceTimeBy(400)
            val saved = store.elapsed(route)
            assertTrue("The fixture played for at least 4000 ms, saved=$saved", saved >= 4_000L)
            assertEquals("Saved timer must freeze when Back leaves play (alpha=$alpha)", elapsedDuringFade, saved)
        }
    }

    @Test fun aSecondBackAtHomeReachesTheActivityDuringTheFade() = f101Window { prefs ->
        var activityBacks = 0
        runOnUiThread {
            requireNotNull(activity).onBackPressedDispatcher.addCallback(object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() { activityBacks++ }
            })
        }
        f101App(prefs)
        f101Tap("settings")
        withManualFrames {
            back()
            outgoingAlpha("settings-screen")
            back()
            val duringFade = activityBacks
            mainClock.advanceTimeBy(400)
            back()
            assertEquals("The activity callback handles Back on settled Home", duringFade + 1, activityBacks)
            assertEquals("The activity callback should handle Back on Home during the fade", 1, duringFade)
        }
    }

    @Test fun releasingAnExistingPressCannotChangeSettingsAfterBack() = f101Window { prefs ->
        f101App(prefs)
        f101Tap("settings")
        motionTag("setting:tapMode").performScrollTo()
        val store = ProgressStore(prefs)
        val initial = store.settings().tapMode
        withManualFrames {
            motionTag("setting:tapMode").performTouchInput { down(center) }
            back()
            outgoingAlpha("settings-screen")
            onRoot().performTouchInput { up() }
            mainClock.advanceTimeBy(400)
            assertEquals("Lifting a finger over outgoing Settings must not toggle tap mode", initial, store.settings().tapMode)
        }
    }

    @Test fun aBoardThatFinishesLoadingAfterBackDoesNotRestoreTheRoute() =
        f101Window(effectContext = F111ReadGate.ReadJob) { prefs ->
            val gate = LateContentMotionOracleTest.WorkerGate()
            val store = ProgressStore(prefs)
            val engine = requireNotNull(activity).assets.readEngine("en")
            val tier = Tier.MEDIUM
            val index = store.endlessIndex(tier)
            val route = "endless:${tier.name}:$index"
            store.rememberLevel(route, engine.endless(tier, index, 1L))
            val delayed = object : SharedPreferences by prefs {
                override fun getString(key: String?, defValue: String?): String? {
                    if (key == "level:$route" && !gate.isReleased) {
                        if (Looper.myLooper() == Looper.getMainLooper()) return defValue
                        gate.hold()
                    }
                    return prefs.getString(key, defValue)
                }
            }
            try {
                f101App(delayed)
                f101Tap("mode:endless")
                withManualFrames {
                    back()
                    mainClock.advanceTimeByFrame()
                    assertNull("Back closes the active board", store.activeRoute())
                    gate.release()
                    mainClock.advanceTimeBy(400)
                    assertTrue("Home remains visible", motionTagExists("home-screen"))
                    assertNull("Completing the outgoing board load must not restore its route", store.activeRoute())
                }
            } finally {
                gate.unblock()
            }
        }

    @Test fun malformedActiveRouteFallsBackToHome() = f101Window { prefs ->
        check(prefs.edit().putString("active-board", "endless:invalid").commit())
        f101App(prefs)
    }

    private fun ComposeUiTest.outgoingAlpha(tag: String): Float {
        val alphas = mutableListOf<Float?>()
        repeat(24) {
            mainClock.advanceTimeByFrame()
            val page = onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()
            val alpha = page?.let { runOnUiThread { it.computeEffectiveAlpha() } }
            if (alpha != null && alpha in .01f..0.99f) return alpha
            alphas += alpha
        }
        throw AssertionError("Expected outgoing $tag to fade after Back, alpha samples=$alphas")
    }

    private fun ComposeUiTest.settingsTitles() =
        onAllNodes(hasTestTag("settings-screen"), useUnmergedTree = true).fetchSemanticsNodes().map { page ->
            runOnUiThread {
                findTitle(page) to page.computeEffectiveAlpha()
            }
        }

    private fun findTitle(page: SemanticsNode): String =
        page.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text
            ?: page.children.firstNotNullOfOrNull { child -> findTitle(child).takeIf(String::isNotEmpty) }.orEmpty()

    private fun AndroidComposeUiTest<ComponentActivity>.back() = runOnUiThread {
        requireNotNull(activity).onBackPressedDispatcher.onBackPressed()
    }

    private fun ComposeUiTest.withManualFrames(test: () -> Unit) {
        mainClock.autoAdvance = false
        try {
            test()
        } finally {
            mainClock.autoAdvance = true
        }
    }
}
