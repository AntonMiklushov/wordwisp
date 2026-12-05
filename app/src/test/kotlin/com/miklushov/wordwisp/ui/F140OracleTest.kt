package com.miklushov.wordwisp.ui

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.SharedPreferences
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.R
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.dailyDate
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.readEngine
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
class F140OracleTest {
    @Test fun reversingAHandoffKeepsPartiallyVisibleControlsDeaf() = f101Window {
        val accessibility = requireNotNull(requireNotNull(activity).getSystemService(AccessibilityManager::class.java))
        shadowOf(accessibility).apply {
            setEnabledAccessibilityServiceList(listOf(AccessibilityServiceInfo()))
            setEnabled(true)
            setTouchExplorationEnabled(true)
        }
        val ready = mutableStateOf<String?>(null)
        val focus = FocusRequester()
        var clicks = 0
        setContent {
            Arriving(ready.value) {
                Box(Modifier.size(64.dp).testTag("handoff-control").focusRequester(focus)
                    .clickable { clicks++ }.semantics { contentDescription = "Open" })
            }
        }
        fun node() = onAllNodes(hasTestTag("handoff-control"), useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()
        mainClock.autoAdvance = false
        try {
            runOnUiThread { ready.value = "ready" }
            val incoming = (1..14).firstNotNullOf {
                mainClock.advanceTimeByFrame()
                node()?.takeIf { runOnUiThread { it.computeEffectiveAlpha() in .2f..0.8f } }
            }
            val view = (incoming.root as ViewRootForTest).view
            runOnUiThread { ready.value = null }
            var attemptedTap = false
            val violations = buildList {
                repeat(12) {
                    mainClock.advanceTimeByFrame()
                    val control = node() ?: return@repeat
                    val alpha = runOnUiThread { control.computeEffectiveAlpha() }
                    if (alpha <= .001f) return@repeat
                    val observation = runOnUiThread {
                        val provider = requireNotNull(view.accessibilityNodeProvider)
                        val keyboard = focus.requestFocus()
                        val screenReader = provider.performAction(control.id,
                            AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
                        val activated = provider.performAction(control.id, AccessibilityNodeInfo.ACTION_CLICK, null)
                        if (keyboard || screenReader || activated) "alpha=$alpha keyboard=$keyboard screenReader=$screenReader click=$activated"
                        else null
                    }
                    observation?.let(::add)
                    if (!attemptedTap) {
                        val before = clicks
                        motionTag("handoff-control").performTouchInput { click() }
                        if (clicks > before) add("alpha=$alpha touch activated")
                        attemptedTap = true
                    }
                }
            }
            val outgoingClicks = clicks
            runOnUiThread { ready.value = "ready again" }
            mainClock.advanceTimeBy(320)
            motionTag("handoff-control").performTouchInput { click() }
            assertTrue("A subsequent handoff must release its input shield", clicks == outgoingClicks + 1)
            assertTrue("The cancelled handoff exposed its outgoing control: $violations, callbacks=$outgoingClicks",
                violations.isEmpty() && outgoingClicks == 0)
        } finally {
            mainClock.autoAdvance = true
        }
    }

    @Test fun bloomKeepsValidRowsInStatsAndOnTheNextScoreWrite() = f101Window { prefs ->
        val old = listOf(750 to "2026-12-04", 500 to "2026-12-02")
        check(prefs.edit().putString("bloom-top", "[[750,\"2026-12-04\"],[],[500,\"2026-12-02\"]]").commit())
        val host = requireNotNull(activity)
        val date = dailyDate(5)
        val now = date.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val run = BloomRun.start(host.assets.readEngine("en"), 140L, now)
            .copy(score = 600, hp = 0.0, ended = now)
        fun shownScores(): List<Int> {
            waitUntil("Stats arrives", 5_000) { motionTagExists("stats-screen") }
            return motionTag("stats-chart:bloom").fetchSemanticsNode().config[SemanticsProperties.ContentDescription]
                .single().substringAfter(". ").split(", ").mapNotNull(String::toIntOrNull)
                .filter { it > 0 }.sortedDescending()
        }
        f101App(prefs)
        f101Tap("stats")
        val before = shownScores()
        f101Tap("home")
        runBlocking { checkNotNull(ProgressStore(prefs).saveBloom(BloomSave(run, Stamp(now, now, null)), true, null)) }
        val recorded = JSONArray(requireNotNull(prefs.getString("bloom-top", null)))
        val saved = (0 until recorded.length()).mapNotNull { index ->
            runCatching { recorded.getJSONArray(index).let { it.getInt(0) to it.getString(1) } }.getOrNull()
        }.sortedByDescending { it.first }
        f101Tap("stats")
        val after = shownScores()
        val expectedSaved = (old + (600 to date.toString())).sortedByDescending { it.first }
        assertEquals("Bloom scores shown before, stored after one record, and shown after reopening Stats",
            Triple(old.map { it.first }, expectedSaved, expectedSaved.map { it.first }), Triple(before, saved, after))
    }

    @Test fun unreadableDailyResultDoesNotHideAValidSolveOfTheSameDay() = f101Window { prefs ->
        val unreadableKeys = setOf("result:daily:4", "result:daily:2")
        val valid = listOf("daily:4:${Tier.MEDIUM.name}" to 95, "daily:3" to 200)
        val edit = prefs.edit()
        for (key in unreadableKeys) edit.putString(key, "[30,0]")
        for ((key, seconds) in valid) {
            edit.putString("result:$key", "[$seconds,0]")
            edit.putString("progress:$key", GameProgress(emptySet()).encode())
        }
        check(edit.commit())
        val unreadable = object : SharedPreferences by prefs {
            override fun getString(key: String?, defValue: String?): String? {
                if (key != null && key in unreadableKeys) error("Daily result could not be read")
                return prefs.getString(key, defValue)
            }
        }
        f101App(unreadable)
        f101Tap("stats")
        waitUntil("Stats arrives", 5_000) { motionTagExists("stats-screen") }
        val times = motionTag("stats-chart:time").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
        assertTrue("Both valid solve times must remain and unreadable times must be skipped: $times",
            times.contains("<1: 0") && times.contains("1–2: 1") && times.contains("3–5: 1"))
        val host = requireNotNull(activity)
        fun state(day: Int) = motionTag("stats-cal:${dailyDate(day)}").fetchSemanticsNode()
            .config[SemanticsProperties.StateDescription]
        val clean = host.getString(R.string.stats_clean)
        assertEquals("An unreadable tier must neither hide a valid clean solve nor mark another day solved",
            listOf(clean, clean, host.getString(R.string.stats_unplayed)), listOf(state(4), state(3), state(2)))
    }
}
