package com.miklushov.wordwisp.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.launchDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w360dp-h640dp-port-notnight-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F17PlayerTest {
    @Test fun homeBloomNameAndBestFitTogetherAtMaximumTextSize() = withHome {
        motionTag("mode:bloom").performScrollTo()
        assertFits("Bloom")
        assertFits("best 925")
    }

    @Test fun homeDailySolveTimeFitsAtMaximumTextSize() = withHome {
        val status = "Solved · 12:34"
        waitUntil("The solved status loads", 5_000) {
            onAllNodes(hasText(status), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        assertFits(status)
    }

    private fun ComposeUiTest.assertFits(text: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        onNodeWithText(text, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        assertFalse("\"$text\" is clipped in ${layout.size.width}px at 360×640 with 200% text", layout.hasVisualOverflow)
    }

    private fun withHome(test: ComposeUiTest.() -> Unit) {
        val original = RuntimeEnvironment.getFontScale()
        RuntimeEnvironment.setFontScale(2f)
        try {
            runAndroidComposeUiTest<ComponentActivity> {
                val host = requireNotNull(activity)
                runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
                val engine = host.motionEngine()
                val prefs = host.getSharedPreferences("f17-home", Context.MODE_PRIVATE)
                val store = ProgressStore(prefs)
                store.saveSettings(GameSettings(sound = false, haptics = false))
                val daily = engine.daily(Tier.MEDIUM, 0)
                store.finish(dailyKey(0, Tier.MEDIUM), 0, launchDate, GameProgress(daily.words.flatMap { it.cells() }.toSet()), 754_000)
                val run = BloomRun.start(engine, seed = 0L, now = 0L).advance(3_600_000) /* v2: ended */.copy(score = 925)
                runBlocking { store.saveBloom(BloomSave(run, Stamp(60_000, 60_000, 1)), record = true, confirmed = null) }
                setContent { App(engine, prefs, today = { launchDate }) }
                test()
            }
        } finally {
            RuntimeEnvironment.setFontScale(original)
        }
    }
}
