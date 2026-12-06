package com.miklushov.wordwisp.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.R
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
class F144PageHandoffOracleTest {
    @Test fun aCancelledPageFadeStillSettlesAndReleasesTheSnapshot() {
        var armed = false
        var cancelled = false
        val interruption = object : MotionDurationScale {
            override val scaleFactor: Float
                get() {
                    if (armed && Thread.currentThread().stackTrace.any {
                            it.className.startsWith("androidx.compose.animation.core.SuspendAnimation")
                        }) {
                        armed = false
                        cancelled = true
                        throw CancellationException("Interrupted page frame")
                    }
                    return 1f
                }
        }
        runAndroidComposeUiTest<ComponentActivity>(ComposeUiTestConfig(effectContext = interruption)) {
            val prefs = requireNotNull(activity).getSharedPreferences("f144", Context.MODE_PRIVATE)
            check(prefs.edit().clear().putString("game-language", "en").putBoolean("sound", false)
                .putBoolean("haptics", false).commit())
            f101App(prefs)
            val settings = motionTag("settings").performScrollTo()
            waitForIdle()
            mainClock.autoAdvance = false
            try {
                settings.performTouchInput { click() }
                repeat(3) { mainClock.advanceTimeByFrame() }
                motionTag("page-snapshot").assertExists()
                val incoming = motionTag("settings-screen").fetchSemanticsNode()
                val before = runOnUiThread { incoming.computeEffectiveAlpha() }
                assertTrue("The fixture needs a page in flight, alpha=$before", before in .01f..0.99f)
                runOnUiThread { armed = true }
                mainClock.advanceTimeBy(400)
                assertTrue("The injected interruption must be delivered", cancelled)
                val alpha = runOnUiThread { incoming.computeEffectiveAlpha() }
                val snapshot = motionTagExists("page-snapshot")
                assertTrue("After cancellation Settings alpha=$alpha, snapshot present=$snapshot",
                    alpha >= .999f && !snapshot)
            } finally {
                mainClock.autoAdvance = true
            }
        }
    }

    @Test fun aCustomRouteWithoutASavedBoardOpensHome() = f101Window { prefs ->
        val route = "custom:missing"
        val store = ProgressStore(prefs)
        store.openBoard(route)
        assertEquals(route, store.activeRoute())
        assertNull(store.level(route))
        val host = requireNotNull(activity)
        val engine = host.assets.readEngine("en")
        setContent { App(engine, prefs, today = { launchDate.plusDays(5) }) }
        val error = onAllNodes(hasText(host.getString(R.string.puzzle_unavailable)), useUnmergedTree = true)
        waitUntil("Home or Puzzle unavailable", 5_000) {
            motionTagExists("home-screen") || error.fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue("Custom route without a board should open Home (Puzzle unavailable visible=${error.fetchSemanticsNodes().isNotEmpty()})",
            motionTagExists("home-screen"))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun backMidFadeDoesNotShowThePageBeforeThePageBeingLeft() = f101Window { prefs ->
        f101App(prefs)
        f101Tap("settings")
        val settingsTitle = onNodeWithText("Settings", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val root = onRoot().fetchSemanticsNode().boundsInRoot
        val left = (settingsTitle.left - root.left).roundToInt()
        val top = (settingsTitle.top - root.top).roundToInt()
        val width = settingsTitle.width.roundToInt()
        val height = settingsTitle.height.roundToInt()
        fun titleCrop(): FloatArray {
            val pixels = onRoot().captureToImage().toPixelMap(left, top, width, height)
            return FloatArray(width * height) { index ->
                val color = pixels[index % width, index / width]
                (color.red + color.green + color.blue) / 3f
            }
        }
        val settings = titleCrop()
        f101Tap("about")
        val about = titleCrop()
        f101Tap("home")
        val home = titleCrop()
        val glyph = settings.indices.filter { about[it] - settings[it] > .4f && home[it] - settings[it] > .4f }
        assertTrue("Settings must have distinct title pixels in the control images", glyph.size > 10)
        f101Tap("settings")
        val aboutTile = motionTag("about").performScrollTo()
        waitForIdle()
        mainClock.autoAdvance = false
        try {
            aboutTile.performTouchInput { click() }
            repeat(3) { mainClock.advanceTimeByFrame() }
            motionTag("about-screen").assertExists()
            val aboutPose = motionTag("about-screen").fetchSemanticsNode()
            val aboutAlpha = runOnUiThread { aboutPose.computeEffectiveAlpha() }
            assertTrue("Back must interrupt the first fade, About alpha=$aboutAlpha", aboutAlpha in .01f..0.5f)
            val first = titleCrop()
            runOnUiThread { requireNotNull(activity).onBackPressedDispatcher.onBackPressed() }
            repeat(3) { mainClock.advanceTimeByFrame() }
            motionTag("home-screen").assertExists()
            motionTag("page-snapshot").assertExists()
            val second = titleCrop()
            fun ink(frame: FloatArray) = glyph.map { minOf(about[it], home[it]) - frame[it] }.average()
            assertTrue("Settings title ink before Back=${ink(first)}, on the second fade=${ink(second)}",
                ink(first) > .1 && ink(second) < .05)
        } finally {
            mainClock.autoAdvance = true
        }
    }
}
