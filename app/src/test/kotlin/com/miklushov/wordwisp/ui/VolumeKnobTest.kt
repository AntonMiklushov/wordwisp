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

    private fun at(degrees: Int) = (degrees * PI / 180).let { Offset(cos(it).toFloat(), sin(it).toFloat()) }

    /** Circles the knob by [degrees], clockwise when positive, with the finger outside the dial. */
    private fun ComposeUiTest.circle(degrees: Int) = knob().performTouchInput {
        down(center + at(135) * (width * .45f))
        val way = if (degrees < 0) -1 else 1
        for (turned in 5..degrees * way step 5) moveTo(center + at(135 + turned * way) * (width * .45f))
        up()
    }

    private fun page(language: String, test: ComposeUiTest.(ProgressStore) -> Unit) =
        f101Window(F101Window(390, 844, 1f, language)) { prefs ->
            val store = ProgressStore(prefs, language)
            store.saveSettings(store.settings().copy(sound = true, haptics = true))
            f101App(prefs)
            f101Tap("settings")
            test(store)
        }

    @Test fun twoFullTurnsGoFromSilenceToFullVolume() = page("en") { store ->
        assertEquals("A new install plays as loud as before", USUAL_VOLUME, store.settings().volume)
        circle(-720)
        waitForIdle()
        assertEquals(0, store.settings().volume)
        assertFalse("Silence is the sound switched off", store.settings().sound)
        circle(360)
        waitForIdle()
        assertEquals("One turn is half the volume", 50, store.settings().volume)
        assertTrue("A turn up switches the sound on", store.settings().sound)
        circle(330)
        waitForIdle()
        assertTrue("Full volume before two turns", store.settings().volume < 100)
        circle(30)
        waitForIdle()
        assertEquals(100, store.settings().volume)
        circle(90)
        waitForIdle()
        assertEquals("The dial stops at the full volume", 100, store.settings().volume)
        assertEquals("100%", knob().fetchSemanticsNode().config[SemanticsProperties.StateDescription])
    }

    @Test fun everyClickIsFeltAndHeardOnce() = page("ru") { store ->
        waitForIdle()
        knob().performTouchInput { down(center + at(0) * (width * .45f)) }
        val asked = feedbackRequests
        val steps = mutableSetOf(store.settings().volume)
        for (turned in 1..144) {
            knob().performTouchInput { moveTo(center + at(turned) * (width * .45f)) }
            waitForIdle()
            steps += store.settings().volume
        }
        assertEquals("144 degrees are ten clicks of 2 %", (USUAL_VOLUME..USUAL_VOLUME + 20 step 2).toSet(), steps)
        assertEquals("One cue per click", 10, feedbackRequests - asked)
        knob().performTouchInput { up() }
        waitForIdle()
        assertEquals("Lifting the finger adds nothing", 10, feedbackRequests - asked)
        assertTrue(store.settings().sound)
    }

    @Test fun aTapOnTheKnobIsTheTilesAndNeverTurnsOnSilence() = page("ru") { store ->
        knob().performTouchInput { click() }
        waitForIdle()
        assertFalse("A tap on the knob switches the sound like the rest of its tile", store.settings().sound)
        assertEquals(USUAL_VOLUME, store.settings().volume)
        circle(-720)
        waitForIdle()
        onNodeWithTag("setting:sound").performClick()
        waitForIdle()
        assertTrue(store.settings().sound)
        assertEquals("Sound switched on after silence is heard", USUAL_VOLUME, store.settings().volume)
    }

    @Test fun talkBackSetsTheVolume() = page("en") { store ->
        assertEquals("Volume", knob().fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single())
        knob().performSemanticsAction(SemanticsActions.SetProgress) { it(30f) }
        waitForIdle()
        assertEquals(30, store.settings().volume)
        assertEquals("30%", knob().fetchSemanticsNode().config[SemanticsProperties.StateDescription])
    }

    @Test fun theCurveIsSilentAtZeroAndRises() {
        val gains = VOLUMES.map(::gain)
        assertEquals(0f, gains.first(), 0f)
        assertEquals("The full volume plays the clip as made", 1f, gains.last(), 1e-6f)
        assertTrue(gains.zipWithNext().all { (a, b) -> a < b })
    }
}
