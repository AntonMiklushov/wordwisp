package com.miklushov.wordwisp.ui

import android.content.ContentResolver
import android.content.Context
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.miklushov.wordwisp.engine.BloomRules
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.launchDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
class F10PlayerTest {
    @Test fun missingBootCountAfterReportedZeroUsesWallTime() = withBloom(bootCount = 0) { resolver, restart ->
        assertTrue(Settings.Global.putString(resolver, Settings.Global.BOOT_COUNT, null))
        assertNull(Settings.Global.getString(resolver, Settings.Global.BOOT_COUNT))
        restart(3_600_000, 1_000)

        assertTrue("Bloom survived 120 seconds of wall time with no boot count (HP ${hp()})", exists("bloom-result"))
    }

    @Test fun unknownBootCountResumesWallDrainAfterRollback() = withBloom(bootCount = -1) { _, restart ->
        restart(-3_600_000, 0)
        assertEquals("The rollback itself consumes zero HP", .5, hp()!!.toDouble(), .001)
        restart(10_000, 10_000)

        assertEquals("Bloom must drain for the 10 seconds after rollback",
            .5 - 10 * BloomRules.drainPerSecond(1), hp()!!.toDouble(), .001)
    }

    private fun withBloom(
        bootCount: Int,
        test: ComposeUiTest.(ContentResolver, (wallDelta: Long, monotonicDelta: Long) -> Unit) -> Unit,
    ) = runAndroidComposeUiTest<ComponentActivity> {
        val host = requireNotNull(activity)
        val resolver = host.contentResolver
        check(Settings.Global.putInt(resolver, Settings.Global.BOOT_COUNT, bootCount))
        val prefs = host.getSharedPreferences("F10", Context.MODE_PRIVATE)
        check(prefs.edit().clear().currentTestInstall().putString("active-board", "bloom").putBoolean("sound", false)
            .putBoolean("haptics", false).commit())
        fun asset(name: String) = host.assets.open("$name.bin").use { it.readBytes() }
        val engine = Engine(asset("lexicon"), asset("certified"), asset("dailies"))
        val session = mutableIntStateOf(0)
        var wall = 1_800_000_000_000L
        var monotonic = 100_000L
        setContent {
            key(session.intValue) { App(engine, prefs, { launchDate }, { wall }, { monotonic }) }
        }
        awaitBloom()
        assertEquals(.5f, hp()) // v2 start HP
        test(resolver) { wallDelta, monotonicDelta ->
            runOnIdle {
                wall += wallDelta
                monotonic += monotonicDelta
                session.intValue++
            }
            waitForIdle()
            awaitBloom()
        }
    }

    private fun ComposeUiTest.awaitBloom() = waitUntil(timeoutMillis = 5_000) {
        exists("hp") || exists("bloom-result")
    }

    private fun ComposeUiTest.exists(tag: String) =
        onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.hp() = onAllNodesWithTag("hp", useUnmergedTree = true)
        .fetchSemanticsNodes().singleOrNull()?.config?.get(SemanticsProperties.ProgressBarRangeInfo)?.current
}
