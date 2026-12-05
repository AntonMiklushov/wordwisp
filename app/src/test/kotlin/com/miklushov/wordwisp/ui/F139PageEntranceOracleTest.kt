package com.miklushov.wordwisp.ui

import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.waitUntilAtLeastOneExists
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
        mainClock.autoAdvance = false
        try {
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
            mainClock.advanceTimeBy(256)
            val settingsStayed = home() != null
            if (settingsStayed) {
                val settled = checkNotNull(home())
                runOnUiThread {
                    check(settled.computeEffectiveAlpha() >= .99f)
                    val provider = requireNotNull(view.accessibilityNodeProvider)
                    provider.performAction(settled.id, AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS, null)
                    assertTrue(provider.performAction(settled.id, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null))
                    assertTrue(provider.performAction(settled.id, AccessibilityNodeInfo.ACTION_CLICK, null))
                }
                mainClock.advanceTimeBy(256)
                waitUntilAtLeastOneExists(hasTestTag("home-screen"), 5_000)
            }
            assertTrue("Android accessibility during Settings entrance: focus=$focused, click=$clicked, " +
                "Settings stayed open=$settingsStayed", !focused && !clicked && settingsStayed)
        } finally {
            mainClock.autoAdvance = true
        }
    }
}
