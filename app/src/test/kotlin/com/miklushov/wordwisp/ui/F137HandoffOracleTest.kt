package com.miklushov.wordwisp.ui

import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.unit.dp
import com.miklushov.wordwisp.R
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class F137HandoffOracleTest {
    @Test fun nearlyInvisibleContentCannotTakeInputFocus() = f101Window {
        val value = mutableStateOf<String?>(null)
        val focus = FocusRequester()
        setContent {
            Arriving(value.value) {
                Box(Modifier.size(56.dp).background(Color.Black).testTag("arriving-control")
                    .focusRequester(focus).focusable())
            }
        }
        fun alpha() = effectiveAlpha("arriving-control")
        mainClock.autoAdvance = false
        try {
            mainClock.advanceTimeBy(608)
            check(alpha() == null)
            runOnUiThread { value.value = "ready" }
            var incoming = 0f
            repeat(12) {
                if (incoming == 0f) {
                    mainClock.advanceTimeByFrame()
                    incoming = alpha() ?: 0f
                }
            }
            check(incoming > 0f && incoming <= .15f) { "Expected nearly invisible content, alpha=$incoming" }
            val focused = runOnUiThread { focus.requestFocus() }
            mainClock.advanceTimeBy(240)
            check(alpha()!! >= .99f)
            assertTrue("Settled content should accept focus", runOnUiThread { focus.requestFocus() })
            assertFalse("Input focus acquired at alpha=$incoming (requestFocus=$focused)", focused)
        } finally {
            mainClock.autoAdvance = true
        }
    }

    @Test fun failedStatsHistoryKeepsThePinnedHomeAction() = f101Window { prefs ->
        val unreadable = object : SharedPreferences by prefs {
            override fun getAll(): MutableMap<String, *> {
                if (Thread.currentThread().stackTrace.any {
                    it.methodName == "history" && it.className.endsWith(".ProgressStore")
                }) error("Injected Stats history read failure")
                return prefs.all
            }
        }
        f101App(unreadable)
        f101Tap("stats")
        val host = requireNotNull(activity)
        waitUntilAtLeastOneExists(hasText(host.getString(R.string.stats_unavailable)), 5_000)
        mainClock.advanceTimeBy(640)
        val homeActions = onAllNodes(hasTestTag("home"), useUnmergedTree = true).fetchSemanticsNodes().size
        runOnUiThread { host.onBackPressedDispatcher.onBackPressed() }
        waitUntilAtLeastOneExists(hasTestTag("home-screen"), 5_000)
        assertTrue("Stats error has $homeActions pinned Home actions. Android Back returned to Home.",
            homeActions == 1)
    }

    private fun ComposeUiTest.effectiveAlpha(tag: String): Float? {
        val node = onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()
        return runOnUiThread { node?.computeEffectiveAlpha() }
    }
}
