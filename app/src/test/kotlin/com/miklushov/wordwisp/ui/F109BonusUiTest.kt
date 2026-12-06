package com.miklushov.wordwisp.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.ENDLESS_SALT_KEY
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
class F109BonusUiTest {
    private val endless = "endless:MEDIUM:0"
    private val board = Level(Tier.MEDIUM, "starelz", "stare",
        listOf(Placed("stare", 0, 0, 0), Placed("seat", 0, 0, 1)),
        emptyList(), emptyList(), 0.0, 0, 0)
    private val now = mutableLongStateOf(1_780_000_000_000)
    private val cues = mutableListOf<Beat>()
    private val pair = BonusPanel(2, listOf("ARSE", "EAST"))

    @Test fun endlessCountsAndListsCrudeAndOrdinaryBonusesAfterReopeningAndOnResult() = withGame(bloom = false) {
        submit("ARSE")
        submit("EAST")
        val live = liveBonuses()
        reopen(bloom = false)
        val reopened = liveBonuses()
        board.words.forEach { motionTrace(it.word); waitForIdle() }
        await("result")
        assertEquals("Endless live, reopened, and result count and words",
            listOf(pair, pair, pair), listOf(live, reopened, resultBonuses("result")))
    }

    @Test fun bloomCountsAndListsCrudeAndOrdinaryBonusesAfterReopening() = withGame(bloom = true) {
        submit("ARSE")
        submit("EAST")
        val live = liveBonuses()
        reopen(bloom = true)
        assertEquals("Bloom live and reopened count and words", listOf(pair, pair), listOf(live, liveBonuses()))
    }

    @Test fun endlessInsultWordRespondsLikeAnUnknownWord() = checkInsult(bloom = false)

    @Test fun bloomInsultWordRespondsLikeAnUnknownWordWithoutScoring() = checkInsult(bloom = true)

    private fun checkInsult(bloom: Boolean) = withGame(bloom) {
        val empty = BonusPanel(0, emptyList())
        val unknown = submit("ZLE")
        val before = liveBonuses()
        val scoreBefore = bloomScore()
        val rejected = submit("LEZ")
        assertEquals("Unknown fixture uses the miss sound cue", listOf(Beat.Miss), unknown)
        assertEquals("Insult word must match unknown word in feedback, counter, list, and score",
            Triple(unknown, empty, scoreBefore), Triple(rejected, liveBonuses(), bloomScore()))
        assertEquals("Unknown word leaves counter and list empty", empty, before)
        if (bloom) assertEquals("Unknown word does not score", 0, scoreBefore)
    }

    private fun withGame(bloom: Boolean, test: ComposeUiTest.() -> Unit) = runAndroidComposeUiTest<ComponentActivity> {
        val host = requireNotNull(activity)
        val prefs = host.getSharedPreferences("f109-game", Context.MODE_PRIVATE)
        check(prefs.edit().clear().putString(LANGUAGE_KEY, "en").putBoolean("tutorial-done", true)
            .putLong(ENDLESS_SALT_KEY, 55).commit())
        val store = ProgressStore(prefs)
        val engine = host.assets.readEngine("en")
        if (bloom) {
            val seed = BloomRun.start(engine, 55, now.longValue)
            val answers = board.words.map { it.word }
            val stage = seed.stage.copy(wheel = board.wheel, words = board.words,
                added = answers, tabu = listOf(board.wheel), used = answers)
            val save = BloomSave(seed.copy(stage = stage), Stamp(now.longValue, now.longValue, 1))
            checkNotNull(runBlocking { store.saveBloom(save, false, null) })
        } else store.rememberLevel(endless, board)
        val record: (Beat, Int) -> Unit = { beat, _ -> cues.add(beat) }
        setContent {
            CompositionLocalProvider(LocalFeedback provides record) {
                App(engine, prefs, { launchDate }, { now.longValue }, { now.longValue }, { 1 })
            }
        }
        open(bloom)
        test()
    }

    private fun ComposeUiTest.open(bloom: Boolean) {
        tap(if (bloom) "mode:bloom" else f101Route("tier:MEDIUM"))
        await("wheel")
    }

    private fun ComposeUiTest.reopen(bloom: Boolean) {
        tap("game-menu")
        tap("menu-home")
        await("home-screen")
        open(bloom)
    }

    private fun ComposeUiTest.submit(word: String): List<Beat> {
        runOnIdle { cues.clear() }
        motionTrace(word)
        fun answer() = cues.filter { it != Beat.Select && it != Beat.Back }
        waitUntil("a response to $word", 10_000) { runOnIdle { answer().isNotEmpty() } }
        return runOnIdle { answer() }
    }

    private data class BonusPanel(val count: Int?, val words: List<String>)

    private fun ComposeUiTest.liveBonuses(): BonusPanel {
        val bounds = motionTag("bonus words").fetchSemanticsNode().boundsInRoot
        val badge = onAllNodes(SemanticsMatcher("numeric text over the bonus button") { node ->
            bounds.contains(node.boundsInRoot.center) && node.texts().singleOrNull()?.toIntOrNull() != null
        }, useUnmergedTree = true).fetchSemanticsNodes().single().texts().single().toInt()
        tap("bonus words")
        val words = onAllNodesWithTag("bonus-word", useUnmergedTree = true).fetchSemanticsNodes()
            .flatMap { it.labels() }.filter(::isWord)
        onNodeWithText("Bonus words", useUnmergedTree = true).performTouchInput { click() }
        waitForIdle()
        return BonusPanel(badge, words.sorted())
    }

    private fun ComposeUiTest.resultBonuses(tag: String): BonusPanel {
        val scope = hasAnyAncestor(hasTestTag(tag))
        val captions = onAllNodes(scope and hasText("Bonus"), useUnmergedTree = true).fetchSemanticsNodes()
        val count = captions.singleOrNull()?.parent?.labels().orEmpty()
            .mapNotNull { it.removePrefix("+").toIntOrNull() }.singleOrNull()
        return BonusPanel(count, labelsUnder(hasTestTag(tag)).filter(::isWord).sorted())
    }

    private fun ComposeUiTest.bloomScore(): Int? = onAllNodesWithTag("score", useUnmergedTree = true)
        .fetchSemanticsNodes().singleOrNull()?.labels()?.singleOrNull()?.toInt()

    private fun isWord(text: String) = text.length in 3..8 && text.all { it in 'A'..'Z' }

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

    private fun SemanticsNode.labels(): List<String> = texts() + children.flatMap { it.labels() }

    private fun ComposeUiTest.labelsUnder(matcher: SemanticsMatcher) =
        onAllNodes(hasAnyAncestor(matcher), useUnmergedTree = true).fetchSemanticsNodes()
            .flatMap { it.texts() }

    private fun ComposeUiTest.await(tag: String) {
        waitUntilAtLeastOneExists(hasTestTag(tag), timeoutMillis = 10_000, useUnmergedTree = true)
        waitForIdle()
    }

    private fun ComposeUiTest.tap(tag: String) {
        await(tag)
        motionTag(tag).performClick()
        waitForIdle()
    }
}
