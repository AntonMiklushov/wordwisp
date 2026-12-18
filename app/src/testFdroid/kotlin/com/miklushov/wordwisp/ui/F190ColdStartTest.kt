package com.miklushov.wordwisp.ui

import android.content.Context
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.test.core.app.ActivityScenario
import com.miklushov.wordwisp.ENDLESS_SALT_KEY
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.MainActivity
import com.miklushov.wordwisp.PROGRESS_PREFS
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.bloomPreferences
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** An Endless board the player has played keeps its words across a real cold start and a switch change. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w412dp-h900dp-port-notnight-mdpi")
class F190ColdStartTest {
    @Test fun controlChaoticSameSwitchEn() = coldStart("en", chaos = true, toggle = false)
    @Test fun controlChaoticSameSwitchRu() = coldStart("ru", chaos = true, toggle = false)
    @Test fun controlNormalSameSwitchEn() = coldStart("en", chaos = false, toggle = false)
    @Test fun controlNormalSameSwitchRu() = coldStart("ru", chaos = false, toggle = false)
    @Test fun chaoticBoardSurvivesSwitchOffEn() = coldStart("en", chaos = true, toggle = true)
    @Test fun chaoticBoardSurvivesSwitchOffRu() = coldStart("ru", chaos = true, toggle = true)
    @Test fun normalBoardSurvivesSwitchOnEn() = coldStart("en", chaos = false, toggle = true)
    @Test fun normalBoardSurvivesSwitchOnRu() = coldStart("ru", chaos = false, toggle = true)

    private fun coldStart(language: String, chaos: Boolean, toggle: Boolean) = runEmptyComposeUiTest {
        val app = RuntimeEnvironment.getApplication()
        val index = if (language == "en") 607 else 455
        val route = "endless:MEDIUM:$index"
        val prefix = if (language == "en") "" else "$language:"
        val prefs = app.getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)
        check(app.bloomPreferences(prefs).edit().clear().commit())
        check(prefs.edit().clear().putBoolean("yo", false).currentTestInstall().putString(LANGUAGE_KEY, language)
            .putLong(ENDLESS_SALT_KEY, 777L).putInt("${prefix}index:MEDIUM", index).putBoolean("chaos", chaos)
            .putBoolean("tutorial-done", true).putBoolean("sound", false).putBoolean("haptics", false).commit())
        val store = ProgressStore(prefs, language)

        val played = ActivityScenario.launch(MainActivity::class.java).use {
            await("home-screen")
            f101Tap("mode:endless")
            await("wheel")
            waitUntil("board recorded", 20_000) { store.activeRoute() == route }
            val level = requireNotNull(store.level(route))
            store.saveProgress(route, GameProgress(level.words.first().cells().toSet()), route, 5_000)
            level
        }
        // The task was swiped away: the next start has no saved state and closes the session.
        ActivityScenario.launch(MainActivity::class.java).use {
            await("home-screen")
            assertEquals("cold start itself keeps the board", played, store.level(route))
            if (toggle) {
                f101Tap("settings")
                f101Tap("setting:chaos")
                if (!chaos) {
                    await("chaos-confirm")
                    f101Tap("chaos-on")
                }
                f101Tap("home")
                await("home-screen")
            }
            assertEquals(chaos != toggle, store.chaos())
            f101Tap("mode:endless")
            await("wheel")
            waitUntil("board reopened", 20_000) { store.activeRoute() == route }
            val shownWheel = (0 until tagged("letter:").size).joinToString("") { tagged("letter:$it").single().text() }
            val shownCells = tagged("cell:").map { it.config[SemanticsProperties.TestTag] }.toSet()
            val expected = "stored=${played.words.map { it.word }} wheel=${played.wheel.uppercase().toList().sorted()} " +
                "cells=${played.words.flatMap { it.cells() }.map { "cell:${it.r}:${it.c}" }.toSortedSet()}"
            val actual = "stored=${store.level(route)?.words?.map { it.word }} wheel=${shownWheel.toList().sorted()} " +
                "cells=${shownCells.toSortedSet()}"
            assertEquals("$language started board, stored and displayed", expected, actual)
        }
    }

    private fun ComposeUiTest.tagged(prefix: String) = onAllNodes(
        SemanticsMatcher("tag starts with $prefix") {
            val tag = it.config.getOrNull(SemanticsProperties.TestTag)
            tag != null && if (prefix.last() == ':') tag.startsWith(prefix) else tag == prefix
        },
        useUnmergedTree = true,
    ).fetchSemanticsNodes()

    private fun SemanticsNode.text(): String =
        config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("") { it.text } +
            children.joinToString("") { it.text() }

    private fun ComposeUiTest.await(tag: String) = waitUntil("visible $tag", 20_000) { motionTagExists(tag) }
}
