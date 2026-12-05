package com.miklushov.wordwisp.ui

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.SharedPreferences
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.unit.dp
import com.miklushov.wordwisp.R
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class F138HandoffOracleTest {
    @Test fun androidAccessibilityCannotActivateAnIncomingControl() = f101Window {
        val accessibility = requireNotNull(requireNotNull(activity).getSystemService(AccessibilityManager::class.java))
        shadowOf(accessibility).apply {
            setEnabledAccessibilityServiceList(listOf(AccessibilityServiceInfo()))
            setEnabled(true)
            setTouchExplorationEnabled(true)
        }
        val ready = mutableStateOf<String?>(null)
        val first = FocusRequester()
        var moveRight = { false }
        var clicks = 0
        setContent {
            Arriving(ready.value) {
                val focus = LocalFocusManager.current
                moveRight = { focus.moveFocus(FocusDirection.Right) }
                Row {
                    Box(Modifier.size(64.dp).testTag("first").focusRequester(first).focusable().semantics {
                        contentDescription = "First"
                        onClick {
                            clicks++
                            true
                        }
                    })
                    Box(Modifier.size(64.dp).testTag("second").focusable())
                }
            }
        }
        fun node() = onAllNodes(hasTestTag("first"), useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()
        mainClock.autoAdvance = false
        try {
            mainClock.advanceTimeBy(608)
            check(node() == null)
            runOnUiThread { ready.value = "ready" }
            val incoming = (1..12).firstNotNullOf {
                mainClock.advanceTimeByFrame()
                node()?.takeIf { runOnUiThread { it.computeEffectiveAlpha() > 0f } }
            }
            val view = (incoming.root as ViewRootForTest).view
            val early = runOnUiThread {
                val alpha = incoming.computeEffectiveAlpha()
                check(alpha in 0f..0.15f && alpha > 0f) { "Expected early fade, alpha=$alpha" }
                val provider = requireNotNull(view.accessibilityNodeProvider)
                val visible = provider.createAccessibilityNodeInfo(incoming.id)?.isVisibleToUser
                val focused = provider.performAction(incoming.id, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
                val clicked = provider.performAction(incoming.id, AccessibilityNodeInfo.ACTION_CLICK, null)
                println("alpha=$alpha, visibleToUser=$visible, accessibilityFocus=$focused, click=$clicked, callbacks=$clicks")
                focused || clicked || clicks != 0
            }
            mainClock.advanceTimeBy(256)
            val settled = checkNotNull(node())
            runOnUiThread {
                check(settled.computeEffectiveAlpha() >= .99f)
                val provider = requireNotNull(view.accessibilityNodeProvider)
                provider.performAction(settled.id, AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS, null)
                assertTrue("Settled control can take accessibility focus",
                    provider.performAction(settled.id, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null))
                val before = clicks
                assertTrue("Settled control accepts an accessibility click",
                    provider.performAction(settled.id, AccessibilityNodeInfo.ACTION_CLICK, null))
                check(clicks == before + 1)
                assertTrue("Settled control can take keyboard focus", first.requestFocus())
                assertTrue("Settled controls can be traversed", moveRight())
            }
            onNodeWithTag("second").assertIsFocused()
            assertFalse("Android accessibility focused or activated the control before the fade completed", early)
        } finally {
            mainClock.autoAdvance = true
        }
    }

    @Test fun reducedMotionUsesAShortLateContentFade() = f101Window(motionScale = 0f) {
        val ready = mutableStateOf<String?>(null)
        setContent { Arriving(ready.value) { Box(Modifier.size(64.dp).testTag("incoming")) } }
        mainClock.autoAdvance = false
        try {
            mainClock.advanceTimeBy(608)
            check(onAllNodes(hasTestTag("loading"), useUnmergedTree = true).fetchSemanticsNodes().size == 1)
            runOnUiThread { ready.value = "ready" }
            val alphas = List(16) {
                mainClock.advanceTimeByFrame()
                val node = onAllNodes(hasTestTag("incoming"), useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()
                runOnUiThread { node?.computeEffectiveAlpha() ?: 0f }
            }
            assertTrue("Reduced-motion alpha samples: $alphas",
                alphas.last() >= .99f && alphas.any { it > .001f && it < .99f })
        } finally {
            mainClock.autoAdvance = true
        }
    }

    @Test fun failedEndlessHistoryReadStillShowsStatsAndHome() = f101Window { prefs ->
        val unreadable = object : SharedPreferences by prefs {
            override fun getInt(key: String?, defValue: Int): Int {
                if (Thread.currentThread().stackTrace.any {
                    it.methodName == "endlessSolved" && it.className.endsWith(".ProgressStore")
                }) error("Injected Stats Endless history read failure")
                return prefs.getInt(key, defValue)
            }
        }
        f101App(unreadable)
        f101Tap("stats")
        val host = requireNotNull(activity)
        waitUntilAtLeastOneExists(hasText(host.getString(R.string.stats_unavailable)), 5_000)
        f101Tap("home")
        waitUntilAtLeastOneExists(hasTestTag("home-screen"), 5_000)
    }
}
