package com.miklushov.wordwisp.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// The painted accent cap supplies the endpoint. The test needs no production hook.
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F35TailFollowTest {
    @Test fun tailFollowsEachFrameOfAContinuousDrag() = runAndroidComposeUiTest<ComponentActivity> {
        runOnUiThread { WindowCompat.setDecorFitsSystemWindows(requireNotNull(activity).window, false) }
        val accent = Color.Magenta
        setContent {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                PlayArea("STONE", 300.dp, 390.dp, 48.dp, false, 0,
                    rememberPalette(1).copy(accent = accent), { _, _ -> }, Modifier, null, {},
                ) { _, _, _ -> }
            }
        }

        val wheel = onNodeWithTag("wheel")
        val origin = wheel.fetchSemanticsNode().boundsInRoot.topLeft
        val letter = onNodeWithTag("letter:0", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
        val start = letter - origin
        val warm = start + Offset(36f, 0f)
        val step = 8
        val frames = 12
        fun leadingEdge(): Int {
            val pixels = onRoot().captureToImage().toPixelMap()
            val y = letter.y.toInt()
            val right = (origin.x + warm.x).toInt() + frames * step + 24
            return (right downTo letter.x.toInt()).first { pixels[it, y] == accent }
        }

        mainClock.autoAdvance = false
        wheel.performTouchInput { down(start) }
        mainClock.advanceTimeByFrame()
        wheel.performTouchInput { moveTo(warm, delayMillis = 16) }
        mainClock.advanceTimeBy(400)
        val initialEdge = leadingEdge()
        val capOverhang = initialEdge - (origin.x + warm.x)
        assertTrue("The stationary tail cap must be visible past the finger. Overhang=$capOverhang px",
            capOverhang in 1f..24f)

        val edges = (1..frames).map { frame ->
            wheel.performTouchInput { moveTo(warm + Offset((frame * step).toFloat(), 0f), delayMillis = 16) }
            mainClock.advanceTimeByFrame()
            leadingEdge()
        }
        wheel.performTouchInput { up() }

        val lag = edges.mapIndexed { index, edge -> (index + 1) * step - (edge - initialEdge) }
        val stopped = (listOf(initialEdge) + edges).zipWithNext().mapIndexedNotNull { index, (before, after) ->
            (index + 1).takeIf { after <= before }
        }
        // Allow two moves (16 px) plus 3 px for raster rounding and change in cap size.
        val maxLag = 2 * step + 3
        assertTrue("Tail must advance every frame and lag by at most $maxLag px. " +
            "Frames without forward motion=$stopped, lag per frame (px)=$lag",
            stopped.isEmpty() && lag.all { it <= maxLag })
    }
}
