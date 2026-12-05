package com.miklushov.wordwisp.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.PixelMap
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
import kotlin.math.roundToInt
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
    @Test fun todayDotKeepsItsRingAndShowsASolveInAnotherTier() = runAndroidComposeUiTest<ComponentActivity> {
        showHome(solvedSeconds = 25, priorSolve = true)
        mainClock.advanceTimeBy(300)
        val pixels = onRoot().captureToImage().toPixelMap()
        val dots = motionTag("week").fetchSemanticsNode().children
        val earlierBounds = dots[1].boundsInRoot
        val today = dots[2]
        val todayBounds = today.boundsInRoot
        val state = today.config[SemanticsProperties.StateDescription]
        val ring = pixels.contrastAt(todayBounds, 0f)
        val earlierRing = pixels.contrastAt(earlierBounds, 0f)
        val fill = pixels.contrastAt(todayBounds, .75f)
        val earlierFill = pixels.contrastAt(earlierBounds, .75f)
        assertTrue("Today's ring should remain visible: ring=$ring, earlier=$earlierRing", ring > earlierRing + .1f)
        assertTrue("Hard solved, Medium selected: today's state='$state', fill=$fill, solved fill=$earlierFill",
            state.contains(RuntimeEnvironment.getApplication().getString(R.string.solved_state), ignoreCase = true) &&
                earlierFill > .1f && fill >= earlierFill * .75f)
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

    private fun AndroidComposeUiTest<ComponentActivity>.showHome(solvedSeconds: Int, priorSolve: Boolean = false, fontScale: Float = 1f) {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences("f129-home", Context.MODE_PRIVATE)
        val day = 9
        val editor = prefs.edit().clear().currentTestInstall().putString(LANGUAGE_KEY, "en")
            .putString("result:daily:${dailyId(day, Tier.HARD)}", "[$solvedSeconds,1]")
        if (priorSolve) editor.putString("result:daily:${dailyId(day - 1, Tier.EASY)}", "[24,1]")
        check(editor.commit())
        val store = ProgressStore(prefs)
        store.saveSettings(GameSettings(theme = "light", sound = false, haptics = false))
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

    private fun PixelMap.contrastAt(dot: Rect, fraction: Float): Float {
        val left = dot.left.roundToInt()
        val top = dot.top.roundToInt()
        val background = this[left, top]
        val pixel = this[left + (fraction * dot.width).toInt(), top + (dot.height / 2).toInt()]
        return abs(pixel.red - background.red) + abs(pixel.green - background.green) + abs(pixel.blue - background.blue)
    }
}
