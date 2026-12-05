package com.miklushov.wordwisp.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.Tier
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** AGENTS.md: nothing disappears silently in a single frame. A slider change swaps the Home silhouette. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-port-notnight-mdpi")
class F126SilhouetteTest {
    @Test fun theOldSilhouetteDoesNotVanishInOneFrame() = runAndroidComposeUiTest<ComponentActivity> {
        val engine = RuntimeEnvironment.getApplication().assets.readEngine("en")
        val prefs = requireNotNull(activity).getSharedPreferences("f126-silhouette", Context.MODE_PRIVATE)
        prefs.edit().clear().currentTestInstall().putString(LANGUAGE_KEY, "en").commit()
        val store = ProgressStore(prefs, "en")
        store.saveSettings(GameSettings(theme = "light", sound = false, haptics = false))
        for (t in listOf(Tier.MEDIUM, Tier.HARD)) store.rememberLevel("daily:${dailyId(9, t)}", engine.daily(t, 9))
        store.openBoard("home")
        setContent { App(prefs, today = { launchDate.plusDays(9) }) { Result.success(engine) } }
        waitUntilAtLeastOneExists(hasTestTag("home-screen"), 10_000)
        waitForIdle()
        mainClock.autoAdvance = false
        // Pixels that differ from the card behind the silhouette (the corner pixel).
        fun inked(): Int {
            val image = onNodeWithTag("daily-preview", useUnmergedTree = true).captureToImage().toPixelMap()
            val card = image[0, 0].toArgb()
            return (0 until image.height).sumOf { y -> (0 until image.width).count { x -> image[x, y].toArgb() != card } }
        }
        assertTrue("A silhouette is shown first", inked() > 1000)
        onNodeWithTag("difficulty").performSemanticsAction(SemanticsActions.SetProgress) { it(Tier.HARD.ordinal.toFloat()) }
        val frames = List(10) { mainClock.advanceTimeByFrame(); inked() }
        assertTrue("The silhouette is blank for a frame after the slider change; inked per frame: $frames", frames.all { it > 0 })
    }
}
