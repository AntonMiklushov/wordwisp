package com.miklushov.wordwisp.ui

import android.content.pm.ActivityInfo.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.test.core.app.ActivityScenario
import com.miklushov.wordwisp.*
import org.junit.Assert.*
import org.junit.Test
import org.robolectric.annotation.GraphicsMode
import kotlinx.coroutines.flow.flowOf
import com.miklushov.wordwisp.engine.*
import androidx.window.layout.*
import androidx.core.view.WindowCompat
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.activity.ComponentActivity
import android.graphics.Rect
import android.content.Context
import android.app.Activity
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w393dp-h873dp-port-mdpi")
class FitRotationTest {
    @Test fun portraitLockDefaultsOffSurvivesRestartAndUnlocks() = watchdog("lock portrait") {
        for ((language, label) in listOf("en" to "Lock portrait", "ru" to "Только вертикально")) lock(language, label)
    }

    private fun lock(language: String, label: String) {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("wordwisp", 0)
        check(prefs.edit().clear().currentTestInstall().putString(LANGUAGE_KEY, language)
            .putBoolean("yo", false).commit())
        runEmptyComposeUiTest {
            fun await(tag: String) =
                waitUntilAtLeastOneExists(hasTestTag(tag), timeoutMillis = 10000, useUnmergedTree = true)
            fun ActivityScenario<MainActivity>.verify(locked: Boolean) = onActivity {
                val actual = it.requestedOrientation
                if (locked) assertEquals("$language locked", SCREEN_ORIENTATION_PORTRAIT, actual)
                else assertTrue("$language expected rotation, got $actual",
                    actual in listOf(SCREEN_ORIENTATION_UNSPECIFIED, SCREEN_ORIENTATION_USER))
            }
            fun openSettings() {
                await("settings")
                onNodeWithTag("settings", true).performClick()
                await("settings-screen")
            }
            fun tile() = onNodeWithText(label)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                openSettings()
                scenario.verify(false)
                tile().assertIsDisplayed().assertHasClickAction().assertIsOff()
                val sound = onNodeWithTag("setting:sound").fetchSemanticsNode().size
                val lock = tile().fetchSemanticsNode().size
                // Two columns share an odd width, so one of them is a pixel wider.
                assertTrue("Tile size differs $sound $lock",
                    sound.height == lock.height && kotlin.math.abs(sound.width - lock.width) <= 1)
                tile().performClick()
                waitForIdle()
                scenario.verify(true)
                tile().assertIsOn()
                scenario.recreate()
                scenario.verify(true)
            }
            // A cold start is locked before any settings page is opened.
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                await("settings")
                scenario.verify(true)
                openSettings()
                tile().assertIsOn().performClick()
                waitForIdle()
                scenario.verify(false)
                scenario.recreate()
                scenario.verify(false)
                tile().assertIsOff()
            }
        }
    }

    // D4. Guard: a half-folded window wider than tall keeps the grid above the hinge, never side by side.
    @Test @Config(qualifiers = "en-rUS-w820dp-h712dp-land-mdpi")
    fun tabletopKeepsGridAboveHinge() = watchdog("tabletop") {
        val hinge = object : FoldingFeature {
            override val bounds get() = Rect(0, 356, 820, 356)
            override val isSeparating = true
            override val occlusionType = FoldingFeature.OcclusionType.NONE
            override val orientation = FoldingFeature.Orientation.HORIZONTAL
            override val state = FoldingFeature.State.HALF_OPENED
        }
        val info = flowOf(WindowLayoutInfo(listOf(hinge)))
        WindowInfoTracker.overrideDecorator(object : WindowInfoTrackerDecorator {
            override fun decorate(tracker: WindowInfoTracker): WindowInfoTracker = object : WindowInfoTracker by tracker {
                override fun windowLayoutInfo(activity: Activity) = info
                override fun windowLayoutInfo(context: Context) = info
            }
        })
        try {
            runAndroidComposeUiTest<ComponentActivity> {
                val host = requireNotNull(activity)
                val prefs = host.getSharedPreferences("fit-tabletop", 0)
                check(prefs.edit().clear().currentTestInstall().putString(LANGUAGE_KEY, "en").commit())
                ProgressStore(prefs, "en").openBoard(dailyKey(1, Tier.MEDIUM))
                runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
                val engine = host.assets.readEngine("en")
                setContent { App(prefs, today = { launchDate.plusDays(1) }) { Result.success(engine) } }
                waitUntilAtLeastOneExists(hasTestTag("wheel"), timeoutMillis = 10000, useUnmergedTree = true)
                waitForIdle()
                val grid = onNodeWithTag("grid", true).fetchSemanticsNode().boundsInWindow
                val wheel = onNodeWithTag("wheel", true).fetchSemanticsNode().boundsInWindow
                assertTrue("Grid $grid / wheel $wheel cross the hinge", grid.bottom <= 357 && wheel.top >= 355)
            }
        } finally {
            WindowInfoTracker.reset()
        }
    }
}
