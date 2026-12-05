package com.miklushov.wordwisp.ui

import com.miklushov.wordwisp.engine.Tier
import android.content.Context
import android.content.SharedPreferences
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.miklushov.wordwisp.LANGUAGE_KEY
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
        val lastWord = motionSelect(motionSolveAllButLast(session.engine.daily(Tier.MEDIUM, 0)))
        runOnIdle {
            lastWord()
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

    @Test fun revealedLettersKeepTheirPositionsForTalkBack() = withApp { session ->
        // Dailies have no hints, so the revealed cell comes from an Endless board.
        open(f101Route("tier:EASY"), "game")
        f101RevealHint()
        val nodes = onAllNodes(SemanticsMatcher("crossword cell") {
            it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("cell:") == true
        }, useUnmergedTree = true).fetchSemanticsNodes()
        fun at(node: SemanticsNode) = node.config[SemanticsProperties.TestTag].split(':').let { it[1].toInt() to it[2].toInt() }
        val revealed = nodes.filter { it.config.getOrNull(SemanticsProperties.StateDescription) == "Revealed" }
        assertTrue(revealed.isNotEmpty())
        val cell = revealed.first()
        val letter = cell.config[SemanticsProperties.Text].single().text
        val (row, column) = at(cell)
        val position = "Row ${row - nodes.minOf { at(it).first } + 1}, column ${column - nodes.minOf { at(it).second } + 1}"
        val description = cell.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString()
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
            prefs.edit().clear().currentTestInstall().putString(LANGUAGE_KEY, "en").putBoolean("tapMode", true).putBoolean("sound", false).putBoolean("haptics", false).commit()
            fun read(name: String) = host.assets.open("$name.bin").use { it.readBytes() }
            val session = Session(Engine(read("lexicon"), read("certified")), prefs)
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

    private companion object {
        val launch: LocalDate = LocalDate.of(2026, 11, 30)
    }
}
