package com.miklushov.wordwisp.ui

import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class F139PageEntranceOracleTest {
    @Test fun reducedMotionKeepsAShortPageFade() = f101Window(motionScale = 0f) { prefs ->
        f101App(prefs)
        mainClock.autoAdvance = false
        try {
            motionTag("settings").performClick()
            val alphas = List(17) {
                mainClock.advanceTimeByFrame()
                val page = onAllNodes(hasTestTag("settings-screen"), useUnmergedTree = true)
                    .fetchSemanticsNodes().singleOrNull()
                runOnUiThread { page?.computeEffectiveAlpha() ?: 0f }
            }
            assertTrue("Reduced-motion Settings alpha samples: $alphas",
                alphas.any { it > .001f && it < .99f } && alphas.last() >= .99f)
        } finally {
            mainClock.autoAdvance = true
        }
    }

    @Test fun androidAccessibilityCannotFocusOrActivateHomeDuringPageEntrance() = f101Window { prefs ->
        val accessibility = requireNotNull(requireNotNull(activity).getSystemService(AccessibilityManager::class.java))
        shadowOf(accessibility).apply {
            setEnabledAccessibilityServiceList(listOf(AccessibilityServiceInfo()))
            setEnabled(true)
            setTouchExplorationEnabled(true)
        }
        f101App(prefs)
        fun home() = onAllNodes(hasTestTag("home"), useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()
        // The 235 ms tween rounds up to 15 frames. Allow four more for composition and semantics.
        val entranceBudgetMs = 19 * 16L
        fun <T : Any> awaitPage(from: Long, find: () -> T?): T? {
            while (mainClock.currentTime - from < entranceBudgetMs) {
                mainClock.advanceTimeByFrame()
                find()?.let { return it }
            }
            return null
        }
        mainClock.autoAdvance = false
        try {
            val settingsOpenedAt = mainClock.currentTime
            motionTag("settings").performClick()
            val incoming = (1..12).firstNotNullOf {
                mainClock.advanceTimeByFrame()
                home()?.takeIf { runOnUiThread { it.computeEffectiveAlpha() > 0f } }
            }
            val view = (incoming.root as ViewRootForTest).view
            val (focused, clicked) = runOnUiThread {
                val alpha = incoming.computeEffectiveAlpha()
                check(alpha > 0f && alpha < .5f) { "Expected early Settings entrance, alpha=$alpha" }
                val provider = requireNotNull(view.accessibilityNodeProvider)
                val visible = provider.createAccessibilityNodeInfo(incoming.id)?.isVisibleToUser
                val focus = provider.performAction(incoming.id, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
                val click = provider.performAction(incoming.id, AccessibilityNodeInfo.ACTION_CLICK, null)
                println("Settings alpha=$alpha, visibleToUser=$visible, accessibilityFocus=$focus, click=$click")
                focus to click
            }
            assertTrue("Android accessibility during Settings entrance: focus=$focused, click=$clicked",
                !focused && !clicked)
            val settled = awaitPage(settingsOpenedAt) {
                home()?.takeIf { node ->
                    runOnUiThread {
                        val provider = requireNotNull(view.accessibilityNodeProvider)
                        node.computeEffectiveAlpha() >= .99f &&
                            provider.createAccessibilityNodeInfo(node.id)?.isVisibleToUser == true
                    }
                }
            }
            assertTrue("Settings Home was not accessible within ${entranceBudgetMs} ms", settled != null)
            val settingsSettledMs = mainClock.currentTime - settingsOpenedAt
            val homeOpenedAt = mainClock.currentTime
            runOnUiThread {
                val id = checkNotNull(settled).id
                val provider = requireNotNull(view.accessibilityNodeProvider)
                provider.performAction(id, AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS, null)
                assertTrue("Settled Home accepts accessibility focus",
                    provider.performAction(id, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null))
                assertTrue("Settled Home accepts an accessibility click",
                    provider.performAction(id, AccessibilityNodeInfo.ACTION_CLICK, null))
            }
            val homeScreen = awaitPage(homeOpenedAt) {
                onAllNodes(hasTestTag("home-screen")).fetchSemanticsNodes().singleOrNull()
            }
            assertTrue("Home screen did not return within ${entranceBudgetMs} ms of the accessibility click", homeScreen != null)
            println("Settings Home accessible at ${settingsSettledMs} ms, Home screen returned at " +
                "${mainClock.currentTime - homeOpenedAt} ms")
        } finally {
            mainClock.autoAdvance = true
        }
    }
}
