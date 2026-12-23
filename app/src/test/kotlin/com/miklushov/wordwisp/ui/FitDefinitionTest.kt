package com.miklushov.wordwisp.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.*
import java.util.zip.GZIPInputStream
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

/** The definition card in play fits without scrolling and leaves the wheel and the word it explains in sight. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FitDefinitionTest {
    private val engines = listOf("en", "ru").associateWith(RuntimeEnvironment.getApplication().assets::readEngine)
    private val lengths = engines.mapValues { (language, _) ->
        val path = if (language == "ru") "ru/definitions.bin" else "definitions.bin"
        val lines = GZIPInputStream(RuntimeEnvironment.getApplication().assets.open(path)).bufferedReader().useLines { all ->
            all.map { it.split('\t', limit = 3) }.associate { it[0] to (it[1] to it[2]) }
        }
        // A link shows the text of its base.
        lines.mapValues { (_, line) -> (if (line.first == "=") lines[line.second]?.second else line.second).orEmpty().length }
    }

    @Test fun portrait() = check(listOf(320 to 533, 360 to 640))

    @Test fun landscape() = check(listOf(533 to 320, 640 to 360))

    private fun check(windows: List<Pair<Int, Int>>) {
        val failures = mutableListOf<String>()
        val font = RuntimeEnvironment.getFontScale()
        try {
            for ((w, h) in windows) for (scale in listOf(1f, 1.3f)) {
                RuntimeEnvironment.setQualifiers("en-rUS-w${w}dp-h${h}dp-${if (w > h) "land" else "port"}-notnight-mdpi")
                RuntimeEnvironment.setFontScale(scale)
                watchdog("cards $w/$h/$scale") { window("$w/$h/$scale", failures) }
            }
        } finally {
            RuntimeEnvironment.setFontScale(font)
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    private fun window(id: String, failures: MutableList<String>) = runAndroidComposeUiTest<ComponentActivity> {
        val host = requireNotNull(activity)
        runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
        var screen by mutableStateOf<@Composable () -> Unit>({})
        setContent { key(screen) { screen() } }
        fun bounds(tag: String) = onNodeWithTag(tag, true).fetchSemanticsNode().boundsInRoot
        fun card(name: String, word: List<Cell>, open: () -> Unit) = try {
            open()
            waitUntilAtLeastOneExists(hasTestTag("definition-text"), 10_000, useUnmergedTree = true)
            waitForIdle()
            checkFit()
            val card = bounds("definition")
            println("CARD $id/$name $card")
            for (tag in word.map { "cell:${it.r}:${it.c}" } + "wheel")
                assertTrue("$card covers $tag ${bounds(tag)}", !card.deflate(1f).overlaps(bounds(tag)))
        } catch (e: AssertionError) {
            failures += "$id/$name ${e.message?.take(300)}"
        } finally {
            onAllNodesWithTag("definition", true).onLast().performSemanticsAction(SemanticsActions.OnClick)
            waitForIdle()
        }
        for ((language, engine) in engines) {
            fun length(word: String) = lengths.getValue(language)[word.lowercase().replace('ё', 'е')] ?: 0
            val f = F52ResultLayoutOracleTest().seedResult(host, engine, language, "overlay", -1)
            val day = f.date.toEpochDay() - launchDate.toEpochDay()
            val level = engine.daily(Tier.MEDIUM, day.toInt())
            val route = dailyKey(day.toInt(), Tier.MEDIUM)
            val longest = f.words.maxBy(::length)
            val crossings = level.words.flatMap { it.cells() }.groupingBy { it }.eachCount().filterValues { it == 2 }.keys
            fun through(cell: Cell) = level.words.filter { cell in it.cells() }
            // The most text, and the crossings nearest the board's edges.
            val picked = setOf(crossings.maxBy { cell -> through(cell).sumOf { length(it.word) } }, crossings.minBy { it.r },
                crossings.maxBy { it.r }, crossings.minBy { it.c }, crossings.maxBy { it.c })
            for (cell in picked) {
                val open = level.words.first { cell !in it.cells() }
                val found = (level.words - open).flatMap { it.cells() }.toSet()
                ProgressStore(f.prefs, language).saveProgress(route, GameProgress(found, bonus = listOf(longest)), route, 65_000)
                runOnIdle { screen = { App(f.prefs, today = { f.date }) { Result.success(engine) } } }
                waitUntilAtLeastOneExists(hasTestTag("wheel"), 10_000, useUnmergedTree = true)
                waitForIdle()
                card("$language/crossing-$cell", through(cell).filter { it != open }.flatMap { it.cells() }) {
                    onNodeWithTag("cell:${cell.r}:${cell.c}", true).performTouchInput { click() }
                }
            }
            card("$language/bonus-$longest", emptyList()) {
                onNodeWithTag("bonus words", true).performClick()
                waitUntilAtLeastOneExists(hasTestTag("bonus-word"), 10_000, useUnmergedTree = true)
                onNodeWithTag("bonus-word", true).performClick()
            }
        }
    }
}
