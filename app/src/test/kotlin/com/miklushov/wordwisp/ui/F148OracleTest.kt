package com.miklushov.wordwisp.ui

import android.view.KeyEvent
import android.view.View
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F148OracleTest {
    @Test fun focusedMenuWindowPassesSecondSystemBackToGame() = f101Window { prefs ->
        f101App(prefs)
        f101Tap("mode:endless")
        waitUntilAtLeastOneExists(hasTestTag("wheel"), 10_000, useUnmergedTree = true)
        f101Tap("game-menu")
        val popup = (motionTag("menu-continue").fetchSemanticsNode().root as View).parent as View
        val dispatcher = requireNotNull(activity).onBackPressedDispatcher
        fun systemBack() = runOnUiThread {
            popup.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK))
            val handled = popup.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK))
            if (!handled) dispatcher.onBackPressed()
        }
        mainClock.autoAdvance = false
        systemBack()
        mainClock.advanceTimeBy(48)
        motionTag("wheel").assertExists("First Back must close only the menu")
        motionTag("menu-continue").assertExists("Send the second Back during the visible exit")
        systemBack()
        mainClock.autoAdvance = true
        waitForIdle()
        motionTag("menu-continue").assertDoesNotExist()
        motionTag("home-screen").assertExists("The focused menu window swallowed the second Back")
    }

    @Test fun firstCharacterDoesNotSnapEditorRowHeight() = f101Window(F101Window(320, 640, 2f, "ru")) { prefs ->
        f101App(prefs)
        f101Tap(f101Route("mode:custom"))
        val field = motionTag("code-input")
        field.performClick()
        waitForIdle()
        val before = field.fetchSemanticsNode().size.height
        mainClock.autoAdvance = false
        field.performTextInput("A")
        val heights = List(4) {
            mainClock.advanceTimeByFrame()
            field.fetchSemanticsNode().size.height
        }
        mainClock.autoAdvance = true
        assertFalse("The field snapped from ${before}px straight to ${heights.last()}px: $heights",
            before != heights.last() && heights.none { it in (heights.last() + 1) until before })
    }
}
