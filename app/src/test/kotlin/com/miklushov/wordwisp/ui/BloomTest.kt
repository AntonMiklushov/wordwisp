package com.miklushov.wordwisp.ui

import com.miklushov.wordwisp.engine.Tier
import android.content.Context
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.R
import com.miklushov.wordwisp.engine.BloomRules
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Cell
import com.miklushov.wordwisp.engine.CustomResult
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.ShareCode
import com.miklushov.wordwisp.engine.Trace
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

internal fun BloomRun.msUntilEmpty() = ceil(hp / BloomRules.drainPerSecond(stage.stage, tier) * 1_000).toLong()

private val bloomLaunchDate = LocalDate.of(2026, 11, 30)
private fun LocalDate.noonMillis() = atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
class BloomTest {
    @Test fun tracesScoreAndGrowThenResumeDrainWithoutRefundAndExpire() = withApp { session ->
        val dailyStats = completeDailyAndReadStats(session.engine)
        val start = session.clock.now
        var expected = BloomRun.start(session.engine, start, start)
        click("mode:bloom")
        assertRun(expected)

        moveClock(session.clock, start + 12_000)
        expected = expected.advance(session.clock.now)
        assertRun(expected)
        val words = expected.stage.words.map { it.word }
        val (first, event) = expected.submit(session.engine, words.first(), session.clock.now)
        assertTrue("The first grid word must score and restore HP", event.trace is Trace.Grid &&
            first.score > expected.score && first.hp > expected.hp)
        drag(words.first(), expected.stage.wheel.length)
        assertRun(first)

        session.restart(session.clock.now + 2_000)
        resumeBloom()
        expected = first.advance(session.clock.now)
        assertRun(expected)
        val originalStage = expected.stage.stage
        for (word in words.drop(1)) {
            drag(word, expected.stage.wheel.length)
            expected = expected.submit(session.engine, word, session.clock.now).first
            assertRun(expected)
        }
        assertTrue("The fixture clears its first stage", expected.stage.stage > originalStage)

        session.restart(session.clock.now + 8_000)
        resumeBloom()
        expected = expected.advance(session.clock.now)
        assertRun(expected)
        session.restart(session.clock.now - 3_000)
        resumeBloom()
        assertRun(expected, allowLowerHp = true)

        session.restart(expected.at + expected.msUntilEmpty() + 1_000)
        resumeBloom()
        await("bloom-result")
        assertTrue(number(expected.score).containsMatchIn(text("score")))
        home()
        assertEquals(dailyStats, readStats())
    }

    @Test
    @Config(qualifiers = "en-rUS-w450dp-h1400dp-port-notnight-mdpi")
    fun topTenIsDatedBestFirstAndSurvivesFreshComposition() = withApp { session ->
        val scores = linkedMapOf<LocalDate, Int>()
        val dates = (0L..11L).map { bloomLaunchDate.plusDays(it) }
        for ((i, date) in dates.withIndex()) {
            if (i == 11) session.restart(date.noonMillis(), date)
            runOnIdle { session.clock.date = date; session.clock.now = date.noonMillis() }
            click("mode:bloom")
            await("wheel")
            await("score")
            assertEquals("New run score", "0", text("score"))
            var run = BloomRun.start(session.engine, date.noonMillis(), date.noonMillis())
            val scored = i == 1 || i == 4
            if (scored) {
                val words = run.stage.words.map { it.word }.let { if (i == 1) it else it.take(1) }
                for (word in words) {
                    drag(word, run.stage.wheel.length)
                    run = run.submit(session.engine, word, session.clock.now).first
                    assertRun(run)
                }
            }
            scores[date] = run.score
            moveClock(session.clock, run.at + run.msUntilEmpty() + 1_000)
            await("bloom-result")
            if (scored) assertResult(run.advance(session.clock.now), best = scores.values.max())
            if (i >= 10) {
                assertEquals("The fixtures give two distinct positive scores and zero", 3, scores.values.toSet().size)
                assertTopTen(scores)
            }
            home()
        }
    }

    @Test fun customImportOpensPlayableGridAndResultShowsCodeWithoutChangingDailyStats() = withApp { session ->
        val dailyStats = completeDailyAndReadStats(session.engine)
        val shape = (0..4).flatMap { listOf(Cell(2, it), Cell(it, 2)) }.toSet()
        val code = ShareCode.encode(shape, 1)
        val filled = session.engine.custom(shape, 1) as CustomResult.Filled
        click(f101Route("mode:custom"))
        tag("ecell:6:8").assertIsDisplayed()
        tag("code-input").performTextReplacement(code)
        click("import")
        awaitBoard()
        val level = filled.level
        assertBoard(level.words, level.wheel, level.reveal.toSet())
        solve(level)
        val app = RuntimeEnvironment.getApplication()
        assertEquals(app.getString(R.string.share_code), text("share-code"))
        click("share-code")
        val chooser = requireNotNull(shadowOf(app).nextStartedActivity)
        @Suppress("DEPRECATION")
        val send = requireNotNull(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
        assertEquals(Intent.ACTION_SEND, send.action)
        val payload = send.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        assertTrue("Shared payload must contain the imported code $code: $payload", code in payload)
        home()
        assertEquals(dailyStats, readStats())
    }

    @Test fun bloomHintOpensOnlyTheTappedEmptyCell() = withApp { _ ->
        openBloomForHints()
        val before = f101Letters()
        click("hint")
        assertEquals("Entering Bloom hint picking must leave the grid unchanged", before, f101Letters())
        val target = before.entries.first { it.value.isEmpty() }.key
        tag(target).performTouchInput { click() }
        waitUntil("Bloom hint opens the tapped cell", 10_000) { f101Letters()[target]?.isNotEmpty() == true }
        assertEquals("A Bloom hint must open only the tapped cell", setOf(target),
            f101Letters().filter { (key, letter) -> before[key] != letter }.keys)
    }

    // Owner, 2026-12-23: at stage 3 no cell took a hint. The board kept the tap handlers of the stage it was first drawn with.
    @Test fun laterStagesTakeHintsAndDefinitions() = withApp { session ->
        val start = session.clock.now
        var run = BloomRun.start(session.engine, start, start)
        openBloomForHints()
        repeat(2) {
            val stage = run.stage.stage
            for (word in run.stage.words.map { it.word }) if (run.stage.stage == stage) {
                drag(word, run.stage.wheel.length)
                run = run.submit(session.engine, word, session.clock.now).first
                waitForIdle()
            }
            assertEquals("The fixture clears stage $stage", stage + 1, run.stage.stage)
            waitUntil("Stage ${stage + 1} is on screen", 10_000) { number(stage + 1).containsMatchIn(text("stage")) }
            mainClock.advanceTimeBy(2_000)
            waitForIdle()
            val before = f101Letters()
            click("hint")
            waitForIdle()
            assertTrue("The hint control offers the cells of stage ${stage + 1}", f101Cells().any { hasClickAction().matches(it) && it.text().isEmpty() })
            val target = before.entries.first { it.value.isEmpty() }.key
            tag(target).performTouchInput { click() }
            waitUntil("A hint opens the tapped cell of stage ${stage + 1}", 10_000) { f101Letters()[target]?.isNotEmpty() == true }
            val (_, r, c) = target.split(":")
            run = run.hint(session.engine, Cell(r.toInt(), c.toInt()), session.clock.now).first

            val solved = run.solved.map { run.stage.words[it] }
            val at = solved.first().cells().first()
            tag(at.tagName()).performTouchInput { click() }
            await("definition")
            assertTrue("The card explains a word of stage ${stage + 1}",
                solved.any { at in it.cells() && text("definition").contains(it.word, ignoreCase = true) })
            click("definition")
            waitUntil("The card closes", 10_000) { !exists("definition") }
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theFlowLineStaysInsideTheRoundHpBar() = withApp { session ->
        val start = session.clock.now
        val stage = BloomRun.start(session.engine, start, start).stage
        openBloomForHints()
        drag(stage.words.first().word, stage.wheel.length)
        mainClock.advanceTimeBy(2_000)
        waitForIdle()
        val bar = tag("hp").captureToImage().toPixelMap()
        assertEquals("The lower left corner is as round as the upper one", bar[0, 0], bar[0, bar.height - 1])
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun bloomHintChargesHpAndAnimatesTheVisibleBarDown() = withApp { _ ->
        openBloomForHints()
        click("hint")
        val target = f101Letters().entries.first { it.value.isEmpty() }.key
        val before = hp()
        val targetHp = before - 0.75 / 4
        val full = hpFillWidth()
        val frames = mutableListOf<Int>()
        mainClock.autoAdvance = false
        try {
            tag(target).performTouchInput { click() }
            waitUntil("Bloom hint must charge the stage-one cost", 10_000) {
                mainClock.advanceTimeByFrame()
                frames += hpFillWidth()
                abs(hp() - targetHp) < .001
            }
            repeat(60) {
                mainClock.advanceTimeByFrame()
                frames += hpFillWidth()
            }
        } finally {
            mainClock.autoAdvance = true
        }
        val lower = frames.last()
        assertEquals("The visible bar must settle at the paid HP", full * targetHp / before,
            lower.toDouble(), 3.0)
        assertTrue("Bloom hint HP must pass through intermediate widths: $frames",
            frames.distinct().count { it in (lower + 2)..(full - 2) } >= 2)
        assertTrue("Bloom hint HP must not jump straight to the lower value: $frames",
            frames.first { it < full - 2 } > lower + 2)
    }

    @Test fun bloomHintShowsItsHpLossLabel() = withApp { _ ->
        openBloomForHints()
        click("hint")
        val target = f101Letters().entries.first { it.value.isEmpty() }.key
        mainClock.autoAdvance = false
        try {
            tag(target).performTouchInput { click() }
            waitUntil("The paid stage-one hint shows a −19% HP loss", 10_000) {
                mainClock.advanceTimeByFrame()
                onAllNodes(hasText("−19%"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            mainClock.advanceTimeByFrame()
            onNodeWithText("−19%", useUnmergedTree = true).assertIsDisplayed()
        } finally {
            mainClock.autoAdvance = true
        }
    }

    @Test fun bloomHintPlaysTheHintBeat() = withApp { session ->
        openBloomForHints()
        f101RevealHint()
        waitUntil("Paying for a Bloom hint must emit Beat.Hint", 10_000) {
            runOnUiThread { mainClock.scheduler.runCurrent() }
            Beat.Hint in session.beats
        }
    }

    @Test fun lowBloomHpCancelsPickingAndDisablesTheHintControl() = withApp { session ->
        openBloomForHints()
        val before = f101Letters()
        click("hint")
        assertTrue("Affordable Bloom hint must make an empty cell actionable", f101Cells().any { hasClickAction().matches(it) })
        val beforeDrain = session.beats.size
        moveClock(session.clock, session.clock.now + 93_750)
        waitUntil("Bloom drains to the stage-one hint cost", 10_000) { hp() <= .1875 }
        tag("hint").assertIsNotEnabled()
        tag("hint").performTouchInput { click() }
        tag(before.keys.first()).performTouchInput { click() }
        assertEquals("A disabled Bloom hint must spend no HP and reveal no letter", before, f101Letters())
        assertEquals(.1875, hp(), .0001)
        assertTrue("Low HP must cancel picking", f101Cells().none { hasClickAction().matches(it) })
        assertEquals("Crossing 20% cancels picking silently and warns once", listOf(Beat.Warn), session.beats.drop(beforeDrain))
    }

    @Test fun expiryDoesNotWarnOnFadingBoard() = withApp { session ->
        openBloomForHints()
        val before = session.beats.size
        moveClock(session.clock, session.clock.now + 151_000)
        await("bloom-result")
        waitForIdle()
        val beats = session.beats.drop(before)
        assertTrue("Expected expiry: $beats", Beat.End in beats)
        assertFalse("Warning after expiry: $beats", Beat.Warn in beats.dropWhile { it != Beat.End })
    }

    @Test fun rapidCrossingsKeepAllThreeWarningsSpacedBeforeEnd() = withApp { session ->
        openBloomForHints()
        val start = session.clock.now
        val before = session.beats.size
        mainClock.autoAdvance = false
        try {
            // Jump through 20% and 10%, then cross 5% before the second warning.
            session.clock.now = start + 121_000
            mainClock.advanceTimeBy(80)
            assertEquals("First band only", listOf(Beat.Warn), session.beats.drop(before))
            session.clock.now = start + 136_000
            mainClock.advanceTimeBy(80)
            assertTrue("Still alive below 5%", hp() in 0.001..0.05)
            mainClock.advanceTimeBy(800)
            assertEquals("One per crossed band", List(3) { Beat.Warn }, session.beats.drop(before))
            assertTrue("Warnings must be spaced: ${session.warnings}", session.warnings.zipWithNext().all { (a, b) -> b > a })
        } finally { mainClock.autoAdvance = true }
        moveClock(session.clock, start + 151_000)
        await("bloom-result")
        waitForIdle()
        assertEquals("No replay at expiry", List(3) { Beat.Warn } + Beat.End,
            session.beats.drop(before).filter { it == Beat.Warn || it == Beat.End })
    }

    @Test fun lowBandsWarnOnceEachWithoutRepeatingWithinABand() = withApp { session ->
        openBloomForHints()
        val start = session.clock.now
        val beforeDrain = session.beats.size
        for (seconds in listOf(91, 92, 121, 122, 136, 137)) {
            moveClock(session.clock, start + seconds * 1000L)
            waitUntil("HP after $seconds seconds", 10_000) { abs(hp() - (.5 - seconds / 300.0)) < .001 }
            waitForIdle()
        }
        assertEquals("20%, 10%, 5%", List(3) { Beat.Warn }, session.beats.drop(beforeDrain))
    }

    private fun ComposeUiTest.openBloomForHints() {
        click("mode:bloom")
        awaitBoard()
        waitForIdle()
        assertTrue("Bloom must expose the shared question-mark control", exists("hint"))
    }

    private fun ComposeUiTest.hpFillWidth(): Int {
        val image = tag("hp").captureToImage().toPixelMap()
        val y = image.height / 2
        val ink = image[8, y]
        return (8 until image.width).first { image[it, y] != ink }
    }

    private class Clock(start: Long, @Volatile var date: LocalDate) {
        private val time = mutableStateOf(start)
        var now: Long
            get() = time.value
            set(value) { time.value = value }
    }
    private class Session(
        val engine: Engine, val clock: Clock, val beats: List<Beat>, val warnings: List<Long>,
        val remount: (Long, LocalDate) -> Unit,
    ) {
        fun restart(now: Long, date: LocalDate = clock.date) = remount(now, date)
    }

    private fun withApp(test: AndroidComposeUiTest<ComponentActivity>.(Session) -> Unit) {
        runAndroidComposeUiTest<ComponentActivity> {
            val host = requireNotNull(activity)
            runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
            val prefs = host.getSharedPreferences("bloom-oracle", Context.MODE_PRIVATE)
            check(prefs.edit().clear().putString(LANGUAGE_KEY, "en").commit())
            fun asset(name: String) = host.assets.open("$name.bin").use { it.readBytes() }
            val engine = Engine(asset("lexicon"), asset("certified"))
            val mounted = mutableStateOf(true)
            val clock = Clock(bloomLaunchDate.noonMillis(), bloomLaunchDate)
            val beats = java.util.concurrent.CopyOnWriteArrayList<Beat>()
            val warnings = mutableListOf<Long>()
            val record: (Beat, Int) -> Unit = { beat, _ ->
                if (beat == Beat.Warn) warnings.add(mainClock.currentTime)
                beats.add(beat)
            }
            setContent {
                CompositionLocalProvider(LocalFeedback provides record) {
                    if (mounted.value) App(engine = engine, prefs = prefs, today = { clock.date }, now = { clock.now })
                }
            }
            test(Session(engine, clock, beats, warnings) { next, date ->
                runOnIdle { mounted.value = false }
                waitForIdle()
                runOnIdle { clock.now = next; clock.date = date; mounted.value = true }
                waitForIdle()
            })
        }
    }

    private fun ComposeUiTest.click(name: String) = tag(name).performClick()
    private fun ComposeUiTest.awaitBoard() { await("grid"); await("wheel") }
    private fun ComposeUiTest.exists(name: String) =
        onAllNodes(hasTestTag(name), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.moveClock(clock: Clock, next: Long) {
        runOnIdle { clock.now = next }
        mainClock.advanceTimeBy(1_000)
    }

    private fun ComposeUiTest.resumeBloom() {
        waitUntil(timeoutMillis = 10_000) { exists("mode:bloom") || exists("hp") || exists("bloom-result") }
        if (exists("mode:bloom")) click("mode:bloom")
    }

    private fun AndroidComposeUiTest<ComponentActivity>.home() {
        val dispatcher = requireNotNull(activity).onBackPressedDispatcher
        runOnUiThread { dispatcher.onBackPressed() }
        await("mode:bloom")
    }

    private fun SemanticsNode.text(): String = (config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
        children.map { it.text() }).filter { it.isNotBlank() }.joinToString(" ")
    private fun ComposeUiTest.text(name: String) = tag(name).fetchSemanticsNode().text()
    private fun Cell.tagName() = "cell:$r:$c"

    private fun ComposeUiTest.taggedTexts(prefix: String): Map<String, String> {
        val matcher = SemanticsMatcher("tag prefix $prefix") {
            it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true
        }
        return onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().associate {
            it.config[SemanticsProperties.TestTag] to it.text()
        }
    }

    private fun ComposeUiTest.assertBoard(words: List<Placed>, wheel: String, shown: Set<Cell>) {
        val letters = taggedTexts("letter:")
        assertEquals(wheel.indices.map { "letter:$it" }.toSet(), letters.keys)
        assertEquals(wheel.uppercase().map(Char::toString).sorted(), letters.values.sorted())
        val cells = words.flatMap { word -> word.cells().zip(word.word.map { it.uppercase() }) }.toMap()
        assertEquals(cells.entries.associate { (cell, letter) -> cell.tagName() to if (cell in shown) letter else "" },
            taggedTexts("cell:"))
    }

    private fun ComposeUiTest.drag(word: String, wheelSize: Int) {
        val wheel = tag("wheel")
        val origin = wheel.fetchSemanticsNode().boundsInRoot.topLeft
        val slots = (0 until wheelSize).toMutableList()
        val centres = word.uppercase().map { letter ->
            val index = slots.first { text("letter:$it") == letter.toString() }
            slots.remove(index)
            tag("letter:$index").fetchSemanticsNode().boundsInRoot.center - origin
        }
        wheel.performTouchInput {
            down(centres.first())
            // Pass through the centre to avoid selecting an intervening slot.
            for ((from, to) in centres.zipWithNext()) {
                for (i in 1..4) moveTo(lerp(from, center, i / 4f))
                for (i in 1..4) moveTo(lerp(center, to, i / 4f))
            }
            up()
        }
    }

    private fun ComposeUiTest.solve(level: Level) {
        for (word in level.words) {
            val cells = taggedTexts("cell:")
            if (cells.isEmpty()) break
            if (word.cells().any { cells.getValue(it.tagName()).isEmpty() }) drag(word.word, level.wheel.length)
        }
        await("result")
    }

    private fun AndroidComposeUiTest<ComponentActivity>.completeDailyAndReadStats(engine: Engine): List<String> {
        click("daily")
        awaitBoard()
        solve(engine.daily(Tier.MEDIUM, 0))
        home()
        val stats = readStats()
        tag("stats-tile:streak").assertDoesNotExist()
        home()
        return stats
    }

    private fun ComposeUiTest.readStats(): List<String> {
        click("stats")
        await("stats-screen")
        val tiles = taggedTexts("stats-tile:").toSortedMap().values
        return tiles + tag("stats-chart:time").fetchSemanticsNode().config[SemanticsProperties.ContentDescription]
    }

    private fun ComposeUiTest.hp(): Double {
        val info = tag("hp").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(0f..1f, info.range)
        assertTrue("HP exceeded its semantic range", info.current in info.range)
        return info.current.toDouble()
    }

    private fun ComposeUiTest.assertRun(expected: BloomRun, allowLowerHp: Boolean = false) {
        assertTrue("Expected an active fixture", expected.ended == null)
        awaitBoard()
        await("hp")
        await("score")
        await("stage")
        val hpDescription = if (allowLowerHp) "HP at most ${expected.hp}" else "HP ${expected.hp}"
        waitUntil("$hpDescription, score ${expected.score}, stage ${expected.stage.stage}", timeoutMillis = 10_000) {
            val delta = hp() - expected.hp
            (if (allowLowerHp) delta < .001 else abs(delta) < .001) && text("score") == expected.score.toString() &&
                number(expected.stage.stage).containsMatchIn(text("stage"))
        }
        val shown = expected.solved.flatMap { expected.stage.words[it].cells() }.toSet()
        assertBoard(expected.stage.words, expected.stage.wheel, shown)
    }

    private fun number(value: Int) = Regex("(?<!\\d)$value(?!\\d)")

    private fun assertMetric(text: String, label: String, value: Int) {
        val metric = Regex("(?i)\\b(?:$label)\\s*[:=#·]?\\s*${number(value).pattern}\\b|" +
            "${number(value).pattern}\\s+(?:$label)\\b")
        assertTrue("Missing $label $value in '$text'", metric.containsMatchIn(text))
    }

    private fun ComposeUiTest.assertResult(run: BloomRun, best: Int) {
        val ended = checkNotNull(run.ended)
        await("bloom-result")
        tag("bloom-result").assertIsDisplayed()
        assertTrue(number(run.score).containsMatchIn(text("score")))
        assertTrue(number(best).containsMatchIn(text("best")))
        val summary = text("bloom-result")
        assertMetric(summary, "stage", run.stage.stage)
        assertMetric(summary, "words", run.words)
        assertTrue("Missing longest word '${run.longest}' in '$summary'", summary.contains(run.longest, ignoreCase = true))
        val flow = Regex("(?i)\\bbest flow\\s*[:=·]?\\s*(?:[×x]\\s*)?(\\d+(?:\\.\\d+)?)\\s*(%?)")
            .find(summary) ?: error("Missing best flow in '$summary'")
        val shownFlow = flow.groupValues[1].toDouble()
        assertTrue("Incorrect best flow in '$summary'", if (flow.groupValues[2] == "%") {
            abs(shownFlow / 100 - run.bestFlow) <= .01
        } else listOf(run.bestFlow, 1 + run.bestFlow, 100 * run.bestFlow).any { abs(shownFlow - it) <= .01 })
        val duration = (ended - run.startedAt) / 1_000.0
        val times = setOf(duration.toLong(), duration.roundToLong())
        assertTrue("Missing run time in '$summary'", times.any { seconds ->
            val clock = "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
            Regex("(?<!\\d)0?$clock(?!\\d)|(?<!\\d)$seconds\\s*(?:s|sec|seconds)\\b", RegexOption.IGNORE_CASE)
                .containsMatchIn(summary)
        })
        val share = tag("share").fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        assertTrue("Share needs 'Wordwisp Bloom' and score ${run.score}: $share", share.any {
            "Wordwisp Bloom" in it && number(run.score).containsMatchIn(it)
        })
    }

    private fun ComposeUiTest.assertTopTen(scores: Map<LocalDate, Int>) {
        val seen = mutableSetOf<LocalDate>()
        for ((i, points) in scores.values.sortedDescending().take(10).withIndex()) {
            val row = text("bloom-top:$i")
            val match = scores.keys.firstNotNullOfOrNull { date ->
                val formats = listOf("uuuu-MM-dd", "M/d/uuuu", "M/d/uu", "MMM d, uuuu", "MMMM d, uuuu", "MMM d", "d MMM")
                formats.map { date.format(DateTimeFormatter.ofPattern(it, Locale.US)) }.firstOrNull {
                    Regex("(?<!\\w)${Regex.escape(it)}(?!\\w)", RegexOption.IGNORE_CASE).containsMatchIn(row)
                }?.let { date to it }
            } ?: error("Leaderboard row $i is missing a played date: $row")
            assertTrue("Duplicate leaderboard date ${match.first}", seen.add(match.first))
            assertEquals("Leaderboard order or score date changed at row $i", points, scores.getValue(match.first))
            assertTrue("Leaderboard row $i should show $points: $row", number(points).containsMatchIn(row.replace(match.second, "", ignoreCase = true)))
        }
        tag("bloom-top:10").assertDoesNotExist()
    }
}
