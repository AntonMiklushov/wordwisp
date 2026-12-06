package com.miklushov.wordwisp.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F152BonusExitOracleTest {
    @Test fun secondOutsideTapDuringBonusExitKeepsGameOpen() = f101Window { prefs ->
        f154OpenEndless(prefs)
        f101Tap("bonus words")
        val panel = onNodeWithText("No bonus words yet", useUnmergedTree = true)
        val hint = motionTag("hint")
        val hintSelected = hint.fetchSemanticsNode().config[SemanticsProperties.Selected]
        val blank = Offset(2f, 2f)

        mainClock.autoAdvance = false
        try {
            runOnUiThread { f154ScreenTap(blank) }
            mainClock.advanceTimeBy(48)
            motionTag("wheel").assertExists("The first outside tap must keep the game open")
            panel.assertExists("The second outside tap must arrive during the bonus exit")
            runOnUiThread { f154ScreenTap(blank) }
        } finally {
            mainClock.autoAdvance = true
        }
        waitForIdle()
        motionTag("wheel").assertExists("An outside tap on the closing popup must keep the game open")
        motionTag("home-screen").assertDoesNotExist()
        motionTag("menu-continue").assertDoesNotExist()
        assertEquals(hintSelected, hint.fetchSemanticsNode().config[SemanticsProperties.Selected])
        panel.assertDoesNotExist()
    }
}
