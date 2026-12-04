package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.res.Configuration
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.MainActivity
import com.miklushov.wordwisp.PROGRESS_PREFS
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.engine.Tier
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class, InternalComposeTracingApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F105SliderTest {
    @Test fun aFastDragTicksEachCrossedStopBeforeRelease() = f101Window {
        val ticks = mutableListOf<Int>()
        setContent {
            CompositionLocalProvider(LocalFeedback provides { beat, index ->
                if (beat == Beat.Select) ticks += index
            }) {
                DifficultySlider(Tier.EASY, remember { Animatable(0f) }, rememberPalette(),
                    false, Modifier) {}
            }
        }
        val slider = motionTag("difficulty")
        slider.performTouchInput {
            down(Offset(24f, bottom - 16f))
            moveTo(Offset(width - 24f, bottom - 16f))
        }
        val crossed = runOnIdle { ticks.toList() }
        slider.performTouchInput { up() }
        assertEquals("A drag spanning the full track requests a tick for each crossed stop",
            listOf(1, 2, 3), crossed)
    }

    @Test
    @Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
    fun rotatingDuringACancelledDragAndRecreatingUsesTheSavedDifficulty() = runEmptyComposeUiTest {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)
        check(prefs.edit().clear().putString(LANGUAGE_KEY, "en")
            .putBoolean("sound", false).putBoolean("haptics", false).commit())
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            waitUntilAtLeastOneExists(hasTestTag("difficulty"), 5_000)
            val slider = motionTag("difficulty").assertIsDisplayed()
            slider.performTouchInput {
                down(Offset(width / 3f, bottom - 16f))
                moveTo(Offset(width - 24f, bottom - 16f))
            }
            assertFalse("Dragging must not save an uncommitted tier", prefs.contains("difficulty"))
            runOnUiThread {
                controller.configurationChange(Configuration(controller.get().resources.configuration).apply {
                    orientation = Configuration.ORIENTATION_LANDSCAPE
                    screenWidthDp = 844
                    screenHeightDp = 390
                })
                assertEquals(Configuration.ORIENTATION_LANDSCAPE, controller.get().resources.configuration.orientation)
            }
            slider.performTouchInput { cancel() }
            runOnUiThread { controller.recreate() }
            waitUntilAtLeastOneExists(hasTestTag("difficulty"), 5_000)
            assertEquals(Tier.MEDIUM, ProgressStore(prefs).difficulty())
            assertEquals("Medium", slider.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        }
    }

    @Test fun countsAppHomeAndSliderBodiesDuringDragAndSpring() = f101Window { prefs ->
        f101App(prefs)
        val names = listOf("App", "HomeScreen", "DifficultySlider")
        val counts = IntArray(names.size)
        val tracer = object : CompositionTracer {
            override fun isTraceInProgress() = true
            override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
                val i = names.indexOf(info.substringBefore(" (").substringAfterLast('.'))
                if (i >= 0) counts[i]++
            }
            override fun traceEventEnd() = Unit
        }
        val slider = motionTag("difficulty").assertIsDisplayed()
        mainClock.autoAdvance = false
        runOnUiThread { Composer.setTracer(tracer) }
        try {
            slider.performTouchInput { down(Offset(width * .38f, bottom - 16f)) }
            repeat(12) { sample ->
                slider.performTouchInput { moveTo(Offset(width * (.44f + .027f * sample), bottom - 16f)) }
                mainClock.advanceTimeByFrame()
            }
            val drag = runOnUiThread { counts.toList().also { counts.fill(0) } }
            assertEquals("Drag must leave the saved stop on Medium", 1f,
                slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current, .01f)
            slider.performTouchInput { up() }
            mainClock.advanceTimeBy(640)
            val spring = runOnUiThread { counts.toList() }
            println("F105 body counts ${names.joinToString()}: drag=$drag; spring=$spring")
            assertEquals("Release must commit Hard so the probe exercises a settling spring", 2f,
                slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current, .01f)
        } finally {
            runOnUiThread { Composer.setTracer(null) }
            mainClock.autoAdvance = true
        }
    }
}
