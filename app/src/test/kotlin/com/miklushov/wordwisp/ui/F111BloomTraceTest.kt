package com.miklushov.wordwisp.ui

import android.content.SharedPreferences
import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.engine.BloomEvent
import com.miklushov.wordwisp.engine.BloomRules
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Cell
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Trace
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.model.MultipleFailureException
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.text.NumberFormat
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(shadows = [BloomSubmitShadow::class], instrumentedPackages = ["com.miklushov.wordwisp.engine"])
class F111BloomTraceTest {
    @Test fun twoScoresBeforeOneFrameDoNotLoseTheFirstAward() = scorePair(together = true)

    @Test fun equalScoresOnSeparateFramesRestartThePointsFloat() = scorePair(together = false)

    private fun scoringWords(engine: Engine, start: Long, together: Boolean): Triple<BloomRun, String, String> {
        val boards = (0L..64L).asSequence().flatMap { seed ->
            generateSequence(BloomRun.start(engine, seed, start, com.miklushov.wordwisp.engine.Tier.EXPERT)) { board ->
                board.stage.words.fold(board) { current, slot ->
                    if (current.stage == board.stage) current.submit(engine, slot.word, start).first else current
                }
            }.take(if (together) 7 else 1)
        }
        return boards.firstNotNullOf { board ->
            board.stage.words.firstNotNullOfOrNull outer@{ a ->
                if ((engine.wordRank(a.word) >= 10_000) != together) return@outer null
                val (next, one) = board.submit(engine, a.word, start)
                if (one.cleared || one.points == 0) return@outer null
                board.stage.words.firstOrNull { b ->
                    val two = next.submit(engine, b.word, start).second
                    engine.wordRank(b.word) < 10_000 && !two.cleared && two.points > 0 &&
                        (together || one.points == two.points)
                }?.let { Triple(board, a.word, it.word) }
            }
        }
    }

    @Test fun theFirstCommonWordAfterRestartCannotInheritRareStyling() = f101Window { prefs ->
        val engine = requireNotNull(activity).assets.readEngine("en")
        val start = 1_800_000_000_000L
        val (run, rare) = scoringWords(engine, start, together = true)
        val store = ProgressStore(prefs)
        runBlocking { store.saveBloom(BloomSave(run, Stamp(start, start, 1)), false, null) }
        setContent {
            BloomScreen(engine, store, { start }, { start }, { 1 }, home = {}, dismiss = {}, tier = run.tier)
        }
        waitUntilAtLeastOneExists(hasTestTag("wheel"), 5_000, useUnmergedTree = true)
        val old = motionTag("hp").fetchSemanticsNode().id
        motionTrace(rare)
        waitUntilAtLeastOneExists(hasText("✦ Rare", substring = true), 5_000, useUnmergedTree = true)
        f101Tap("game-menu")
        f101Tap("menu-restart")
        waitUntil("The new board is displayed", 5_000) { motionTag("hp").fetchSemanticsNode().id != old }
        waitForIdle()
        val fresh = runBlocking { checkNotNull(store.bloom()).run }
        val common = fresh.stage.words.first { engine.wordRank(it.word) < 10_000 }.word
        val amount = fresh.submit(engine, common, start).second.points
        motionTrace(common)
        waitUntilAtLeastOneExists(hasText("+$amount", substring = true), 5_000, useUnmergedTree = true)
        onNodeWithText("+$amount", substring = true, useUnmergedTree = true).assertTextEquals("+$amount")
    }

    private fun scorePair(together: Boolean) = f101Window { prefs ->
        val engine = requireNotNull(activity).assets.readEngine("en")
        val start = 1_800_000_000_000L
        val (run, first, second) = scoringWords(engine, start, together)
        val after = run.submit(engine, first, start).first
        val sum = after.submit(engine, second, start).first.score - run.score
        val store = ProgressStore(prefs)
        runBlocking { store.saveBloom(BloomSave(run, Stamp(start, start, 1)), false, null) }
        val beats = CopyOnWriteArrayList<Beat>()
        setContent {
            CompositionLocalProvider(LocalFeedback provides { beat, _ -> beats.add(beat) }) {
                BloomScreen(engine, store, { start }, { start }, { 1 }, home = {}, dismiss = {}, tier = run.tier)
            }
        }
        waitUntilAtLeastOneExists(hasTestTag("wheel"), 5_000, useUnmergedTree = true)
        val gate = BloomSubmitShadow.Gate(first)
        BloomSubmitShadow.gate = gate
        fun awaitScores(count: Int) = waitUntil("The words score on this board", 5_000) {
            runOnUiThread { mainClock.scheduler.runCurrent() }
            beats.count { it == Beat.Grid } == count
        }
        try {
            motionTrace(first)
            waitUntil("The first word holds the queue", 5_000) { gate.entered.count == 0L }
            mainClock.autoAdvance = false
            if (together) motionTrace(second)
            gate.release.countDown()
            if (!together) {
                awaitScores(1)
                val float = onNodeWithText("+${after.score - run.score}", useUnmergedTree = true)
                mainClock.advanceTimeBy(48)
                val firstInk = float.inkContrast()
                mainClock.advanceTimeBy(320)
                val faded = float.inkContrast()
                motionTrace(second)
                awaitScores(2)
                mainClock.advanceTimeBy(48)
                val secondInk = float.inkContrast()
                assertTrue("Equal scores must each start near full opacity: $firstInk, $faded, $secondInk",
                    firstInk > .15f && faded < firstInk * .6f && secondInk >= firstInk * .9f)
                return@f101Window
            }
            awaitScores(2)
            repeat(12) {
                mainClock.advanceTimeByFrame()
                val floats = onAllNodes(hasText("+", substring = true), useUnmergedTree = true)
                    .fetchSemanticsNodes().flatMap(::f101Labels).filterNot { it.endsWith("%") }
                assertEquals("One frame must float both awards including the first word’s rarity",
                    listOf("+$sum ✦ Rare"), floats)
            }
        } finally {
            mainClock.autoAdvance = true
            gate.release.countDown()
            BloomSubmitShadow.gate = null
        }
    }

    private fun delayedWrite(prefs: SharedPreferences, gate: BloomSubmitShadow.Gate, record: Boolean = true): SharedPreferences {
        return object : SharedPreferences by prefs {
            override fun edit(): SharedPreferences.Editor {
                val real = prefs.edit()
                return object : SharedPreferences.Editor by real {
                    private var writesRun = false
                    private var recordsRun = false
                    override fun remove(key: String): SharedPreferences.Editor = apply { real.remove(key) }
                    override fun putString(key: String, value: String?): SharedPreferences.Editor = apply {
                        if (key == "bloom-top") recordsRun = true
                        if (key == "bloom-run") writesRun = true
                        real.putString(key, value)
                    }
                    override fun commit(): Boolean {
                        if (recordsRun == record && (record || writesRun)) {
                            gate.entered.countDown()
                            check(gate.release.await(15, TimeUnit.SECONDS)) { "The test did not release the Bloom write" }
                        }
                        return real.commit()
                    }
                }
            }
        }
    }

    private fun gatedBoard(
        scale: Float = 1f, expired: Boolean = false, result: Boolean = false, record: Boolean = false,
        checkBoard: ComposeUiTest.(BloomRun, ProgressStore, List<Beat>, BloomSubmitShadow.Gate, AtomicLong) -> Unit,
    ) = f101Window(motionScale = scale) { prefs ->
        val engine = requireNotNull(activity).assets.readEngine("en")
        val start = 1_800_000_000_000L
        val time = AtomicLong(start)
        val initial = BloomRun.start(engine, start, start)
        val run = if (result) {
            val scored = initial.submit(engine, initial.stage.words.first().word, start).first
            time.addAndGet(scored.msUntilEmpty())
            scored.advance(time.get())
        } else initial
        val stamp = Stamp(time.get(), time.get(), 1)
        runBlocking { ProgressStore(prefs).saveBloom(BloomSave(run, stamp), result, null) }
        val gate = BloomSubmitShadow.Gate("")
        val store = ProgressStore(delayedWrite(prefs, gate, record))
        val beats = CopyOnWriteArrayList<Beat>()
        try {
            setContent {
                CompositionLocalProvider(LocalFeedback provides { beat, _ -> beats.add(beat) }) {
                    BloomScreen(engine, store, time::get, time::get, { 1 }, home = {}, dismiss = {})
                }
            }
            waitUntilAtLeastOneExists(hasTestTag(if (result) "bloom-again" else "wheel"), 5_000, useUnmergedTree = true)
            waitForIdle()
            if (expired) {
                f101Tap("game-menu")
                time.addAndGet(run.msUntilEmpty() + 1)
                mainClock.advanceTimeBy(500)
                waitUntil("The menu covers an expired board", 5_000) {
                    motionTag("hp").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current == 0f
                }
            }
            checkBoard(run, store, beats, gate, time)
        } finally {
            gate.release.countDown()
            mainClock.autoAdvance = true
        }
    }

    private fun ComposeUiTest.awaitWrite(gate: BloomSubmitShadow.Gate) {
        waitUntil("The write reached disk", 5_000) {
            runOnUiThread { mainClock.scheduler.runCurrent() }
            gate.entered.count == 0L
        }
    }

    private fun ComposeUiTest.finishRestart(gate: BloomSubmitShadow.Gate, store: ProgressStore, run: BloomRun): Long {
        mainClock.autoAdvance = false
        gate.release.countDown()
        waitUntil("The fresh seed is durable before the next frame", 5_000) {
            runOnUiThread { mainClock.scheduler.runCurrent() }
            runBlocking { store.bloom() }?.run?.let { it.seed != run.seed && it.ended == null } == true
        }
        runOnUiThread { mainClock.scheduler.runCurrent() }
        return runBlocking { checkNotNull(store.bloom()).run.seed }
    }

    @Test fun startOverDoesNotCutDirectlyToTheFreshBoard() = restartFade()

    @Test fun removingAnimationsDoesNotSkipTheStartOverFade() = restartFade(scale = 0f)

    @Test fun expiryUnderTheMenuDoesNotReplaceStartOverWithARunEnd() = restartFade(expired = true)

    private fun restartFade(scale: Float = 1f, expired: Boolean = false) = gatedBoard(scale, expired) { run, store, beats, gate, _ ->
        val old = motionTag("hp").fetchSemanticsNode().id
        if (!expired) f101Tap("game-menu")
        f101Tap("menu-restart")
        awaitWrite(gate)
        motionTag("menu-restart").assertDoesNotExist()
        assertEquals(old, motionTag("hp").fetchSemanticsNode().id)
        finishRestart(gate, store, run)
        val ids = mutableListOf<Int>()
        val contrast = mutableListOf<Float>()
        repeat(36) {
            mainClock.advanceTimeByFrame()
            motionTag("bloom-result").assertDoesNotExist()
            ids += motionTag("hp").fetchSemanticsNode().id
            if (ids.last() == old) contrast += motionTag("stage").inkContrast()
        }
        assertTrue("Start over must not announce a result: $beats", beats.none { it in listOf(Beat.Win, Beat.Miss, Beat.Best, Beat.End) })
        assertTrue("Only the old HUD then one fresh HUD may appear: $ids",
            ids.last() != old && ids.dropWhile { it == old }.all { it == ids.last() })
        assertTrue("Old stage ink must fade across several frames after save: $contrast",
            contrast.distinct().size >= 4 && contrast.last() < contrast.first() * .3f)
    }

    private fun SemanticsNodeInteraction.inkContrast(): Float {
        val pixels = captureToImage().toPixelMap()
        // Only the left half of a points label is clear of the growing score.
        var light = 0f
        var dark = 1f
        for (y in 0 until pixels.height) for (x in 0 until pixels.width / 2) {
            val green = pixels[x, y].green
            light = maxOf(light, green)
            dark = minOf(dark, green)
        }
        return light - dark
    }

    private fun ComposeUiTest.startOver(gate: BloomSubmitShadow.Gate): Int {
        val old = motionTag("hp").fetchSemanticsNode().id
        f101Tap("game-menu")
        f101Tap("menu-restart")
        awaitWrite(gate)
        return old
    }

    @Test fun hintsStayDisabledUntilTheFreshBoardAppears() = gatedBoard { run, store, _, gate, _ ->
        val old = startOver(gate)
        motionTag("hint").assertIsNotEnabled()
        finishRestart(gate, store, run)
        repeat(36) { frame ->
            mainClock.advanceTimeByFrame()
            val exiting = motionTag("hp").fetchSemanticsNode().id == old
            if (frame == 3) {
                val enabled = isEnabled().matches(motionTag("hint").fetchSemanticsNode())
                assertTrue("Hints must stay disabled during exit: old=$exiting, enabled=$enabled", exiting && !enabled)
            }
            if (exiting) motionTag("hint").assertIsNotEnabled() else motionTag("hint").assertIsEnabled()
        }
    }

    @Test fun aTraceOnTheOutgoingBoardCannotScoreOnTheFreshRun() = gatedBoard { run, store, beats, gate, _ ->
        val old = startOver(gate)
        finishRestart(gate, store, run)
        mainClock.advanceTimeBy(64)
        val outgoing = motionTag("hp").fetchSemanticsNode().id == old
        val word = if (outgoing) run.stage.words.first().word else
            runBlocking { checkNotNull(store.bloom()).run.stage.words.first().word }
        motionTrace(word)
        mainClock.advanceTimeByFrame()
        val immediate = beats.count { it == Beat.Miss }
        waitUntil("The traced word has a verdict", 5_000) {
            runOnUiThread { mainClock.scheduler.runCurrent() }
            Beat.Miss in beats || Beat.Grid in beats
        }
        mainClock.advanceTimeBy(600)
        val score = runBlocking { store.bloom() }?.run?.score
        assertTrue("An exit trace needs an immediate Miss on the old board: old=$outgoing, beats=$beats, score=$score",
            outgoing && immediate == 1 && score == 0)
    }

    @Test fun aSecondStartOverDuringExitCannotSaveAnotherSeed() = gatedBoard { run, store, _, gate, _ ->
        val old = startOver(gate)
        f101Tap("game-menu")
        val seed = finishRestart(gate, store, run)
        val ids = mutableListOf<Int>()
        repeat(45) { frame ->
            mainClock.advanceTimeByFrame()
            ids += motionTag("hp").fetchSemanticsNode().id
            if (frame == 3) motionTag("menu-restart").performClick()
        }
        val saved = runBlocking { store.bloom() }?.run?.seed
        assertTrue("A second Start over must not interrupt the exit or replace seed $seed: saved=$saved, HUDs=$ids",
            ids[3] == old && ids.last() != old && ids.dropWhile { it == old }.all { it == ids.last() } &&
                saved == seed && store.bloomScores().size == 1)
    }

    // A replayed win, returning result or stalled handoff can hide between the save and the end of entry.
    @Test fun playAgainDoesNotReplayTheWinOrDelayTheNewBoard() = gatedBoard(result = true) { run, store, beats, gate, _ ->
        assertEquals(listOf(Beat.Best), beats.filter { it == Beat.Best || it == Beat.Win })
        f101Tap("bloom-again")
        awaitWrite(gate)
        fun hpId() = onAllNodesWithTag("hp", useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()?.id
        val outgoing = hpId()
        finishRestart(gate, store, run)
        var gone = false
        var fresh: Int? = null
        for (frame in 1..30) {
            mainClock.advanceTimeByFrame()
            val result = onAllNodesWithTag("bloom-result", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            assertTrue("The result returned on frame $frame", !gone || !result)
            gone = !result
            val id = hpId()
            if (fresh == null && id != outgoing) fresh = id
            assertTrue("The fresh board changed or disappeared on frame $frame", fresh == null || id == fresh)
            if (frame == 150 / 16 + 5) assertTrue("Play again exceeded 150 ms plus five frames", gone && fresh != null)
        }
        assertEquals("Play again must not replay a best or win", listOf(Beat.Best), beats.filter { it == Beat.Best || it == Beat.Win })
    }

    @Test fun traceBehindExpiryGetsItsOwnMissAndShakeBeforeTheResult() = gatedBoard(record = true) { run, store, beats, gate, time ->
        mainClock.autoAdvance = false
        time.addAndGet(run.msUntilEmpty() + 1)
        mainClock.advanceTimeBy(500)
        awaitWrite(gate)
        val word = run.stage.words.first().word
        motionTrace(word)
        gate.release.countDown()
        waitUntil("The expiry tick has committed", 5_000) {
            runOnUiThread { mainClock.scheduler.runCurrent() }
            runBlocking { store.bloom() }?.run?.ended != null
        }
        val centers = mutableListOf<Float>()
        repeat(10) {
            mainClock.advanceTimeByFrame()
            motionTag("wheel").assertExists()
            onAllNodes(hasText(word.uppercase()), useUnmergedTree = true).fetchSemanticsNodes()
                .singleOrNull()?.let { centers += it.boundsInRoot.center.x }
        }
        val misses = beats.count { it == Beat.Miss }
        assertTrue("Expiry and the queued trace need End, Miss and a shaking word: $beats, x=$centers",
            misses == 1 && beats.count { it == Beat.End } == 1 && centers.size >= 3 && centers.max() - centers.min() > 2f)
    }

    @Test fun queuedHintKeepsItsHpFeedbackWhileStartOverIsSaving() = queuedHintThenStartOver()

    @Test fun queuedHintShowsItsChargeWhenStartOverFinishesBetweenFrames() = queuedHintThenStartOver(instantRestart = true)

    @Test fun theFreshHudCannotInheritPointsOrHpFromQueuedInputs() =
        queuedHintThenStartOver(instantRestart = true, score = true)

    private fun queuedHintThenStartOver(instantRestart: Boolean = false, score: Boolean = false) = f101Window { prefs ->
        val engine = requireNotNull(activity).assets.readEngine("en")
        val start = 1_800_000_000_000L
        val stamp = Stamp(start, start, 1)
        val run = BloomRun.start(engine, start, start)
        val restartSave = BloomSubmitShadow.Gate("")
        val store = ProgressStore(prefs, bloomPrefs = delayedWrite(prefs, restartSave))
        runBlocking { store.saveBloom(BloomSave(run, stamp), false, confirmed = null) }
        val beats = CopyOnWriteArrayList<Beat>()
        setContent {
            CompositionLocalProvider(LocalFeedback provides { beat, _ -> beats.add(beat) }) {
                BloomScreen(engine, store, { start }, { start }, { 1 }, home = {}, dismiss = {})
            }
        }
        waitUntilAtLeastOneExists(hasTestTag("wheel"), 5_000, useUnmergedTree = true)
        assertTrue("Bloom needs a paid hint to test feedback through Start over", motionTagExists("hint"))

        fun fillWidth(): Int {
            val pixels = motionTag("hp").captureToImage().toPixelMap()
            val y = pixels.height / 2
            val ink = pixels[8, y]
            return (8 until pixels.width).first { pixels[it, y] != ink }
        }
        val slot = if (score) run.stage.words.first { word ->
            run.stage.words.any { other -> other.cells().any { it !in word.cells() } }
        } else null
        val heldTrace = BloomSubmitShadow.Gate(slot?.word ?: run.stage.wheel.take(2))
        BloomSubmitShadow.gate = heldTrace
        try {
            motionTrace(heldTrace.word)
            waitUntil("The trace holds the queue", 5_000) { heldTrace.entered.count == 0L }
            val occupied = slot?.cells().orEmpty().map { "cell:${it.r}:${it.c}" }
            val cell = f101Letters().entries.first { it.value.isEmpty() && it.key !in occupied }.key
            f101Tap("hint")
            f101Tap(cell)
            f101Tap("game-menu")
            f101Tap("menu-restart")
            mainClock.autoAdvance = false
            val before = fillWidth()
            heldTrace.release.countDown()
            waitUntil("The queued hint opens before Start over saves", 5_000) {
                runOnUiThread { mainClock.scheduler.runCurrent() }
                Beat.Hint in beats && restartSave.entered.count == 0L
            }
            val old = motionTag("hp").fetchSemanticsNode().id
            if (instantRestart) assertEquals(start + 1, finishRestart(restartSave, store, run))
            if (score) {
                assertTrue(Beat.Grid in beats)
                repeat(36) {
                    mainClock.advanceTimeByFrame()
                    val bar = motionTag("hp").fetchSemanticsNode()
                    if (bar.id != old) {
                        val labels = onAllNodes(hasText("%", substring = true) or hasText("+", substring = true),
                            useUnmergedTree = true).fetchSemanticsNodes().flatMap(::f101Labels)
                            .filter { it.startsWith("+") || it.startsWith("−") }
                        assertTrue("No old HP or points on the first fresh frame: $labels", labels.isEmpty())
                        val hp = bar.config[SemanticsProperties.ProgressBarRangeInfo].current
                        assertEquals("The first fresh bar starts at its own HP", bar.size.width * hp, fillWidth().toFloat(), 3f)
                        return@f101Window
                    }
                }
                throw AssertionError("The queued awards must give way to a fresh HUD")
            }
            val charge = "−" + NumberFormat.getPercentInstance(requireNotNull(activity)
                .resources.configuration.locales[0]).format(.1875)
            val widths = mutableListOf<Int>()
            var showedCharge = false
            repeat(24) { frame ->
                mainClock.advanceTimeByFrame()
                if (frame < 5) widths += fillWidth()
                showedCharge = showedCharge || onAllNodes(hasText(charge), useUnmergedTree = true)
                    .fetchSemanticsNodes().any { !it.boundsInWindow.isEmpty }
            }
            assertTrue("A paid hint must show its HP loss even when followed by Start over. " +
                "Before=$before, first widths=$widths, visible label=$showedCharge",
                widths.first() >= before - 3 && showedCharge)
        } finally {
            mainClock.autoAdvance = true
            restartSave.release.countDown()
            heldTrace.release.countDown()
            BloomSubmitShadow.gate = null
        }
    }

    @Test fun aHintAppliedBeforeTheClearingTraceStillTriggersGrowth() = f101Window { prefs ->
        val engine = requireNotNull(activity).assets.readEngine("en")
        val start = 1_800_000_000_000L
        val (run, setupWord, hintedWord, lastWord, target) = checkNotNull((0L..128L).firstNotNullOfOrNull { seed ->
            val run = BloomRun.start(engine, seed, start)
            if (run.stage.words.size != 3) return@firstNotNullOfOrNull null
            val (setup, hinted, last) = run.stage.words.sortedBy { it.word.length }
            val target = (hinted.cells() - setup.cells().toSet() - last.cells().toSet()).firstOrNull()
            if (target != null && (hinted.cells() - setup.cells().toSet()).size == 2) {
                GrowthFixture(run, setup, hinted, last, target)
            } else null
        }) { "A three-slot opening with a hint target unique to the middle slot is required" }
        val store = com.miklushov.wordwisp.ProgressStore(prefs)
        kotlinx.coroutines.runBlocking {
            store.saveBloom(com.miklushov.wordwisp.BloomSave(run, com.miklushov.wordwisp.Stamp(start, start, 1)),
                false, confirmed = null)
        }
        val beats = java.util.concurrent.CopyOnWriteArrayList<Beat>()
        setContent {
            CompositionLocalProvider(LocalFeedback provides { beat, _ -> beats.add(beat) }) {
                App(engine, prefs, { launchDate }, now = { start }, monotonic = { start }, bootCount = { 1 })
            }
        }
        f101Tap("mode:bloom")
        waitUntilAtLeastOneExists(hasTestTag("wheel"), 5_000, useUnmergedTree = true)
        assertTrue("Bloom needs a hint control for the mixed-input clear", motionTagExists("hint"))
        val first = (hintedWord.cells() - setupWord.cells().toSet() - target).single()
        val firstTag = "cell:${first.r}:${first.c}"
        f101Tap("hint")
        f101Tap(firstTag)
        waitUntil("The setup hint is visible", 5_000) { f101Letters()[firstTag]?.isNotEmpty() == true }

        val traceGate = BloomSubmitShadow.Gate(setupWord.word)
        val hintGate = BloomSubmitShadow.Gate("hint")
        BloomSubmitShadow.gate = traceGate
        BloomSubmitShadow.hintGate = hintGate
        try {
            motionTrace(setupWord.word)
            waitUntil("The setup trace is processing", 5_000) { traceGate.entered.count == 0L }
            f101Tap("hint")
            f101Tap("cell:${target.r}:${target.c}")
            traceGate.release.countDown()
            waitUntil("The hint follows the setup trace in the input queue", 5_000) { hintGate.entered.count == 0L }
            waitUntil("The setup trace is drawn before the last trace starts", 5_000) {
                val labels = f101Letters()
                setupWord.cells().all { labels["cell:${it.r}:${it.c}"]?.isNotEmpty() == true }
            }
            motionTrace(lastWord.word)
            hintGate.release.countDown()
            waitUntil("The queued trace advances to stage two", 5_000) {
                f101Labels(motionTag("stage").fetchSemanticsNode()).any { "2" in it }
            }
            waitForIdle()
            assertEquals("A stage clear after a queued hint must run the growth transition and its Stage beat",
                listOf(Beat.Stage), beats.filter { it == Beat.Stage || it == Beat.Win })
        } finally {
            traceGate.release.countDown()
            hintGate.release.countDown()
            BloomSubmitShadow.gate = null
            BloomSubmitShadow.hintGate = null
        }
    }

    private data class GrowthFixture(
        val run: BloomRun,
        val setup: com.miklushov.wordwisp.engine.Placed,
        val hinted: com.miklushov.wordwisp.engine.Placed,
        val last: com.miklushov.wordwisp.engine.Placed,
        val target: com.miklushov.wordwisp.engine.Cell,
    )

    @Test fun aTracedClearWithTooFewUnhintedLettersShowsOnlyStagePoints() = f101Window { prefs ->
        val engine = requireNotNull(activity).assets.readEngine("en")
        val start = 1_800_000_000_000L
        val tiers = com.miklushov.wordwisp.engine.Tier.EXPERT
        val candidates = (0L..32L).asSequence().flatMap { seed ->
            generateSequence(BloomRun.start(engine, seed, start, tiers)) { run ->
                run.stage.words.fold(run) { current, word ->
                    if (current.stage != run.stage) current else current.submit(engine, word.word, start).first
                }
            }.take(7)
        }
        val (before, slot) = checkNotNull(candidates.firstNotNullOfOrNull { run ->
            run.stage.words.firstNotNullOfOrNull choice@{ slot ->
                if (engine.wordRank(slot.word) < 10_000 || slot.word in run.found) return@choice null
                val prepared = run.stage.words.filter { it != slot }.fold(run) { current, word ->
                    if (current.stage != run.stage) current else current.submit(engine, word.word, start).first
                }
                val filled = prepared.solved.flatMap { prepared.stage.words[it].cells() }.toSet()
                val price = 0.1875 / (1 + 0.6 * kotlin.math.ln(run.stage.stage.toDouble()))
                if (prepared.stage == run.stage && slot.cells().count { it !in filled } >= slot.word.length - 1 &&
                    prepared.hp > price * (slot.word.length - 2) + 0.25 / run.stage.stage) prepared to slot else null
            }
        }) { "A playable rare slot with enough empty cells is required" }
        val store = com.miklushov.wordwisp.ProgressStore(prefs)
        kotlinx.coroutines.runBlocking {
            store.saveBloom(com.miklushov.wordwisp.BloomSave(before, com.miklushov.wordwisp.Stamp(start, start, 1)),
                false, confirmed = null)
        }
        setContent { App(engine, prefs, { launchDate }, now = { start }, monotonic = { start }, bootCount = { 1 }) }
        f101Tap("mode:bloom")
        waitUntilAtLeastOneExists(hasTestTag("wheel"), 5_000, useUnmergedTree = true)
        assertTrue("Bloom must offer hints to reduce a rare slot's reward length", motionTagExists("hint"))
        val targets = slot.cells().map { "cell:${it.r}:${it.c}" }
            .filter { f101Letters().getValue(it).isEmpty() }.take(slot.word.length - 2)
        for (target in targets) {
            f101Tap("hint")
            motionTag(target).performTouchInput { click() }
            waitUntil("The paid letter opens", 5_000) { f101Letters()[target]?.isNotEmpty() == true }
        }
        val hinted = checkNotNull(kotlinx.coroutines.runBlocking { store.bloom() }?.run)
        motionTrace(slot.word)
        waitUntil("The traced slot clears the stage", 5_000) {
            f101Labels(motionTag("stage").fetchSemanticsNode()).any { "${before.stage.stage + 1}" in it }
        }
        val after = checkNotNull(kotlinx.coroutines.runBlocking { store.bloom() }?.run)
        val points = com.miklushov.wordwisp.engine.BloomRules.stageClear(hinted.stage.stage, hinted.hp)
        assertEquals("Only stage-clear points should be awarded", points, after.score - hinted.score)
        val popup = onAllNodes(hasText("+$points", substring = true), useUnmergedTree = true)
            .fetchSemanticsNodes().flatMap(::f101Labels)
        assertEquals("Stage-clear points must not be presented as a rare-word reward for ${slot.word}", listOf("+$points"), popup)
    }

    @Test fun advancingBloomStageCancelsPickingStartedWhileTheClearWasPending() = f101Window { prefs ->
        val engine = requireNotNull(activity).assets.readEngine("en")
        val start = 1_800_000_000_000L
        setContent { App(engine, prefs, { launchDate }, now = { start }, monotonic = { start }) }
        f101Tap("mode:bloom")
        waitUntilAtLeastOneExists(hasTestTag("wheel"), 5_000, useUnmergedTree = true)
        assertTrue("Bloom needs a hint control to enter picking before a stage change", motionTagExists("hint"))
        var run = BloomRun.start(engine, start, start)
        val words = run.stage.words
        val last = words.first { word ->
            val (next, event) = run.submit(engine, word.word, start)
            if (event.cleared) return@first true
            if (event.trace !is Trace.Grid) return@first false
            motionTrace(word.word)
            run = next
            val cells = run.solved.flatMap { words[it].cells() }.toSet()
            waitUntil("The setup trace fills its cells", 10_000) {
                val letters = f101Letters()
                cells.all { letters["cell:${it.r}:${it.c}"]?.isNotEmpty() == true }
            }
            false
        }.word
        val pickable = hasContentDescription("open the letter", substring = true)
        val gate = BloomSubmitShadow.Gate(last)
        BloomSubmitShadow.gate = gate
        try {
            motionTrace(last)
            waitUntil("The clearing trace has entered BloomRun.submit", 10_000) { gate.entered.count == 0L }
            f101Tap("hint")
            assertTrue("Picking must be active on the old stage", f101Cells().any { pickable.matches(it) })
            gate.release.countDown()
            waitUntil("The next Bloom stage is visible", 10_000) { f101Labels(motionTag("stage").fetchSemanticsNode()).any { "2" in it } }
            assertTrue("Picking from the previous stage must not make next-stage empty cells actionable",
                f101Cells().none { pickable.matches(it) })
        } finally {
            gate.release.countDown()
            BloomSubmitShadow.gate = null
        }
    }

    @Test fun hintQueuedBehindExpiryGetsItsOwnMissBeat() = f101Window { prefs ->
        val engine = requireNotNull(activity).assets.readEngine("en")
        val start = 1_800_000_000_000L
        val time = mutableLongStateOf(start)
        val lateClockRead = java.util.concurrent.CountDownLatch(1)
        val beats = java.util.concurrent.CopyOnWriteArrayList<Beat>()
        setContent {
            CompositionLocalProvider(LocalFeedback provides { beat, _ -> beats.add(beat) }) {
                App(engine, prefs, { launchDate }, now = { time.longValue }, monotonic = {
                    time.longValue.also { if (it > start) lateClockRead.countDown() }
                })
            }
        }
        f101Tap("mode:bloom")
        waitUntilAtLeastOneExists(hasTestTag("wheel"), 5_000, useUnmergedTree = true)
        assertTrue("Bloom needs a hint control to test expiry of a queued hint", motionTagExists("hint"))
        val run = BloomRun.start(engine, start, start)
        val gate = BloomSubmitShadow.Gate(run.stage.words.first().word)
        BloomSubmitShadow.gate = gate
        try {
            motionTrace(gate.word)
            waitUntil("A trace is holding the Bloom queue", 5_000) { gate.entered.count == 0L }
            f101Tap("hint")
            waitForIdle()
            val target = f101Letters().entries.first { it.value.isEmpty() }.key
            runOnIdle { time.longValue = start + 2 * run.msUntilEmpty() }
            waitUntil("Bloom samples the expired clock while the trace is pending", 5_000) { lateClockRead.count == 0L }
            // The expiry tick is ahead of this pick, while the visible board is still live.
            f101Tap(target)
            gate.release.countDown()
            waitUntil("Run expiry shows the result", 5_000) { motionTagExists("bloom-result") }
            assertEquals("Run expiry", 1, beats.count { it == Beat.End })
            assertEquals("Queued hint rejection", 1,
                beats.count { it == Beat.Miss })
        } finally {
            gate.release.countDown()
            BloomSubmitShadow.gate = null
        }
    }

    @Test fun queuedHintChargesDoNotSkipTheFirstPartOfTheHpAnimation() = queuedHpFeedback()

    @Test fun hintChargesInSeparateFramesEachShowTheirOwnPrice() = f101Window { prefs ->
        val engine = requireNotNull(activity).assets.readEngine("en")
        val start = 1_800_000_000_000L
        val beats = java.util.concurrent.CopyOnWriteArrayList<Beat>()
        setContent {
            CompositionLocalProvider(LocalFeedback provides { beat, _ -> beats.add(beat) }) {
                App(engine, prefs, { launchDate }, now = { start }, monotonic = { start })
            }
        }
        f101Tap("mode:bloom")
        waitUntilAtLeastOneExists(hasTestTag("wheel"), 5_000, useUnmergedTree = true)
        waitForIdle()
        val (first, second) = f101Letters().filterValues(String::isEmpty).keys.take(2)
        val hpLabels = onAllNodes(hasText("−", substring = true) or hasText("+", substring = true),
            useUnmergedTree = true)
        val labels = mutableListOf<String>()
        var previousFrame = emptyMap<Int, Pair<String, Float>>()

        fun sampleFrame() {
            mainClock.advanceTimeByFrame()
            val currentFrame = hpLabels.fetchSemanticsNodes().filter { !it.boundsInWindow.isEmpty }.associate {
                it.id to (f101Labels(it).single() to it.boundsInRoot.top)
            }.filterValues { it.first.endsWith("%") }
            for ((id, label) in currentFrame) {
                val previous = previousFrame[id]
                // An identical second label may restart its upward motion without a blank frame.
                if (previous == null || label.first != previous.first || label.second > previous.second) {
                    labels += label.first
                }
            }
            previousFrame = currentFrame
        }

        val pickable = hasContentDescription("open the letter", substring = true)
        fun buyHint(target: String, expectedCharges: Int) {
            motionTag("hint").performClick()
            waitUntil("The selected cell can receive a hint", 5_000) {
                sampleFrame()
                pickable.matches(motionTag(target).fetchSemanticsNode())
            }
            if (expectedCharges == 2) {
                assertTrue("The first label must still be visible when the second hint is picked", previousFrame.isNotEmpty())
            }
            motionTag(target).performClick()
            waitUntil("The hint charge lands before the next display frame", 5_000) {
                runOnUiThread { mainClock.scheduler.runCurrent() }
                beats.count { it == Beat.Hint } == expectedCharges
            }
        }

        mainClock.autoAdvance = false
        try {
            buyHint(first, 1)
            repeat(5) { sampleFrame() }
            buyHint(second, 2)
            repeat(40) { sampleFrame() }
            assertEquals("Each hint charged in a separate frame must show its own price exactly once",
                listOf("−19%", "−19%"), labels)
        } finally {
            mainClock.autoAdvance = true
        }
    }

    @Test fun queuedHintLossRemainsVisibleAlongsideATraceGain() = queuedHpFeedback(mixed = true)

    @Test fun paidHintBarStillTransitionsWithAnimationsRemoved() = queuedHpFeedback(motionScale = 0f)

    private fun queuedHpFeedback(
        mixed: Boolean = false, motionScale: Float = 1f, event: HpInterruption? = null,
    ) = f101Window(motionScale = motionScale) { prefs ->
        val engine = requireNotNull(activity).assets.readEngine("en")
        val start = 1_800_000_000_000L
        val initial = BloomRun.start(engine, start, start)
        val clear = if (event == HpInterruption.CLEAR) {
            (0L..64L).firstNotNullOf { seed ->
                val board = BloomRun.start(engine, seed, start)
                board.stage.words.firstNotNullOfOrNull { last ->
                    val solved = board.stage.words - last
                    val empty = last.cells() - solved.flatMap { it.cells() }.toSet()
                    if (last.word.length < 4 || empty.size < 2) null else {
                        val before = solved.fold(board) { run, slot -> run.submit(engine, slot.word, start).first }
                        PickFixture(before, last, empty.first())
                    }
                }
            }
        } else null
        val price = BloomRules.hintCost(1)
        // At this HP an ordinary 250 ms drain tick after the hint ends the run.
        val run = clear?.run ?: if (event == HpInterruption.END) {
            initial.copy(hp = price + BloomRules.drainPerSecond(1, initial.tier) * .20)
        } else initial
        val time = AtomicLong(start)
        if (event != null) {
            val store = ProgressStore(prefs)
            runBlocking { store.saveBloom(BloomSave(run, Stamp(start, start, 1)), false, confirmed = null) }
        }
        val beats = java.util.concurrent.CopyOnWriteArrayList<Beat>()
        setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalFeedback provides { beat, _ -> beats.add(beat) }) {
                App(engine, prefs, { launchDate }, now = time::get, monotonic = time::get, bootCount = { 1 })
            }
        }
        f101Tap("mode:bloom")
        waitUntilAtLeastOneExists(hasTestTag("wheel"), 5_000, useUnmergedTree = true)
        assertTrue("Bloom must let the player queue paid hints", motionTagExists("hint"))

        val percent = NumberFormat.getPercentInstance(requireNotNull(activity).resources.configuration.locales[0])
        val single = "−${percent.format(price)}"
        if (event != null) {
            val target = clear?.cell?.let { "cell:${it.r}:${it.c}" }
                ?: f101Letters().entries.first { it.value.isEmpty() }.key
            visibleHpFeedback(event, target, clear?.slot?.word, time, beats, single)
            return@f101Window
        }

        fun fillWidth(): Int {
            val pixels = motionTag("hp").captureToImage().toPixelMap()
            val y = pixels.height / 2
            val ink = pixels[8, y]
            return (8 until pixels.width).first { pixels[it, y] != ink }
        }
        val full = fillWidth()
        val miss = run.stage.wheel.take(2)
        assertTrue("The queue fixture must leave HP and the board alone", run.submit(engine, miss, start).first == run)
        val gainWord = if (mixed) run.stage.words.first { slot ->
            run.stage.words.any { other -> other.cells().any { it !in slot.cells() } }
        } else null
        val skip = gainWord?.cells().orEmpty().map { "cell:${it.r}:${it.c}" }
        val hintCount = if (mixed) 1 else 2
        val gate = BloomSubmitShadow.Gate(miss)
        BloomSubmitShadow.gate = gate
        try {
            motionTrace(miss)
            waitUntil("The trace holds the Bloom queue", 5_000) { gate.entered.count == 0L }
            for (target in f101Letters().filterValues(String::isEmpty).keys.filterNot(skip::contains).take(hintCount)) {
                f101Tap("hint")
                f101Tap(target)
            }
            gainWord?.let { motionTrace(it.word) }
            mainClock.autoAdvance = false
            gate.release.countDown()
            waitUntil("Queued HP changes finish before the next display frame", 10_000) {
                runOnUiThread { mainClock.scheduler.runCurrent() }
                beats.count { it == Beat.Hint } == hintCount && (!mixed || Beat.Grid in beats)
            }
            val combined = "−${percent.format(2 * price)}"
            val hpLabels = onAllNodes(hasText("−", substring = true) or hasText("+", substring = true),
                useUnmergedTree = true)
            val widths = mutableListOf<Int>()
            val labels = mutableListOf<String>()
            var previousFrame = emptyMap<Int, Pair<String, Float>>()
            repeat(72) { frame ->
                mainClock.advanceTimeByFrame()
                if (frame < 8) widths += fillWidth()
                val currentFrame = hpLabels.fetchSemanticsNodes().filter { !it.boundsInWindow.isEmpty }.associate {
                    it.id to (f101Labels(it).single() to it.boundsInRoot.top)
                }.filterValues { it.first.endsWith("%") }
                for ((id, label) in currentFrame) {
                    val previous = previousFrame[id]
                    // A second identical label can restart its upward motion without a blank frame.
                    if (previous == null || label.first != previous.first || label.second > previous.second) {
                        labels += label.first
                    }
                }
                previousFrame = currentFrame
            }
            if (mixed) {
                val gain = "+${percent.format(1.0 - (run.hp - price))}"
                assertTrue("A queued charge and gain each need visible HP feedback ($single and $gain). Observed: $labels",
                    single in labels && gain in labels)
                return@f101Window
            }
            if (motionScale == 0f) {
                val settled = fillWidth()
                assertTrue("Paid hint HP must pass through intermediate widths, including with animations removed. Before=$full, frames=$widths, settled=$settled",
                    widths.any { it in (settled + 2)..(full - 2) })
                return@f101Window
            }
            assertTrue("Both queued charges must animate from the original HP width $full. First frames: $widths",
                widths.first() >= full - 3)
            assertTrue("Queued HP loss labels must show both charges as [$single, $single] or [$combined]. Observed: $labels",
                labels == listOf(single, single) || labels == listOf(combined))
        } finally {
            mainClock.autoAdvance = true
            gate.release.countDown()
            BloomSubmitShadow.gate = null
        }
    }

    private enum class HpInterruption { RESTART, MENU, CLEAR, END }

    @Test fun startOverPreservesVisibleHintFeedbackUntilTheFreshHud() = queuedHpFeedback(event = HpInterruption.RESTART)

    @Test fun openingTheMenuPreservesVisibleHintFeedback() = queuedHpFeedback(event = HpInterruption.MENU)

    @Test fun clearingTheStagePreservesVisibleHintFeedback() = queuedHpFeedback(event = HpInterruption.CLEAR)

    @Test fun endingTheRunPreservesVisibleHintFeedbackThroughTheBoardFade() = queuedHpFeedback(event = HpInterruption.END)

    private data class HpFrame(
        val ms: Long, val hud: Int, val hp: Float, val width: Int, val barWidth: Int, val labels: List<String>,
    )

    private fun ComposeUiTest.visibleHpFeedback(
        event: HpInterruption, target: String, clearWord: String?, time: AtomicLong, beats: List<Beat>, charge: String,
    ) {
        val labels = onAllNodes(hasText("−", substring = true) or hasText("+", substring = true), useUnmergedTree = true)
        fun frame(): HpFrame? {
            if (!motionTagExists("hp")) return null
            val bar = motionTag("hp")
            val node = bar.fetchSemanticsNode()
            val hp = node.config[SemanticsProperties.ProgressBarRangeInfo].current
            val pixels = bar.captureToImage().toPixelMap()
            val y = pixels.height / 2
            val ink = pixels[8, y]
            val width = (8 until pixels.width).firstOrNull { pixels[it, y] != ink }
                ?: if (hp < .03f) 0 else pixels.width
            return HpFrame(mainClock.currentTime, node.id, hp, width, pixels.width,
                labels.fetchSemanticsNodes().filter { !it.boundsInWindow.isEmpty }
                    .flatMap(::f101Labels).filter { it.endsWith("%") })
        }

        f101Tap("hint")
        mainClock.autoAdvance = false
        try {
            val before = checkNotNull(frame())
            motionTag(target).performClick()
            waitUntil("The hint is charged before advancing the display clock", 5_000) {
                runOnUiThread { mainClock.scheduler.runCurrent() }
                Beat.Hint in beats
            }
            val frames = mutableListOf<HpFrame>()
            fun sample() {
                mainClock.advanceTimeByFrame()
                frame()?.let(frames::add)
            }
            repeat(5) { sample() }
            val firstLabel = frames.first { charge in it.labels }.ms
            val beforeEvent = frames.last()
            assertTrue("The charge must be visible and flowing when $event begins. Before=$before, frames=$frames",
                charge in beforeEvent.labels && frames.first().width >= before.width - 3 &&
                    beforeEvent.width in (beforeEvent.hp * beforeEvent.barWidth + 2).toInt() until before.width)
            when (event) {
                HpInterruption.MENU, HpInterruption.RESTART -> {
                    motionTag("game-menu").performClick()
                    repeat(12) { sample() }
                    motionTag("menu-restart").assertIsDisplayed()
                    if (event == HpInterruption.RESTART) {
                        assertTrue("Start over must be tapped within the active charge label", charge in frames.last().labels)
                        motionTag("menu-restart").performClick()
                    }
                }
                HpInterruption.CLEAR -> motionTrace(checkNotNull(clearWord))
                HpInterruption.END -> time.addAndGet(250)
            }
            repeat(38) { sample() }
            val freshHud = frames.filter { it.hud != before.hud }
            when (event) {
                HpInterruption.MENU -> motionTag("menu-restart").assertIsDisplayed()
                HpInterruption.CLEAR -> {
                    motionTag("stage").assertTextEquals("Stage 2")
                    assertTrue("Stage clear must land inside the active HP label window",
                        frames.any { it.ms <= firstLabel + 400 && it.hp > beforeEvent.hp })
                }
                HpInterruption.END -> {
                    motionTag("bloom-result").assertExists()
                    assertTrue("The drain tick must end the run inside the active HP label window",
                        frames.any { it.ms <= firstLabel + 400 && it.hp == 0f })
                }
                HpInterruption.RESTART -> assertTrue("Start over must replace the charged HUD", freshHud.isNotEmpty())
            }
            val freshWithStaleLabel = freshHud.firstOrNull { it.labels.isNotEmpty() }
            // A fresh run starts at its own HP (CONCEPT: a run starts half full); the bar must carry no stale offset.
            val freshWithStaleBar = freshHud.firstOrNull { kotlin.math.abs(it.width - it.hp * it.barWidth) > 3 }
            val oldHud = frames.filter { it.hud == before.hud && it.ms in (beforeEvent.ms + 1)..(firstLabel + 400) }
            val cut = oldHud.firstOrNull { charge !in it.labels }
            val snap = (listOf(beforeEvent) + oldHud).zipWithNext().firstOrNull { (a, b) ->
                kotlin.math.abs(a.width - b.width) > before.barWidth * .12
            }
            val evidence = "$event: label cut=$cut, bar jump=$snap, fresh stale label=$freshWithStaleLabel, " +
                "fresh bar off its HP=$freshWithStaleBar"
            println(evidence)
            assertTrue("Keep the charge on consecutive HUD frames and start a replacement HUD at its own HP and clean. $evidence",
                cut == null && snap == null && freshWithStaleLabel == null && freshWithStaleBar == null)
        } finally {
            mainClock.autoAdvance = true
        }
    }

    @Test fun bloomHasReceivedTheTraceWhileTheFirstCellIsStillEmpty() = f101Window { prefs ->
        val engine = requireNotNull(activity).assets.readEngine("en")
        val start = 1_800_000_000_000L
        setContent { App(engine, prefs, { launchDate }, now = { start }, monotonic = { start }) }
        f101Tap("mode:bloom")
        waitUntilAtLeastOneExists(hasTestTag("wheel"), 5_000, useUnmergedTree = true)
        waitForIdle()

        val words = BloomRun.start(engine, start, start).stage.words
        val first = words.first { word -> word.cells().any { cell -> words.count { cell in it.cells() } == 1 } }
        val firstCell = first.cells().first()
        val tag = "cell:${firstCell.r}:${firstCell.c}"
        val letter = first.word.first().uppercase()
        val gate = BloomSubmitShadow.Gate(first.word)
        BloomSubmitShadow.gate = gate
        try {
            motionTrace(first.word)
            waitUntil("The wheel trace reached BloomRun.submit", 5_000) { gate.entered.count == 0L }
            val cell = motionTag(tag)
            println(assertThrows(AssertionError::class.java) { cell.assertTextEquals(letter) }.message)
            cell.assertTextEquals("")
            motionTag("definition").assertDoesNotExist()
            gate.release.countDown()
            waitUntilAtLeastOneExists(hasTestTag(tag) and hasText(letter), 5_000, useUnmergedTree = true)
            for ((at, expected) in first.cells().zip(first.word.uppercase().toList())) {
                motionTag("cell:${at.r}:${at.c}").assertTextEquals(expected.toString())
            }
            println("The original trace filled ${first.word} after the gate opened")
        } finally {
            gate.release.countDown()
            BloomSubmitShadow.gate = null
        }
    }

    @Test fun aPickRejectedAfterATraceFilledItsCellExitsPicking() = f101Window { prefs ->
        val engine = requireNotNull(activity).assets.readEngine("en")
        val start = 1_800_000_000_000L
        val beats = java.util.concurrent.CopyOnWriteArrayList<Beat>()
        setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalFeedback provides { beat, _ -> beats.add(beat) }) {
                App(engine, prefs, { launchDate }, now = { start }, monotonic = { start })
            }
        }
        f101Tap("mode:bloom")
        waitUntilAtLeastOneExists(hasTestTag("wheel"), 5_000, useUnmergedTree = true)
        assertTrue("Bloom needs a hint control to test a queued pick", motionTagExists("hint"))
        val run = BloomRun.start(engine, start, start)
        val word = run.stage.words.first { !run.submit(engine, it.word, start).second.cleared }
        val cell = word.cells().first()
        val target = "cell:${cell.r}:${cell.c}"
        val pickable = hasContentDescription("open the letter", substring = true)
        val gate = BloomSubmitShadow.Gate(word.word)
        BloomSubmitShadow.gate = gate
        try {
            motionTrace(word.word)
            waitUntil("The trace holds the queue", 5_000) { gate.entered.count == 0L }
            f101Tap("hint")
            f101Tap(target)
            f101Tap("hint")
            assertTrue("The player can reenter picking before the hint is processed",
                f101Cells().any { pickable.matches(it) })
            gate.release.countDown()
            waitUntil("The queued pick rejected the cell filled by the trace", 5_000) { Beat.Miss in beats }
            motionTag(target).assertTextEquals(word.word.first().uppercase())
            assertTrue("A rejected pick must exit picking at the time it is processed",
                f101Cells().none { pickable.matches(it) })
        } finally {
            gate.release.countDown()
            BloomSubmitShadow.gate = null
        }
    }

    private enum class PickOutcome(val opened: Boolean = false) {
        OPENED(true), COMPLETES_WORD(true), CLEARS_STAGE(true), FILLED_TARGET, STALE_STAGE, LOW_HP, ENDED
    }

    @Test
    @Config(shadows = [BloomPickMotionShadow::class])
    fun aRejectedPickShowsMotionAfterTheBoardHasSettled() {
        val failures = mutableListOf<Throwable>()
        for (outcome in PickOutcome.entries) for (scale in listOf(1f, 0f)) {
            val scenario = "$outcome motionScale=$scale"
            try {
                settledPick(outcome, scale)
                println("$scenario PASS")
            } catch (failure: Throwable) {
                if (failure !is AssertionError && failure !is Exception) throw failure
                failures += AssertionError("$scenario RED: ${failure.message}", failure)
            }
        }
        MultipleFailureException.assertEmpty(failures)
    }

    private data class PickFixture(val run: BloomRun, val slot: Placed, val cell: Cell)

    private fun pickFixture(engine: Engine, start: Long, outcome: PickOutcome): PickFixture {
        return checkNotNull((0L..64L).firstNotNullOfOrNull { seed ->
            val initial = BloomRun.start(engine, seed, start)
            val words = initial.stage.words
            val slot = words.lastOrNull { word ->
                word.cells().any { cell -> words.count { cell in it.cells() } == 1 }
            } ?: return@firstNotNullOfOrNull null
            val cell = slot.cells().first { at -> words.count { at in it.cells() } == 1 }
            val others = words - slot
            val lastHint = outcome == PickOutcome.CLEARS_STAGE || outcome == PickOutcome.STALE_STAGE
            val traces = when (outcome) {
                PickOutcome.COMPLETES_WORD -> listOfNotNull(others.firstOrNull())
                PickOutcome.CLEARS_STAGE, PickOutcome.STALE_STAGE -> others
                else -> emptyList()
            }
            var run = traces.fold(initial) { before, trace -> before.submit(engine, trace.word, start).first }
            if (run.stage != initial.stage || words.indexOf(slot) in run.solved ||
                (outcome == PickOutcome.COMPLETES_WORD && (traces.isEmpty() || words.size - run.solved.size < 2)) ||
                (outcome == PickOutcome.FILLED_TARGET && words.size < 2)) return@firstNotNullOfOrNull null
            if (outcome == PickOutcome.LOW_HP || outcome == PickOutcome.ENDED) {
                run = run.copy(hp = BloomRules.hintCost(run.stage.stage) + .00001)
            }
            if (outcome == PickOutcome.COMPLETES_WORD || lastHint) {
                val filled = run.solved.flatMap { words[it].cells() }.toSet()
                val setup = slot.cells() - filled - cell
                if (run.hp <= BloomRules.hintCost(run.stage.stage) * (setup.size + 1)) return@firstNotNullOfOrNull null
                run = setup.fold(run) { before, at -> before.hint(engine, at, start).first }
                val oneSlotLeft = words.size - run.solved.size == 1
                if (run.stage != initial.stage || oneSlotLeft != lastHint) return@firstNotNullOfOrNull null
            }
            PickFixture(run, slot, cell)
        }) { "A playable fixture for $outcome is required" }
    }

    private fun settledPick(outcome: PickOutcome, scale: Float) = f101Window(motionScale = scale) { prefs ->
        val engine = requireNotNull(activity).assets.readEngine("en")
        val start = 1_800_000_000_000L
        val (run, slot, cell) = pickFixture(engine, start, outcome)
        val store = ProgressStore(prefs)
        runBlocking { store.saveBloom(BloomSave(run, Stamp(start, start, 1)), false, confirmed = null) }
        val time = AtomicLong(start)
        val pickTime = start + when (outcome) {
            PickOutcome.STALE_STAGE -> 1L
            PickOutcome.LOW_HP -> 10L
            PickOutcome.ENDED -> run.msUntilEmpty() + 1
            else -> 0L
        }
        val beats = CopyOnWriteArrayList<Beat>()
        setContent {
            CompositionLocalProvider(LocalFeedback provides { beat, _ -> beats.add(beat) }) {
                App(engine, prefs, { launchDate }, now = time::get, monotonic = time::get, bootCount = { 1 })
            }
        }
        f101Tap("mode:bloom")
        waitUntilAtLeastOneExists(hasTestTag("wheel"), 5_000, useUnmergedTree = true)
        val pick = BloomSubmitShadow.Gate("")
        val preceding = when (outcome) {
            PickOutcome.FILLED_TARGET -> BloomSubmitShadow.Gate(slot.word)
            PickOutcome.STALE_STAGE -> BloomSubmitShadow.Gate("")
            else -> null
        }
        val target = motionTag("cell:${cell.r}:${cell.c}")
        try {
            if (outcome == PickOutcome.FILLED_TARGET) {
                BloomPickMotionShadow.trace = preceding
                motionTrace(slot.word)
            } else if (outcome == PickOutcome.STALE_STAGE) {
                BloomPickMotionShadow.pick = preceding
                f101Tap("hint")
                target.performClick()
            }
            if (preceding != null) {
                waitUntil("The preceding input holds the queue", 5_000) { preceding.entered.count == 0L }
            }
            BloomPickMotionShadow.pick = pick
            BloomPickMotionShadow.staleStamp = pickTime.takeIf { outcome == PickOutcome.STALE_STAGE }
            f101Tap("hint")
            target.assertTextEquals("")
            target.assert(hasContentDescription("open the letter", substring = true))
            target.performSemanticsAction(SemanticsActions.OnClick) { click ->
                time.set(pickTime)
                click()
            }
            preceding?.release?.countDown()
            waitUntil("The pick reached processing for $outcome", 5_000) { pick.entered.count == 0L }

            // Settle the tap, trace, and any preceding stage transition before releasing this pick.
            mainClock.advanceTimeBy(2_000)
            waitForIdle()
            if (outcome == PickOutcome.STALE_STAGE) {
                assertTrue(f101Labels(motionTag("stage").fetchSemanticsNode()).any { "2" in it })
            }
            mainClock.autoAdvance = false
            fun frame() = onRoot().captureToImage().toPixelMap().buffer.contentHashCode()
            val before = frame()
            mainClock.advanceTimeByFrame()
            assertEquals("The board must be settled before the pick replies", before, frame())

            beats.clear()
            pick.release.countDown()
            val expected = if (outcome.opened) Beat.Hint else Beat.Miss
            waitUntil("The pick replies for $outcome", 5_000) {
                runOnUiThread { mainClock.scheduler.runCurrent() }
                beats.isNotEmpty()
            }
            val frames = (1..40).map {
                mainClock.advanceTimeByFrame()
                frame()
            }
            // Require two distinct intermediate frames so a snap or single-frame flash fails.
            val motion = (frames.toSet() - before - frames.last()).size >= 2
            assertEquals("End for $outcome", if (outcome == PickOutcome.ENDED) 1 else 0, beats.count { it == Beat.End })
            val verdicts = beats.filter { it == Beat.Hint || it == Beat.Miss }
            val saved = runBlocking { store.bloom() }?.run
            when (outcome) {
                PickOutcome.OPENED -> {
                    target.assertTextContains(slot.word[slot.cells().indexOf(cell)].uppercase())
                    assertEquals(run.solved, saved?.solved)
                }
                PickOutcome.COMPLETES_WORD -> assertTrue("The hint completes the slot", saved?.found?.contains(slot.word) == true)
                PickOutcome.CLEARS_STAGE -> assertEquals(run.stage.stage + 1, saved?.stage?.stage)
                PickOutcome.FILLED_TARGET -> target.assertTextContains(slot.word[slot.cells().indexOf(cell)].uppercase())
                PickOutcome.STALE_STAGE -> assertEquals(run.stage.stage + 1, saved?.stage?.stage)
                PickOutcome.LOW_HP -> target.assertTextEquals("")
                PickOutcome.ENDED -> assertTrue("The result comes from expiry", saved?.ended != null)
            }
            assertTrue("Expected visible post-reply motion across frames and one $expected beat. " +
                "Motion=$motion, beats=$verdicts", motion && verdicts == listOf(expected))
        } finally {
            mainClock.autoAdvance = true
            preceding?.release?.countDown()
            pick.release.countDown()
            BloomPickMotionShadow.trace = null
            BloomPickMotionShadow.pick = null
            BloomPickMotionShadow.staleStamp = null
        }
    }
}

@Implements(BloomRun::class, isInAndroidSdk = false)
class BloomPickMotionShadow {
    @RealObject private lateinit var run: BloomRun

    @Implementation
    protected fun submit(engine: Engine, word: String, now: Long): Pair<BloomRun, BloomEvent> {
        trace?.takeIf { it.word.equals(word, ignoreCase = true) }?.hold()
        return Shadow.directlyOn(run, BloomRun::class.java, "submit", ClassParameter.from(Engine::class.java, engine),
            ClassParameter.from(String::class.java, word), ClassParameter.from(Long::class.javaPrimitiveType!!, now))
    }

    @Implementation
    protected fun hint(engine: Engine, cell: Cell, now: Long): Pair<BloomRun, BloomEvent> {
        pick?.hold()
        return Shadow.directlyOn(run, BloomRun::class.java, "hint", ClassParameter.from(Engine::class.java, engine),
            ClassParameter.from(Cell::class.java, cell), ClassParameter.from(Long::class.javaPrimitiveType!!, now))
    }

    @Implementation
    protected fun advance(now: Long): BloomRun {
        // A stale pick advances the new stage without calling hint().
        if (now == staleStamp && run.stage.stage > 1 && Looper.myLooper() != Looper.getMainLooper()) pick?.hold()
        return Shadow.directlyOn(run, BloomRun::class.java, "advance", ClassParameter.from(Long::class.javaPrimitiveType!!, now))
    }

    private fun BloomSubmitShadow.Gate.hold() {
        entered.countDown()
        check(release.await(15, TimeUnit.SECONDS)) { "Test did not release the Bloom input" }
    }

    companion object {
        @Volatile var trace: BloomSubmitShadow.Gate? = null
        @Volatile var pick: BloomSubmitShadow.Gate? = null
        @Volatile var staleStamp: Long? = null
    }
}
