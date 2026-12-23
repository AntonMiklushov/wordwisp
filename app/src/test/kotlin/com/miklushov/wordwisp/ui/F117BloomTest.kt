package com.miklushov.wordwisp.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.test.core.app.ApplicationProvider
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.engine.BloomKind
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Cell
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.GEN_VERSION
import com.miklushov.wordwisp.engine.Trace
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
class F117BloomTest {
    private val app = ApplicationProvider.getApplicationContext<Context>()

    @Test fun englishBonusLedgerSurvivesLongRunsAndReload() = compare("en")
    @Test fun russianBonusLedgerSurvivesLongRunsAndReload() = compare("ru")

    private data class Checkpoint(val run: BloomRun, val listed: Set<String>)
    private fun checkpoints(engine: Engine): Map<String, Checkpoint> {
        val samples = linkedMapOf<String, Checkpoint>()
        var late: Checkpoint? = null
        var returned = 0
        var resets = 0
        var stages = 0
        val seeds = if (engine.language == "en") listOf(27L) + (0L until 15) else (0L until 16).toList()
        for (seed in seeds) {
            var run = BloomRun.start(engine, seed, 1796256000000L)
            val bonus = mutableSetOf<String>()
            val solved = mutableSetOf<String>()
            fun capture() = Checkpoint(run, (bonus - solved).mapTo(mutableSetOf()) { it.uppercase() })
            // The shipped English seed 27 first resets at stage 70.
            repeat(if (engine.language == "en" && seed == 27L) 560 else 40) {
                stages++
                val stage = run.stage
                if (stage.kind == BloomKind.RESET) {
                    resets++
                    if (bonus.any { it !in solved }) samples.putIfAbsent("board reset", capture())
                }
                val hanging = stage.words.filter { it.word in bonus && it.word !in solved }
                if (hanging.isNotEmpty()) {
                    returned++
                    samples.putIfAbsent("bonus in an unsolved slot", capture())
                }
                val next = engine.bloomNext(seed, stage)
                val wheel = stage.wheel.groupingBy { it }.eachCount()
                val returning = next.added.filter { word ->
                    word.groupingBy { it }.eachCount().all { (ch, n) -> n <= wheel.getOrDefault(ch, 0) }
                }
                val candidates = returning + stage.wheel.toList().let { letters ->
                    letters.indices.flatMap { i -> letters.indices.flatMap { j ->
                        letters.indices.filter { k -> i != j && j != k && i != k }
                            .map { k -> "${letters[i]}${letters[j]}${letters[k]}" }
                    } }
                }
                val offGrid = candidates.firstOrNull { word ->
                    word !in bonus && word !in solved && stage.words.none { it.word == word } && engine.accepts(word)
                }
                if (offGrid != null) {
                    val (after, verdict) = run.submit(engine, offGrid, run.at + 500)
                    assertEquals(Trace.Bonus, verdict.trace)
                    bonus += offGrid
                    run = after
                    samples.putIfAbsent("first bonus", capture())
                }
                val revealed = mutableSetOf<Cell>()
                stage.words.filter { it.word in solved }.forEach { revealed.addAll(it.cells()) }
                // Resolve returning words first so a checkpoint can distinguish the unsolved
                // and solved versions of the same slot on the same stage.
                for (slot in hanging + stage.words) {
                    if (slot.word in solved || run.stage != stage) continue
                    val (after, verdict) = run.submit(engine, slot.word, run.at + 500)
                    assertTrue("$seed stage ${stage.stage} ${slot.word}: $verdict", verdict.trace is Trace.Grid)
                    revealed += slot.cells()
                    solved += stage.words.filter { revealed.containsAll(it.cells()) }.map { it.word }
                    run = after
                    if (run.stage == stage && slot in hanging) samples.putIfAbsent("returning slot solved", capture())
                }
                assertEquals(stage.stage + 1, run.stage.stage)
                assertEquals("all found words accounted for at stage ${stage.stage}", bonus + solved, run.found)
            }
            if (late == null && bonus.any { it !in solved }) late = capture()
        }
        assertTrue("fixtures reach fresh boards with bonuses after a reset", resets > 0 && "board reset" in samples)
        assertTrue("fixtures give past bonuses a slot", returned > 0)
        assertTrue("fixtures observe before and after solving a returning slot", "returning slot solved" in samples)
        val final = checkNotNull(late)
        samples["late run"] = final
        samples["result"] = final.copy(run = final.run.advance(final.run.at + 600_000))
        if (engine.language == "en") {
            assertEquals("English Bloom run budget", 16, seeds.count())
            assertEquals("English Bloom stage budget", 1_160, stages)
            assertEquals("English Bloom checkpoints", setOf(
                "first bonus", "bonus in an unsolved slot", "returning slot solved", "board reset", "late run", "result",
            ), samples.keys)
        }
        println("${engine.language}: 16 runs, $stages stages, $returned with returning bonuses, $resets resets, UI checkpoints ${samples.keys}")
        return samples
    }

    private fun compare(language: String) = runAndroidComposeUiTest<ComponentActivity> {
        val engine = app.assets.readEngine(language)
        val samples = checkpoints(engine).entries.toList()
        val screens = samples.mapIndexed { index, (_, sample) ->
            val prefs = app.getSharedPreferences("f117-bloom-$language-$index", Context.MODE_PRIVATE)
            assertTrue(prefs.edit().clear().putBoolean("yo", false).putString("game-language", language).putString(
                (if (language == "en") "" else "ru:") + "active-board", "bloom",
            ).putInt("generator", GEN_VERSION).putBoolean("sound", false).putBoolean("haptics", false).commit())
            val stamp = Stamp(sample.run.at, 0, null)
            val store = ProgressStore(prefs, language)
            val saved = BloomSave(sample.run, stamp)
            assertEquals(sample.run, runBlocking { store.saveBloom(saved, sample.run.ended != null, null) }?.run)
            assertEquals("fixture loads the saved run", sample.run, runBlocking { store.bloom() }?.run)
            prefs
        }
        val index = mutableIntStateOf(0)
        setContent {
            val i = index.intValue
            key(i) {
                App(engine, screens[i], { launchDate }, { samples[i].value.run.at }, { 0L }, { null })
            }
        }
        for ((i, entry) in samples.withIndex()) {
            runOnIdle { index.intValue = i }
            if (entry.key == "result") {
                waitUntil("Bloom result shown", 10_000) { motionTagExists("bloom-result") }
                assertTrue("the established Bloom result has no bonus list", !motionTagExists("bonus words"))
                f101Tap("bloom-again")
                waitUntil("new Bloom board with its starting score", 10_000) {
                    motionTagExists("wheel") && motionTag("score").fetchSemanticsNode()
                        .config.getOrNull(SemanticsProperties.Text)?.singleOrNull()?.text == "0"
                }
                assertBonus("Play again resets the bonus list", emptySet())
                continue
            }
            waitUntil("Bloom wheel shown", 10_000) { motionTagExists("wheel") }
            assertBonus(entry.key, entry.value.listed)
        }
    }

    private fun ComposeUiTest.assertBonus(checkpoint: String, expected: Set<String>) {
        val button = motionTag("bonus words")
        val bounds = button.fetchSemanticsNode().boundsInRoot
        val count = onAllNodes(SemanticsMatcher("badge inside the bonus button") { node ->
            bounds.contains(node.boundsInRoot.center) &&
                node.config.getOrNull(SemanticsProperties.Text)?.singleOrNull()?.text?.toIntOrNull() != null
        }, useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()
            ?.config?.get(SemanticsProperties.Text)?.single()?.text?.toInt() ?: 0
        button.performClick()
        waitForIdle()
        val listed = mutableListOf<String>()
        while (true) {
            listed += onAllNodes(hasTestTag("bonus-word"), useUnmergedTree = true).fetchSemanticsNodes()
                .filter { it.boundsInRoot.width > 0 }.map { it.config[SemanticsProperties.Text].single().text }
            val (page, pages) = (onAllNodesWithTag("page-dots", true).fetchSemanticsNodes().singleOrNull()
                ?.config?.get(SemanticsProperties.StateDescription) ?: "1/1").split('/').map(String::toInt)
            if (page == pages) break
            onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange) and
                !hasTestTag("page-dots"), useUnmergedTree = true).performTouchInput { swipeLeft() }
            waitForIdle()
        }
        assertEquals(checkpoint, expected, listed.toSet())
        assertEquals(checkpoint, expected.size, listed.size)
        assertEquals(checkpoint, expected.size, count)
    }
}
