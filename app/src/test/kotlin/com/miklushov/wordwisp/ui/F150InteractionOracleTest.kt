package com.miklushov.wordwisp.ui

import android.content.Context
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.PROGRESS_PREFS
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.bloomPreferences
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F150InteractionOracleTest {
    @Test fun secondSystemBackDuringBonusExitReturnsHome() = f101Window { prefs ->
        f101App(prefs)
        f101Tap("mode:endless")
        waitUntilAtLeastOneExists(hasTestTag("wheel"), 10_000, useUnmergedTree = true)
        f156Tap("bonus words")
        waitForIdle()
        val bonusPanel = onNodeWithText("No bonus words yet", useUnmergedTree = true)
        fun systemBack() = runOnUiThread { f154SystemBack() }
        mainClock.autoAdvance = false
        try {
            systemBack()
            mainClock.advanceTimeBy(48)
            motionTag("wheel").assertExists("First Back must leave the game open")
            motionTag("home-screen").assertDoesNotExist()
            bonusPanel.assertExists("Second Back must arrive during the visible bonus exit")
            systemBack()
        } finally {
            mainClock.autoAdvance = true
        }
        waitForIdle()
        motionTag("home-screen").assertExists("The second routed Back must leave the game")
    }

    @Test fun bloomStartOverRecordsTheRunEvenWhenBackFollowsDuringExit() = f101Window { prefs ->
        val host = requireNotNull(activity)
        val engine = host.assets.readEngine("en")
        val store = ProgressStore(prefs, "en", host.bloomPreferences(prefs))
        val stamp = Stamp(1000L, 1000L, 42)
        val run = BloomRun.start(engine, 60L, stamp.wall).copy(score = 175)
        checkNotNull(runBlocking { store.saveBloom(BloomSave(run, stamp), record = false, confirmed = null) })
        setContent {
            App(engine, prefs, { launchDate.plusDays(1) }, { stamp.wall }, { stamp.mono }, { stamp.boot })
        }
        f101Tap("mode:bloom")
        waitUntilAtLeastOneExists(hasTestTag("hp"), 10_000)
        f156Tap("game-menu")
        waitForIdle()
        fun systemBack() = runOnUiThread { f154SystemBack() }
        mainClock.autoAdvance = false
        try {
            f156Tap("menu-restart")
            mainClock.advanceTimeBy(48)
            motionTag("menu-continue").assertExists("Back must arrive during the menu exit")
            systemBack()
        } finally {
            mainClock.autoAdvance = true
        }
        waitForIdle()
        motionTag("home-screen").assertExists("Back during the menu exit must return Home")
        assertEquals("Start over must record the old Bloom run even when followed by Back",
            listOf(175), store.bloomScores().map { it.score })
    }

    @Test fun inferredLanguageReplacesAnInvalidStoredLanguageOnRestore() = runEmptyComposeUiTest {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)
        check(prefs.edit().clear().putBoolean("yo", false).putString(LANGUAGE_KEY, "xx").commit())
        check(app.bloomPreferences(prefs).edit().clear().putString("ru:bloom-top", "[]").commit())
        restoreActivityWithSeededRoute().use {
            waitUntilAtLeastOneExists(hasTestTag("home-screen"), 10_000)
            assertEquals("Inferred Russian must be stored after restoring the activity", "ru",
                prefs.getString(LANGUAGE_KEY, null))
        }
    }

    @Test fun englishEditorKeepsItsHeightAtNormalSize() = editorHeight(F101Window(390, 844, 1f, "en"))
    @Test fun russianEditorKeepsItsHeightAtNormalSize() = editorHeight(F101Window(390, 844, 1f, "ru"))
    @Test fun englishEditorKeepsItsHeightAt320DpAnd200Percent() = editorHeight(F101Window(320, 640, 2f, "en"))
    @Test fun russianEditorKeepsItsHeightAt320DpAnd200Percent() = editorHeight(F101Window(320, 640, 2f, "ru"))

    private fun editorHeight(window: F101Window) = f101Window(window) { prefs ->
        f101App(prefs)
        f101Tap(f101Route("mode:custom"))
        val field = motionTag("code-input")
        field.performClick()
        waitForIdle()
        val emptyHeight = field.fetchSemanticsNode().size.height
        mainClock.autoAdvance = false
        try {
            for ((operation, edit) in listOf<Pair<String, () -> Unit>>(
                "first character" to { field.performTextInput("A") },
                "long paste" to { field.performTextInput("WW1-0123456789".repeat(10)) },
                "clear" to { field.performTextClearance() },
            )) {
                edit()
                repeat(4) { frame ->
                    mainClock.advanceTimeByFrame()
                    assertEquals("${window.language} ${window.width} dp ${window.font} scale, $operation frame ${frame + 1}",
                        emptyHeight, field.fetchSemanticsNode().size.height)
                }
            }
        } finally {
            mainClock.autoAdvance = true
        }
    }

}
