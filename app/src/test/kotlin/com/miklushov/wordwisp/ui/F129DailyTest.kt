package com.miklushov.wordwisp.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.Density
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.R
import com.miklushov.wordwisp.dailyDate
import com.miklushov.wordwisp.dailyId
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.readEngine
import kotlin.math.abs
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w320dp-h900dp-port-notnight-mdpi")
class F129DailyTest {
    @Test fun todayDotKeepsItsRingAndShowsASolveInAnotherTier() {
        for (theme in listOf("light", "dark")) runAndroidComposeUiTest<ComponentActivity> {
            showHome(solvedSeconds = 25, priorSolve = true, theme = theme)
            mainClock.advanceTimeBy(300)
            val pixels = onRoot().captureToImage().toPixelMap()
            val days = (7..9).map { motionTag("day:$it").fetchSemanticsNode() }
            val state = days.last().config[SemanticsProperties.StateDescription]
            assertTrue("$theme Hard solved, Medium selected: $state",
                state.contains(RuntimeEnvironment.getApplication().getString(R.string.solved_state), ignoreCase = true))
            // At mdpi sample the outline against its gap, and each mark against its own fill.
            fun contrast(day: Int, x: Int, y: Int, backgroundX: Int): Float {
                val bounds = days[day].boundsInRoot
                val left = bounds.left.toInt()
                val row = bounds.top.toInt() + y
                val a = pixels[left + x, row]
                val b = pixels[left + backgroundX, row]
                return abs(a.red - b.red) + abs(a.green - b.green) + abs(a.blue - b.blue)
            }
            val rings = days.indices.map { contrast(it, 2, 24, 4) }
            val dots = days.indices.map { contrast(it, 24, 37, 17) }
            assertTrue("$theme today needs a distinct outline: $rings", rings[2] > maxOf(rings[0], rings[1]) + .1f)
            assertTrue("$theme missed, solved and solved today marks: $dots",
                dots[1] > dots[0] + .1f && dots[2] >= dots[1] * .75f)
        }
    }

    @Test fun longSolveTimeKeepsTheCardAndSliderStillAt320Dp() = runAndroidComposeUiTest<ComponentActivity> {
        showHome(solvedSeconds = 123 * 60 + 45, fontScale = .79f)
        val app = RuntimeEnvironment.getApplication()
        val card = motionTag("daily-card")
        val slider = motionTag("difficulty")
        onNodeWithText(app.getString(R.string.play), useUnmergedTree = true).assertExists()
        val beforeCard = card.fetchSemanticsNode().boundsInRoot
        val beforeSlider = slider.fetchSemanticsNode().boundsInRoot
        f101SelectTier(Tier.HARD)
        mainClock.advanceTimeBy(300)
        onNodeWithText(app.getString(R.string.solved_time, "123:45"), useUnmergedTree = true).assertExists()
        val afterCard = card.fetchSemanticsNode().boundsInRoot
        val afterSlider = slider.fetchSemanticsNode().boundsInRoot
        assertTrue("123:45 moved the 320 dp Home layout: card $beforeCard -> $afterCard, slider $beforeSlider -> $afterSlider",
            beforeCard == afterCard && beforeSlider == afterSlider)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.showHome(solvedSeconds: Int, priorSolve: Boolean = false, fontScale: Float = 1f, theme: String = "light") {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences("f129-home", Context.MODE_PRIVATE)
        val day = 9
        val editor = prefs.edit().clear().currentTestInstall().putString(LANGUAGE_KEY, "en")
            .putString("result:daily:${dailyId(day, Tier.HARD)}", "[$solvedSeconds,1]")
        if (priorSolve) editor.putString("result:daily:${dailyId(day - 1, Tier.EASY)}", "[24,1]")
        check(editor.commit())
        val store = ProgressStore(prefs)
        store.saveSettings(GameSettings(theme = theme, sound = false, haptics = false))
        store.saveDifficulty(Tier.MEDIUM)
        val engine = app.assets.readEngine("en")
        for (tier in listOf(Tier.MEDIUM, Tier.HARD)) {
            store.rememberLevel("daily:${dailyId(day, tier)}", engine.daily(tier, day))
        }
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                App(prefs, today = { dailyDate(day) }) { Result.success(engine) }
            }
        }
        waitForIdle()
    }
}
