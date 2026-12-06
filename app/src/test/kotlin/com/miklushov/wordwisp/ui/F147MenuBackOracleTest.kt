package com.miklushov.wordwisp.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class F147MenuBackOracleTest {
    @Test fun secondSystemBackReturnsHomeDuringMenuExit() = f101Window { prefs ->
        f101App(prefs)
        f101Tap("mode:endless")
        waitUntilAtLeastOneExists(hasTestTag("wheel"), 10_000, useUnmergedTree = true)
        val dispatcher = requireNotNull(activity).onBackPressedDispatcher
        fun back() = runOnUiThread { dispatcher.onBackPressed() }

        f101Tap("game-menu")
        motionTag("menu-continue").assertExists()
        back()
        waitForIdle()
        motionTag("menu-continue").assertDoesNotExist()
        motionTag("wheel").assertExists("First Back must close the menu and keep the game open")

        f101Tap("game-menu")
        motionTag("menu-continue").assertExists()
        mainClock.autoAdvance = false
        back()
        mainClock.advanceTimeBy(32)
        motionTag("wheel").assertExists("First Back must leave the game open")
        motionTag("home-screen").assertDoesNotExist()

        back()
        mainClock.autoAdvance = true
        waitForIdle()
        motionTag("home-screen").assertExists("Second Back during the menu exit must return Home")
    }
}
