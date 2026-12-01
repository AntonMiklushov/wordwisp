package com.miklushov.wordwisp.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.launchDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
class F53BloomHpVerifyTest {
    @Test fun tinyCappedGainDisplaysAPositiveAmount() = runAndroidComposeUiTest<ComponentActivity> {
        val host = requireNotNull(activity)
        runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
        val engine = host.motionEngine()
        val prefs = host.getSharedPreferences("f53-bloom-hp", Context.MODE_PRIVATE)
        check(prefs.edit().clear().putString(LANGUAGE_KEY, "en").commit())
        val now = 1_780_000_000_000L
        val run = BloomRun.start(engine, 1, now - 3).submit(engine, "this", now - 3).first
        assertEquals("Fixture restores full HP while stage one remains playable", 1, run.stage.stage)
        assertEquals(1.0, run.hp, 0.0)
        val gain = 1.0 - run.advance(now).hp
        assertTrue("Fixture permits a small positive gain", gain > 0 && gain < 0.00005)
        val stamp = Stamp(run.at, run.at, 1)
        checkNotNull(runBlocking { ProgressStore(prefs).saveBloom(BloomSave(run, stamp), false, null) })
        setContent {
            App(engine, prefs, today = { launchDate }, now = { now }, monotonic = { now }, bootCount = { 1 })
        }
        motionTag("mode:bloom").performClick()
        waitUntil("Bloom wheel is displayed", 5_000) { motionTagExists("wheel") }
        waitForIdle()
        motionTrace("hist", release = false)
        mainClock.autoAdvance = false
        motionTag("wheel").performTouchInput { up() }

        val gainLabel = onAllNodes(SemanticsMatcher("HP gain label") { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { text ->
                text.text.startsWith("+") && text.text.endsWith("%")
            }
        }, useUnmergedTree = true)
        var shown = ""
        waitUntil("The HUD shows a gain", 5_000) {
            mainClock.advanceTimeByFrame()
            shown = gainLabel.fetchSemanticsNodes().firstOrNull()?.config
                ?.getOrNull(SemanticsProperties.Text)?.single()?.text.orEmpty()
            shown.isNotEmpty()
        }
        val saved = checkNotNull(runBlocking { ProgressStore(prefs).bloom() }).run
        assertEquals("The submitted word filled the bar", 1.0, saved.hp, 0.0)
        assertFalse("Restoring ${gain * 100}% HP displayed $shown", Regex("""\+0(?:\.0+)?%""").matches(shown))
    }
}
