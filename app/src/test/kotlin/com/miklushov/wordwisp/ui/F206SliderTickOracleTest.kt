package com.miklushov.wordwisp.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import com.miklushov.wordwisp.engine.Tier
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class F206SliderTickOracleTest {

    @Test fun endTapImmediatelyTicksOnlyExpert() = slider {
        tapStop(3)
        assertEquals(listOf(3), it)
    }

    @Test fun smallJitterDoesNotMultiplyTapTicks() = slider {
        tapStop(3, jitter = true)
        assertEquals(listOf(3), it)
    }

    @Test fun accessibilityJumpTicksOnlyTheTarget() = slider {
        setProgress(3)
        assertEquals(listOf(3), it)
    }

    @Test fun currentStopIsSilentForTapAndAccessibility() = slider {
        tapStop(0, jitter = true)
        setProgress(0)
        assertEquals(emptyList<Int>(), it)
    }

    @Test fun jumpRepeatAndReturnTickOnlyNewLandings() = drag(1f)
    @Test fun disablingAnimationsPreservesDragTicks() = drag(0f)
    private fun drag(scale: Float) = slider(scale) { ticks ->
        control().performTouchInput { down(Offset(24f, center.y)) }
        control().performTouchInput { moveTo(Offset(width - 24f, center.y)) }
        assertEquals(listOf(3), ticks)
        control().performTouchInput { moveTo(Offset(width - 27f, center.y)) }
        assertEquals(listOf(3), ticks)
        control().performTouchInput { moveTo(Offset(width * .4f, center.y)) }
        assertEquals(listOf(3, 1), ticks)
        control().performTouchInput { up() }
        assertEquals(listOf(3, 1), ticks)
    }

    @Test fun cancellationNeverTicksBackToTheOldStop() = slider {
        control().performTouchInput {
            down(Offset(24f, center.y))
            moveTo(Offset(48f, center.y))
            cancel()
        }
        assertEquals(emptyList<Int>(), it)
        control().performTouchInput {
            down(Offset(24f, center.y))
            moveTo(Offset(width / 3f, center.y))
            cancel()
        }
        assertEquals(listOf(1), it)
    }

    @Test fun rapidReversalNeverDropsASaveOrSavesAgainOnRelease() {
        val saves = mutableListOf<Tier>()
        slider(onSave = { saves += it }) { ticks ->
            control().performTouchInput {
                down(Offset(24f, center.y))
                moveTo(Offset(width - 24f, center.y))
                moveTo(Offset(24f, center.y))
                moveTo(Offset(width * .65f, center.y))
                up()
            }
            assertEquals(listOf(3, 0, 2), ticks)
            assertEquals(listOf(Tier.EXPERT, Tier.EASY, Tier.HARD), saves)
        }
    }

    @Test fun interruptedTapMustNotSoundAfterQuickRestart() = f101Window { prefs ->
        val lifecycle = requireNotNull(activity).lifecycle as androidx.lifecycle.LifecycleRegistry
        f101App(prefs)
        waitForIdle()
        mainClock.autoAdvance = false
        setProgress(3)
        mainClock.advanceTimeBy(80)
        runOnUiThread {
            lifecycle.handleLifecycleEvent(androidx.lifecycle.Lifecycle.Event.ON_PAUSE)
            lifecycle.handleLifecycleEvent(androidx.lifecycle.Lifecycle.Event.ON_STOP)
        }
        val stopped = feedbackRequests
        mainClock.advanceTimeBy(10, ignoreFrameDuration = true)
        runOnUiThread {
            lifecycle.handleLifecycleEvent(androidx.lifecycle.Lifecycle.Event.ON_START)
            lifecycle.handleLifecycleEvent(androidx.lifecycle.Lifecycle.Event.ON_RESUME)
        }
        mainClock.advanceTimeBy(600)
        assertEquals(stopped, feedbackRequests)
    }

    private fun slider(motionScale: Float = 1f, onSave: (Tier) -> Unit = {}, verify: ComposeUiTest.(List<Int>) -> Unit) =
        f101Window(motionScale = motionScale) {
            val tier = mutableStateOf(Tier.EASY)
            val position = Animatable(0f)
            val ticks = mutableListOf<Int>()
            setContent {
                CompositionLocalProvider(LocalFeedback provides { beat, stop ->
                    if (beat == Beat.Select) ticks += stop
                }) {
                    DifficultySlider(tier.value, position, rememberPalette(), false, Modifier) { onSave(it); tier.value = it }
                }
            }
            waitForIdle()
            mainClock.autoAdvance = false
            verify(ticks)
        }

    private fun ComposeUiTest.control() = onNodeWithTag("difficulty")
    private fun ComposeUiTest.setProgress(stop: Int) {
        control().performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(stop.toFloat())) }
    }
    private fun ComposeUiTest.tapStop(stop: Int, jitter: Boolean = false) = control().performTouchInput {
        val point = Offset(24f + (width - 48f) * stop / Tier.entries.lastIndex, center.y)
        down(point)
        if (jitter) moveTo(point + Offset(2f, 0f))
        up()
    }
}
