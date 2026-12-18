package com.miklushov.wordwisp.ui

import com.miklushov.wordwisp.engine.Tier
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.ShareCode
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
class F77CaptionsOracleTest {
    @Test fun englishBoardsHaveNoCaptions() = checkBoards("en")

    @Test fun russianBoardsHaveNoCaptions() = checkBoards("ru")

    private fun checkBoards(language: String) {
        val app = RuntimeEnvironment.getApplication()
        val engine = app.assets.readEngine(language)
        val board = engine.daily(Tier.MEDIUM, 1)
        val shape = board.words.flatMap(Placed::cells).toSet()
        val custom = "custom:${ShareCode.encode(shape, seed = 77, language = language)}"
        val failures = mutableListOf<String>()
        for (route in listOf("daily:1", "endless:MEDIUM:0", custom, "bloom")) {
            val prefs = app.getSharedPreferences("F77", Context.MODE_PRIVATE)
            check(prefs.edit().clear().putBoolean("yo", false).currentTestInstall().putString(LANGUAGE_KEY, language).putBoolean("tutorial-done", true)
                .putBoolean("sound", false).putBoolean("haptics", false).commit())
            val store = ProgressStore(prefs, language)
            if (route != "bloom") store.rememberLevel(route, board)
            store.openBoard(route)
            runAndroidComposeUiTest<ComponentActivity> {
                setContent { App(engine, prefs, { launchDate.plusDays(1) }, { 1_800_000_000_000L }) }
                waitUntilAtLeastOneExists(hasTestTag("wheel"), timeoutMillis = 10_000, useUnmergedTree = true)
                motionTag("grid").assertIsDisplayed()
                motionTag("game-menu").assertIsDisplayed()
                if (route == "bloom") {
                    for (tag in listOf("stage", "hp", "score")) motionTag(tag).assertIsDisplayed()
                } else {
                    onNode(hasText("0/${board.words.size}") and hasAnyAncestor(hasTestTag("game")),
                        useUnmergedTree = true).assertIsDisplayed()
                }
                val captions = onAllNodes(gameCaption, useUnmergedTree = true).fetchSemanticsNodes().map { node ->
                    if (node.config.getOrNull(SemanticsProperties.TestTag) == "rule-hint") "rule-hint"
                    else node.config[SemanticsProperties.Text].joinToString { it.text }
                }
                if (captions.isNotEmpty()) failures += "$language ${route.substringBefore(':')}: unexpected $captions"
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}

private val boardSubtitle = Regex(
    "(Daily|Дейлик) [#№][0-9]+( · .+)?|Custom grid|Своя сетка|" +
        "(Easy|Medium|Hard|Expert|Лёгкий|Средний|Сложный|Эксперт)( [#№][0-9]+)?"
)

internal val gameCaption = hasTestTag("rule-hint") or hasText("Wordwisp") or
    SemanticsMatcher("in-game subtitle") { node ->
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { boardSubtitle.matches(it.text) }
    }
