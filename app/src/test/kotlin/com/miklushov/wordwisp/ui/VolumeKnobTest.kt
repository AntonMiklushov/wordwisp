package com.miklushov.wordwisp.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import com.miklushov.wordwisp.ProgressStore
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class VolumeKnobTest {
    private fun ComposeUiTest.knob() = onNodeWithTag("setting:volume", true)

    /** Circles the knob by [degrees], clockwise when positive, from the lower left, with the finger outside the dial. */
    private fun ComposeUiTest.circle(degrees: Int, lift: Boolean = true) = knob().performTouchInput {
        fun at(angle: Int) = (angle * PI / 180).let { center + Offset(cos(it).toFloat(), sin(it).toFloat()) * (width * .45f) }
        down(at(135))
        val way = if (degrees < 0) -1 else 1
        for (turned in 5..degrees * way step 5) moveTo(at(135 + turned * way))
        if (lift) up()
    }

    @Test fun circlingTheKnobStepsTheVolumeAndKeepsIt() = f101Window(F101Window(390, 844, 1f, "en")) { prefs ->
        val store = ProgressStore(prefs)
        f101App(prefs)
        f101Tap("settings")
        assertEquals("A new install plays as loud as before", USUAL_VOLUME, store.settings().volume)
        circle(90)
        waitForIdle()
        assertEquals(USUAL_VOLUME + 3, store.settings().volume)
        assertEquals("90%", knob().fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        circle(300)
        waitForIdle()
        assertEquals("The dial stops at the loudest step", VOLUMES.last, store.settings().volume)
        circle(-300)
        waitForIdle()
        assertEquals("The dial stops at the quietest step", VOLUMES.first, store.settings().volume)
        assertTrue("Turning is not the tile's tap", store.settings().sound)
    }

    @Test fun aTapOnTheKnobIsTheTilesAndATurnSwitchesSoundOn() = f101Window(F101Window(390, 844, 1f, "ru")) { prefs ->
        val store = ProgressStore(prefs, "ru")
        f101App(prefs)
        f101Tap("settings")
        knob().performTouchInput { click() }
        waitForIdle()
        assertFalse("A tap on the knob switches the sound like the rest of its tile", store.settings().sound)
        assertEquals(USUAL_VOLUME, store.settings().volume)
        circle(-60)
        waitForIdle()
        assertTrue("A turn switches the sound on", store.settings().sound)
        assertEquals(USUAL_VOLUME - 2, store.settings().volume)
    }

    @Test fun everyStepIsHeardAndTalkBackCanSetIt() = f101Window(F101Window(390, 844, 1f, "en")) { prefs ->
        val store = ProgressStore(prefs)
        f101App(prefs)
        f101Tap("settings")
        waitForIdle()
        val before = feedbackRequests
        circle(60, lift = false)
        waitForIdle()
        assertTrue("A turn is silent", feedbackRequests > before)
        knob().performTouchInput { up() }
        assertEquals("Volume", knob().fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single())
        knob().performSemanticsAction(SemanticsActions.SetProgress) { it(3f) }
        waitForIdle()
        assertEquals(3, store.settings().volume)
    }

    @Test fun stepsAreEvenAndTheUsualOneChangesNothing() {
        val steps = VOLUMES.map(::gain)
        assertEquals("The loudest step plays the clip as made", 1f, steps.last(), 1e-6f)
        for ((quiet, loud) in steps.zipWithNext()) assertEquals(1.3335f, loud / quiet, .001f)
    }
}
