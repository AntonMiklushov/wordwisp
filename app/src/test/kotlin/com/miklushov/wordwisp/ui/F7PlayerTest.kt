package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.miklushov.wordwisp.engine.Engine
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
class F7PlayerTest {
    @Test fun backingOutAfterFinalInputStillCreditsDaily() = withApp { session ->
        open("daily", "game")
        val total = session.engine.daily(0).words.flatMap { it.cells() }.toSet().size
        while (shownCells() < total - 1) tag("hint").performClick()
        val lastHint = checkNotNull(tag("hint").fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        runOnIdle {
            lastHint()
            requireNotNull(activity).onBackPressedDispatcher.onBackPressed()
            session.date = launch.plusDays(1)
        }
        await("home-screen")
        assertEquals("The finished daily should credit the streak without reopening its board", "Streak 1", text("streak"))
    }

    @Test fun coldLaunchReturnsToTheLiveBloomBoard() = withApp { session ->
        open("mode:bloom", "hp")
        session.restart()
        waitUntil(timeoutMillis = 5_000) { exists("hp") || exists("home-screen") }
        assertTrue("Cold launch should reopen live Bloom, but reached Home", exists("hp"))
    }

    @Test fun deviceTransferCannotTreatMatchingBootCountersAsTheSameBoot() = withApp { session ->
        val resolver = requireNotNull(activity).contentResolver
        runOnIdle {
            Settings.Global.putInt(resolver, Settings.Global.BOOT_COUNT, 7)
            Settings.Secure.putString(resolver, Settings.Secure.ANDROID_ID, "1111111111111111")
        }
        open("mode:bloom", "hp")
        session.restart {
            Settings.Secure.putString(resolver, Settings.Secure.ANDROID_ID, "2222222222222222")
            val transferred = requireNotNull(activity).getSharedPreferences("F7-transferred", Context.MODE_PRIVATE)
            transferred.edit().clear().apply {
                val run = checkNotNull(session.prefs.getString("bloom-run", null))
                putString("bloom-run", run)
            }.commit()
            session.prefs = transferred
            session.wall += 120_000
            session.uptime += 1_000
        }
        if (exists("home-screen")) tag("mode:bloom").performClick()
        waitUntil(timeoutMillis = 5_000) { exists("bloom-result") || exists("hp") }
        assertTrue("A transferred stage-one run was still alive after two minutes", exists("bloom-result"))
    }

    @Test fun revealedLettersKeepTheirPositionsForTalkBack() = withApp { session ->
        open("daily", "game")
        val words = session.engine.daily(0).words
        val cells = words.flatMap { it.cells() }.toSet()
        tag("hint").performClick()
        val revealed = cells.filter { cell ->
            tag("cell:${cell.r}:${cell.c}").fetchSemanticsNode().config[SemanticsProperties.StateDescription] == "Revealed"
        }
        assertTrue(revealed.isNotEmpty())
        val cell = revealed.first()
        val word = words.first { cell in it.cells() }
        val letter = word.word[word.cells().indexOf(cell)].uppercaseChar()
        val position = "Row ${cell.r - cells.minOf { it.r } + 1}, column ${cell.c - cells.minOf { it.c } + 1}"
        val description = tag("cell:${cell.r}:${cell.c}").fetchSemanticsNode().config
            .getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString()
        assertTrue("Expected the revealed letter $letter and $position, got [$description]",
            position in description && Regex("\\b$letter\\b").containsMatchIn(description))
    }

    private class Session(val engine: Engine, var prefs: SharedPreferences) {
        var date: LocalDate = launch
        var wall = 1_800_000_000_000L
        var uptime = 30_000L
        lateinit var restart: (() -> Unit) -> Unit
        fun restart() = restart {}
    }

    private fun withApp(test: AndroidComposeUiTest<ComponentActivity>.(Session) -> Unit) =
        runAndroidComposeUiTest<ComponentActivity> {
            val host = requireNotNull(activity)
            val prefs = host.getSharedPreferences("F7", Context.MODE_PRIVATE)
            prefs.edit().clear().putBoolean("tapMode", true).putBoolean("sound", false).putBoolean("haptics", false).commit()
            fun read(name: String) = host.assets.open("$name.bin").use { it.readBytes() }
            val session = Session(Engine(read("lexicon"), read("certified"), read("dailies")), prefs)
            val mounted = mutableStateOf(true)
            setContent {
                if (mounted.value) App(session.engine, session.prefs, { session.date }, { session.wall }, { session.uptime })
            }
            session.restart = { whileClosed ->
                runOnIdle { mounted.value = false }
                waitForIdle()
                runOnIdle { whileClosed(); mounted.value = true }
                waitForIdle()
            }
            test(session)
        }

    private fun ComposeUiTest.tag(name: String) = onNodeWithTag(name, useUnmergedTree = true)
    private fun ComposeUiTest.exists(name: String) = onAllNodesWithTag(name, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.await(name: String) = waitUntil(timeoutMillis = 5_000) { exists(name) }
    private fun ComposeUiTest.open(from: String, to: String) { tag(from).performClick(); await(to) }
    private fun ComposeUiTest.text(name: String) = tag(name).fetchSemanticsNode().config[SemanticsProperties.Text].single().text
    private fun ComposeUiTest.shownCells() = onAllNodes(SemanticsMatcher("visible crossword letter") {
        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("cell:") == true &&
            it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { text -> text.isNotEmpty() }
    }, useUnmergedTree = true).fetchSemanticsNodes().size

    private companion object {
        val launch: LocalDate = LocalDate.of(2026, 11, 30)
    }
}
