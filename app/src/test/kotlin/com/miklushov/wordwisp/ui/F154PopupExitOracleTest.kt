package com.miklushov.wordwisp.ui

import android.content.SharedPreferences
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F154PopupExitOracleTest {
    @Test fun twoSystemBacksInOneFrameCloseMenuThenLeaveGame() = f101Window { prefs ->
        f154OpenEndless(prefs)
        f101Tap("game-menu")
        mainClock.autoAdvance = false
        try {
            // One main-thread turn prevents recomposition between the two complete presses.
            runOnUiThread {
                f154SystemBack()
                f154SystemBack()
            }
        } finally {
            mainClock.autoAdvance = true
        }
        waitForIdle()
        motionTag("menu-continue").assertDoesNotExist()
        motionTag("home-screen").assertExists("The second same-frame system Back must reach the game")
        assertFalse("Two Backs must leave only the game", requireNotNull(activity).isFinishing)
    }

    @Test fun standaloneOutsideThenSystemBackDuringBonusExitLeavesGame() = f101Window { prefs ->
        f154OpenEndless(prefs)
        f101Tap("bonus words")
        val panel = onNodeWithText("No bonus words yet", useUnmergedTree = true)
        mainClock.autoAdvance = false
        try {
            runOnUiThread { f154Motion(MotionEvent.ACTION_OUTSIDE, Offset(2f, 2f), SystemClock.uptimeMillis()) }
            mainClock.advanceTimeBy(48)
            panel.assertExists("Back must arrive while the bonus panel is fading")
            motionTag("wheel").assertExists("ACTION_OUTSIDE must dismiss only the popup")
            runOnUiThread { f154SystemBack() }
        } finally {
            mainClock.autoAdvance = true
        }
        waitForIdle()
        panel.assertDoesNotExist()
        motionTag("home-screen").assertExists("Back after a standalone ACTION_OUTSIDE must reach the game")
        assertFalse("The activity must survive one forwarded Back", requireNotNull(activity).isFinishing)
    }

    @Test fun tapOverHintDuringBonusExitDoesNotEnterHintMode() = f101Window { prefs ->
        f154OpenEndless(prefs)
        val hint = motionTag("hint")
        tapDuringBonusExit("hint")
        assertEquals("A tap outside the fading bonus popup activated Hint", false,
            hint.fetchSemanticsNode().config[SemanticsProperties.Selected])
    }

    @Test fun tapOverMenuButtonDuringBonusExitDoesNotOpenMenu() = f101Window { prefs ->
        f154OpenEndless(prefs)
        tapDuringBonusExit("game-menu")
        motionTag("menu-continue").assertDoesNotExist()
    }

    @Test fun tapOverShuffleDuringBonusExitDoesNotReorderLetters() = f101Window { prefs ->
        f154OpenEndless(prefs)
        fun letters() = generateSequence(0) { it + 1 }.takeWhile { motionTagExists("letter:$it") }.map {
            f101Labels(motionTag("letter:$it").fetchSemanticsNode())
        }.toList()
        val before = letters()
        tapDuringBonusExit("shuffle")
        assertEquals("A tap outside the fading bonus popup shuffled the wheel", before, letters())
    }

    @Test fun tapOverWheelLetterDuringBonusExitDoesNotSelectIt() = f101Window { prefs ->
        check(prefs.edit().putBoolean("tapMode", true).commit())
        f154OpenEndless(prefs)
        val letter = motionTag("letter:3")
        tapDuringBonusExit("letter:3")
        assertEquals("A tap outside the fading bonus popup selected a wheel letter", false,
            letter.fetchSemanticsNode().config[SemanticsProperties.Selected])
    }

    private fun AndroidComposeUiTest<ComponentActivity>.tapDuringBonusExit(tag: String) {
        val target = motionTag(tag).fetchSemanticsNode().boundsInWindow.center
        f101Tap("bonus words")
        val panel = onNodeWithText("No bonus words yet", useUnmergedTree = true)
        val popup = (panel.fetchSemanticsNode().root as View).parent as View
        mainClock.autoAdvance = false
        try {
            runOnUiThread { f154ScreenTap(Offset(2f, 2f)) }
            mainClock.advanceTimeBy(48)
            panel.assertExists("The second tap must arrive while the bonus popup is still visible")
            runOnUiThread {
                val (x, y) = IntArray(2).also(popup::getLocationOnScreen)
                check(!Rect(x.toFloat(), y.toFloat(), (x + popup.width).toFloat(),
                    (y + popup.height).toFloat()).contains(target)) { "$tag must be outside the popup window" }
                f154ScreenTap(target)
            }
        } finally {
            mainClock.autoAdvance = true
        }
        waitForIdle()
        panel.assertDoesNotExist()
        motionTag("wheel").assertExists()
    }

    @Test fun backDuringMenuExitRunsChosenActionOnceBeforeGameBack() = f101Window {
        val events = mutableListOf<String>()
        val dispatcher = requireNotNull(activity).onBackPressedDispatcher
        runOnUiThread {
            dispatcher.addCallback(object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() { events += "game Back" }
            })
        }
        setContent {
            val menu = remember { GameMenuState().apply { open = true; mounted = true } }
            GameMenuSheet(rememberPalette(), menu, home = {}, restart = { events += "Restart" })
        }
        waitForIdle()
        mainClock.autoAdvance = false
        try {
            motionTag("menu-restart").performClick()
            mainClock.advanceTimeBy(48)
            motionTag("menu-continue").assertExists("Back must arrive during the visible menu exit")
            runOnUiThread {
                assertEquals("Restart should still be pending", emptyList<String>(), events)
                f154SystemBack()
                assertEquals("Back must run Restart before passing to the game", listOf("Restart", "game Back"), events)
            }
        } finally {
            mainClock.autoAdvance = true
        }
        waitForIdle()
        assertEquals("The menu exit must not repeat the chosen action or Back", listOf("Restart", "game Back"), events)
    }

    @Test fun predictiveBackCancellationDuringMenuExitKeepsGameAndNextCommitLeaves() = f101Window { prefs ->
        f154OpenEndless(prefs)
        f101Tap("game-menu")
        val host = requireNotNull(activity)
        val dispatcher = host.onBackPressedDispatcher
        fun event(progress: Float) = BackEventCompat(0f, 420f, progress, BackEventCompat.EDGE_LEFT)
        mainClock.autoAdvance = false
        try {
            runOnUiThread { f154SystemBack() }
            mainClock.advanceTimeBy(48)
            motionTag("menu-continue").assertExists("Begin the predictive gesture during the visible exit")
            runOnUiThread {
                dispatcher.dispatchOnBackStarted(event(0f))
                dispatcher.dispatchOnBackProgressed(event(.5f))
                dispatcher.dispatchOnBackCancelled()
            }
            motionTag("wheel").assertExists("Cancelling predictive Back must keep the game open")
            motionTag("home-screen").assertDoesNotExist()
            runOnUiThread {
                dispatcher.dispatchOnBackStarted(event(0f))
                dispatcher.dispatchOnBackProgressed(event(.8f))
                dispatcher.onBackPressed()
            }
        } finally {
            mainClock.autoAdvance = true
        }
        waitForIdle()
        motionTag("home-screen").assertExists("A fresh committed predictive Back must reach the game")
        assertFalse("A predictive Back must not be doubled", host.isFinishing)
    }
}

@OptIn(ExperimentalTestApi::class)
internal fun AndroidComposeUiTest<ComponentActivity>.f154OpenEndless(prefs: SharedPreferences) {
    f101App(prefs)
    f101Tap("mode:endless")
    waitUntilAtLeastOneExists(hasTestTag("wheel"), 10_000, useUnmergedTree = true)
    waitForIdle()
}

private fun f154SystemBack() {
    val now = SystemClock.uptimeMillis()
    for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
        check(InstrumentationRegistry.getInstrumentation().uiAutomation.injectInputEvent(
            KeyEvent(now, now, action, KeyEvent.KEYCODE_BACK, 0), true))
    }
}

internal fun f154ScreenTap(point: Offset) {
    val now = SystemClock.uptimeMillis()
    f154Motion(MotionEvent.ACTION_DOWN, point, now)
    f154Motion(MotionEvent.ACTION_UP, point, now)
}

private fun f154Motion(action: Int, point: Offset, down: Long) {
    val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, point.x, point.y, 0)
    event.source = InputDevice.SOURCE_TOUCHSCREEN
    try {
        check(InstrumentationRegistry.getInstrumentation().uiAutomation.injectInputEvent(event, true))
    } finally {
        event.recycle()
    }
}
