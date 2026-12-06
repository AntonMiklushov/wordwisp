package com.miklushov.wordwisp.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.dailyDate
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.readEngine
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
class F141OracleTest {
    @Test fun historyRowWithoutADateIsSkippedBeforeAndAfterRecording() = f101Window { prefs ->
        val store = ProgressStore(prefs)
        val date = dailyDate(5)
        val now = date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val old = """[[750,"2026-12-04"],[900,null],[500,"2026-12-02"]]"""
        check(prefs.edit().putString("bloom-top", old).commit())
        val before = store.readBloomScores().map { it.score to it.date }
        val engine = requireNotNull(activity).assets.readEngine("en")
        val run = BloomRun.start(engine, 141L, now).copy(score = 600, hp = 0.0, ended = now)
        runBlocking { checkNotNull(store.saveBloom(BloomSave(run, Stamp(now, now, null)), true, null)) }
        val after = store.readBloomScores().map { it.score to it.date }
        assertEquals("The date-less run must be absent from Stats and the next recorded history",
            listOf(750 to "2026-12-04", 500 to "2026-12-02") to
                listOf(750 to "2026-12-04", 600 to date.toString(), 500 to "2026-12-02"),
            before to after)
    }

    @Test fun outgoingContentLosesPreviouslyAcquiredFocusDuringTheFade() = f101Window {
        val ready = mutableStateOf<String?>("ready")
        val focus = FocusRequester()
        setContent {
            Arriving(ready.value) {
                Box(Modifier.size(64.dp).testTag("handoff-control").focusRequester(focus).focusable())
            }
        }
        assertTrue("The settled control can acquire focus", runOnIdle { focus.requestFocus() })
        assertEquals(true, motionTag("handoff-control").fetchSemanticsNode().config[SemanticsProperties.Focused])
        mainClock.autoAdvance = false
        try {
            runOnUiThread { ready.value = null }
            val alpha = outgoingAlpha()
            val node = motionTag("handoff-control").fetchSemanticsNode()
            assertEquals("Content must relinquish focus during the fade, alpha=$alpha",
                false, node.config[SemanticsProperties.Focused])
        } finally {
            mainClock.autoAdvance = true
        }
    }

    @Test fun cancelledReversalLeavesTheVisibleContentUsable() {
        var armed = false
        var cancelled = false
        val interruptedScale = object : MotionDurationScale {
            override val scaleFactor: Float
                get() {
                    if (armed && Thread.currentThread().stackTrace.any {
                            it.className.startsWith("androidx.compose.animation.core.SeekableTransitionState")
                        }) {
                        armed = false
                        cancelled = true
                        throw CancellationException("Interrupted handoff frame")
                    }
                    return 1f
                }
        }
        runAndroidComposeUiTest<ComponentActivity>(ComposeUiTestConfig(effectContext = interruptedScale)) {
            val ready = mutableStateOf<String?>("ready")
            var clicks = 0
            setContent {
                Arriving(ready.value) {
                    Box(Modifier.size(64.dp).testTag("handoff-control").clickable { clicks++ })
                }
            }
            val control = motionTag("handoff-control")
            control.performTouchInput { click() }
            assertEquals("Fixture starts with usable content", 1, clicks)
            mainClock.autoAdvance = false
            try {
                runOnUiThread { ready.value = null }
                outgoingAlpha()
                runOnUiThread {
                    armed = true
                    ready.value = "ready"
                }
                mainClock.advanceTimeBy(500)
                assertTrue("The handoff frame was interrupted", cancelled)
                control.performTouchInput { click() }
                assertEquals("The visible control should accept a tap after the interruption", 2, clicks)
            } finally {
                mainClock.autoAdvance = true
            }
        }
    }

    private fun ComposeUiTest.outgoingAlpha(): Float {
        val samples = mutableListOf<Float>()
        repeat(18) {
            mainClock.advanceTimeByFrame()
            if (motionTagExists("handoff-control")) {
                val node = motionTag("handoff-control").fetchSemanticsNode()
                val alpha = runOnUiThread { node.computeEffectiveAlpha() }
                if (alpha in .01f..0.99f) return alpha
                samples += alpha
            }
        }
        throw AssertionError("Expected an outgoing fade, observed alpha=$samples")
    }
}
