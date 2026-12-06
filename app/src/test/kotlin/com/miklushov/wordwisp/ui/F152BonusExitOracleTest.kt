package com.miklushov.wordwisp.ui

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F152BonusExitOracleTest {
    @Test fun secondOutsideTapDuringBonusExitKeepsGameOpen() = f101Window { prefs ->
        f101App(prefs)
        f101Tap("mode:endless")
        waitUntilAtLeastOneExists(hasTestTag("wheel"), 10_000, useUnmergedTree = true)
        f101Tap("bonus words")
        val panel = onNodeWithText("No bonus words yet", useUnmergedTree = true)
        val popup = (panel.fetchSemanticsNode().root as View).parent as View
        fun outsideTap() = runOnUiThread {
            val now = SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, -1f, -1f, 0)
            val up = MotionEvent.obtain(now, now, MotionEvent.ACTION_UP, -1f, -1f, 0)
            try {
                assertTrue("The focusable popup must receive and consume an outside tap", popup.dispatchTouchEvent(down))
                popup.dispatchTouchEvent(up)
            } finally {
                up.recycle()
                down.recycle()
            }
        }

        mainClock.autoAdvance = false
        try {
            outsideTap()
            mainClock.advanceTimeBy(48)
            motionTag("wheel").assertExists("The first outside tap must keep the game open")
            panel.assertExists("The second outside tap must arrive during the bonus exit")
            outsideTap()
        } finally {
            mainClock.autoAdvance = true
        }
        waitForIdle()
        motionTag("wheel").assertExists("An outside tap on the closing popup must keep the game open")
        panel.assertDoesNotExist()
    }
}
