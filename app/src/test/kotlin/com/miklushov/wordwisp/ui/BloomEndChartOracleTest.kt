package com.miklushov.wordwisp.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
class BloomEndChartOracleTest {
    @Test fun datedBarsGrowAndHighlightTheCurrentRun() = withResult(score = 120) {
        val chart = onNodeWithTag("stats-chart:bloom", useUnmergedTree = true)
        val description = chart.fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
        val values = listOf(95, 180, 120)
        val labels = values.mapIndexed { i, value -> "$value · ${launchDate.plusDays(i.toLong())}" }
        val positions = labels.map(description::indexOf)
        assertTrue("Expected a dated summary in chronological order: $description",
            positions.first() >= 0 && positions.zipWithNext().all { (a, b) -> a < b })
        assertTrue(description, "This run" in description)
        fun bars() = values.indices.map { onNodeWithTag("stats-bar:bloom:$it", useUnmergedTree = true).fetchSemanticsNode() }
        val initial = bars().map { it.size.height }
        mainClock.advanceTimeBy(1_000)
        val settled = bars()
        assertTrue("Bars must grow on entry: $initial -> ${settled.map { it.size.height }}",
            initial.zip(settled).all { (before, after) -> before < after.size.height })
        for ((i, value) in values.withIndex()) {
            assertEquals(settled[1].size.height * value / 180.0, settled[i].size.height.toDouble(), 1.0)
        }
        assertEquals(listOf(2), settled.indices.filter { settled[it].config.getOrNull(SemanticsProperties.Selected) == true })
        mainClock.autoAdvance = true
        onNodeWithTag("bloom-top:1", useUnmergedTree = true).performScrollTo()
            .assertIsDisplayed().assertTextContains(labels.last(), substring = true)
    }

    @Test fun aRunOutsideTheTopScoresDoesNotHighlightAnotherRun() = withResult(score = 80, full = true) {
        val chart = onNodeWithTag("stats-chart:bloom", useUnmergedTree = true).fetchSemanticsNode()
        val description = chart.config[SemanticsProperties.ContentDescription].single()
        assertFalse(description, "This run" in description)
        for (i in 0 until 10) {
            val bar = onNodeWithTag("stats-bar:bloom:$i", useUnmergedTree = true).fetchSemanticsNode()
            assertFalse(bar.config.getOrNull(SemanticsProperties.Selected) == true)
        }
    }

    private fun withResult(score: Int, full: Boolean = false, test: ComposeUiTest.() -> Unit) =
        runAndroidComposeUiTest<ComponentActivity> {
            val host = requireNotNull(activity)
            val prefs = host.getSharedPreferences("bloom-chart-oracle", Context.MODE_PRIVATE)
            val engine = host.assets.readEngine("en")
            val date = launchDate.plusDays(2)
            val ended = date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() + 150_000
            val start = BloomRun.start(engine, 42, ended - 150_000)
            val run = start.copy(score = score, hp = 0.0, at = ended, ended = ended)
            val store = ProgressStore(prefs)
            val results = if (full) (0 until 10).joinToString(",") { i ->
                "[${200 - i * 10},\"${date.minusDays(1L + i)}\"]"
            } else "[180,\"${date.minusDays(1)}\"],[120,\"$date\"],[95,\"${date.minusDays(2)}\"]"
            check(prefs.edit().currentTestInstall().putString("game-language", "en")
                .putBoolean("sound", false).putBoolean("haptics", false)
                .putString("bloom-top", "[$results]").commit())
            store.openBoard("bloom")
            runBlocking { checkNotNull(store.saveBloom(BloomSave(run, Stamp(ended, ended, 1)), false, null)) }
            mainClock.autoAdvance = false
            setContent { App(engine, prefs, { date }, { ended }, { ended }, { 1 }) }
            waitUntil(timeoutMillis = 5_000) {
                if (onAllNodes(hasTestTag("bloom-result"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()) true
                else { mainClock.advanceTimeByFrame(); false }
            }
            test()
        }
}
