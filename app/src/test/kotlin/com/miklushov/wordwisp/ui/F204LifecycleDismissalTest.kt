package com.miklushov.wordwisp.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], instrumentedPackages = ["com.miklushov.wordwisp.ui"], shadows = [F200ClickPlayer::class])
class F204LifecycleDismissalTest {
    @Test fun stoppedControlDoesNotSilenceDismissalAfterResume() = f101Window {
        val definitions = Definitions()
        val menu = GameMenuState()
        // Let the feedback lifecycle stop without taking away the test window's input dispatcher.
        val feedbackHost = runOnUiThread {
            Robolectric.buildActivity(ComponentActivity::class.java).create().get().also {
                (it.lifecycle as LifecycleRegistry).currentState = Lifecycle.State.RESUMED
            }
        }
        setContent {
            CompositionLocalProvider(LocalActivity provides feedbackHost) {
                val feedback = rememberFeedback(GameSettings(sound = true, haptics = false))
                CompositionLocalProvider(LocalFeedback provides feedback) {
                    val palette = rememberPalette()
                    DefinitionLayer(definitions, "en", palette, Modifier.fillMaxSize()) {
                        GameMenuButton(palette, menu, Modifier.align(Alignment.TopEnd))
                    }
                }
            }
        }
        runOnIdle { definitions.show(listOf("stone")) }
        waitUntil("card displayed", 5_000) { motionTagExists("definition-text") }
        waitForIdle()

        val button = motionTag("game-menu").assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center
        val empty = Offset(8f, 8f)
        val card = motionTag("definition").fetchSemanticsNode().boundsInRoot
        assertFalse(card.contains(button))
        assertFalse(card.contains(empty))
        val lifecycle = feedbackHost.lifecycle as LifecycleRegistry
        F200ClickPlayer.requests.clear()
        val root = onRoot()
        root.performTouchInput {
            down(0, button)
            down(1, empty)
        }
        try {
            runOnUiThread {
                lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
                lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            }
            root.performTouchInput { up(0) }
            runOnUiThread { assertTrue("The stopped menu control activated", menu.open) }
            assertTrue("The stopped menu control played no sound", F200ClickPlayer.requests.isEmpty())
        } finally {
            runOnUiThread {
                lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_START)
                lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
            }
            root.performTouchInput { up(1) }
        }
        waitUntil("card dismissed", 5_000) { !motionTagExists("definition") }
        assertEquals("No control feedback played, so dismissal gives Close after resume",
            listOf(Beat.Close to 0), F200ClickPlayer.requests.toList())
    }
}
