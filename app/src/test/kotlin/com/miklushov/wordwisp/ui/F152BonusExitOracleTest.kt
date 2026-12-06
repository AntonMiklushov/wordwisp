package com.miklushov.wordwisp.ui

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
        val panel = onNodeWithText("No bonus words yet", useUnmergedTree = true)
        val hint = motionTag("hint")
        val hintSelected = hint.fetchSemanticsNode().config[SemanticsProperties.Selected]
        val blank = f156DimmedPoint
        f156Tap("bonus words")
        waitForIdle()

        mainClock.autoAdvance = false
        try {
            runOnUiThread { f154ScreenTap(blank) }
            mainClock.advanceTimeBy(48)
            motionTag("home-screen").assertDoesNotExist()
            panel.assertExists("The second outside tap must arrive during the bonus exit")
            runOnUiThread { f154ScreenTap(blank) }
        } finally {
            mainClock.autoAdvance = true
        }
        waitForIdle()
        motionTag("wheel").assertExists("An outside tap on the closing panel must keep the game open")
        motionTag("home-screen").assertDoesNotExist()
        motionTag("menu-continue").assertDoesNotExist()
        assertEquals(hintSelected, hint.fetchSemanticsNode().config[SemanticsProperties.Selected])
        panel.assertDoesNotExist()
    }
}
