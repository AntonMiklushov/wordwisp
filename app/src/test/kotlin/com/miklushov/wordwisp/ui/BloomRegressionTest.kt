package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.engine.BloomEvent
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers.ClassParameter

private val runDay = LocalDate.of(2026, 11, 30)
private fun LocalDate.millis(hour: Int, minute: Int, second: Int = 0) =
    atTime(hour, minute, second).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
class BloomRegressionTest {
    @Test fun rollbackWhileClosedCannotPauseDrainWithinTheSameBoot() = withBloom { session ->
        val start = session.clock.wall
        val run = BloomRun.start(session.engine, start, start)
        openBloom()
        moveClock(session.clock, elapsed = 25_000)
        val saved = run.advance(session.clock.wall)
        assertHp(saved.hp)

        session.restart(wall = session.clock.wall - 3_600_000,
            monotonic = session.clock.monotonic + saved.msUntilEmpty() + 1_000)
        openBloomEntry()
        waitUntil("Bloom expires after its remaining lifetime elapses despite a wall-clock rollback", 4_000) {
            exists("bloom-result")
        }
        tag("bloom-result").assertIsDisplayed()
    }

    @Test fun aRebootUsesPositiveWallElapsedAndClampsNegativeWallElapsed() = withBloom { session ->
        val start = session.clock.wall
        val run = BloomRun.start(session.engine, start, start)
        openBloom()
        moveClock(session.clock, elapsed = 25_000)
        assertHp(run.advance(session.clock.wall).hp)

        session.restart(wall = session.clock.wall + 8_000, monotonic = 10_000)
        openBloom()
        val afterReboot = run.advance(session.clock.wall)
        assertHp(afterReboot.hp)

        session.restart(wall = session.clock.wall - 3_600_000, monotonic = 1_000)
        openBloom()
        assertHp(afterReboot.hp)
    }

    @Test fun savedSolvedIndexOutsideTheStageOpensAUsableRun() = corruptAndReopen { payload ->
        // Field 8 of the original Bloom save is the list of solved word indices.
        JSONArray(payload).put(8, JSONArray().put(999)).toString()
    }

    @Test fun truncatedBloomSaveOpensAUsableRun() = corruptAndReopen { payload ->
        payload.take(payload.length / 2)
    }

    @Test fun bonusWordsRemainListedAndCountedAfterStageClearAndRemount() = withBloom { session ->
        val start = session.clock.wall
        var run = BloomRun.start(session.engine, start, start)
        val stage = run.stage
        val level = Level(Tier.EXPERT, stage.wheel, stage.wheel, stage.words, emptyList(), emptyList(), 0.0, stage.stage, stage.ops)
        val bonus = spellings(stage.wheel).first { session.engine.classify(level, it, emptySet()) == Trace.Bonus }
        openBloom()
        drag(bonus, stage.wheel.length)
        run = run.submit(session.engine, bonus, start).first
        assertScore(run.score)
        val present = Bonus(listed = true, counted = true)
        assertEquals("Before stage clear", present, readBonus(bonus))

        for (word in stage.words) {
            drag(word.word, stage.wheel.length)
            run = run.submit(session.engine, word.word, start).first
            assertScore(run.score)
        }
        assertTrue(run.stage.stage > stage.stage)
        awaitStage(run.stage.stage)
        val afterClear = readBonus(bonus)
        session.restart()
        openBloom()
        awaitStage(run.stage.stage)
        assertScore(run.score)
        val afterRemount = readBonus(bonus)
        assertEquals("Bonus '$bonus' after stage clear and remount", listOf(present, present), listOf(afterClear, afterRemount))
    }

    @Test
    @Config(shadows = [BloomSubmitShadow::class], instrumentedPackages = ["com.miklushov.wordwisp.engine"])
    fun aSecondTraceReleasedDuringSubmissionStillScores() = withBloom { session ->
        val start = session.clock.wall
        val run = BloomRun.start(session.engine, start, start)
        val (first, second) = run.stage.words.take(2).map { it.word }
        val (one, firstEvent) = run.submit(session.engine, first, start)
        val (both, secondEvent) = one.submit(session.engine, second, start)
        assertTrue(firstEvent.points > 0 && secondEvent.points > 0)
        openBloom()
        val gate = BloomSubmitShadow.Gate(first)
        BloomSubmitShadow.gate = gate
        try {
            drag(first, run.stage.wheel.length)
            waitUntil("The first trace entered BloomRun.submit", 5_000) { gate.entered.count == 0L }
            drag(second, run.stage.wheel.length)
            assertFalse("The first submission completed before the second was released", gate.finished)
            gate.release.countDown()
            assertScore(both.score)
        } finally {
            gate.release.countDown()
            BloomSubmitShadow.gate = null
        }
    }

    @Test fun leaderboardUsesTheDateOfDeathWhileTheAppWasClosed() = withBloom(runDay.millis(23, 55)) { session ->
        val start = session.clock.wall
        val run = BloomRun.start(session.engine, start, start)
        openBloom()
        val morning = runDay.plusDays(1).millis(8, 0)
        val death = checkNotNull(run.advance(morning).ended)
        val deathDate = Instant.ofEpochMilli(death).atZone(ZoneId.systemDefault()).toLocalDate()
        assertEquals(runDay, deathDate)
        session.restart(wall = morning, monotonic = session.clock.monotonic + morning - start)
        openBloomEntry()
        await("bloom-result")
        val row = text("bloom-top:0")
        assertTrue("Leaderboard should show death date $deathDate, displayed '$row'", deathDate.toString() in row)
    }

    private fun corruptAndReopen(tamper: (String) -> String) = withBloom { session ->
        openBloom()
        waitUntil("Bloom saved the run", 5_000) { session.prefs.contains("bloom-run") }
        val payload = checkNotNull(session.prefs.getString("bloom-run", null))
        session.restart { check(session.prefs.edit().putString("bloom-run", tamper(payload)).commit()) }
        openBloom()
        tag("grid").assertIsDisplayed()
        tag("wheel").assertIsDisplayed()
        assertTrue(hp() > 0)
    }

    private class Clock(@Volatile var wall: Long, @Volatile var monotonic: Long) {
        fun today(): LocalDate = Instant.ofEpochMilli(wall).atZone(ZoneId.systemDefault()).toLocalDate()
    }

    private class Session(val engine: Engine, val prefs: SharedPreferences, val clock: Clock,
                          val remount: (Long, Long, () -> Unit) -> Unit) {
        fun restart(wall: Long = clock.wall, monotonic: Long = clock.monotonic, whileClosed: () -> Unit = {}) =
            remount(wall, monotonic, whileClosed)
    }

    private fun withBloom(wallStart: Long = runDay.millis(12, 0), test: ComposeUiTest.(Session) -> Unit) {
        runAndroidComposeUiTest<ComponentActivity> {
            val host = requireNotNull(activity)
            runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
            val prefs = host.getSharedPreferences("bloom-regression", Context.MODE_PRIVATE)
            // Real devices (API 24+) always report BOOT_COUNT; Robolectric leaves it unset.
            android.provider.Settings.Global.putInt(host.contentResolver, android.provider.Settings.Global.BOOT_COUNT, 1)
            check(prefs.edit().clear().putString(LANGUAGE_KEY, "en").commit())
            fun asset(name: String) = host.assets.open("$name.bin").use { it.readBytes() }
            val engine = Engine(asset("lexicon"), asset("certified"))
            val mounted = mutableStateOf(true)
            val clock = Clock(wallStart, 100_000)
            setContent {
                if (mounted.value) App(engine = engine, prefs = prefs, today = clock::today,
                    now = { clock.wall }, monotonic = { clock.monotonic })
            }
            test(Session(engine, prefs, clock) { wall, mono, whileClosed ->
                runOnIdle { mounted.value = false }
                waitForIdle()
                whileClosed()
                runOnIdle { clock.wall = wall; clock.monotonic = mono; mounted.value = true }
                waitForIdle()
            })
        }
    }

    private fun ComposeUiTest.await(name: String) =
        waitUntilAtLeastOneExists(hasTestTag(name), timeoutMillis = 5_000, useUnmergedTree = true)
    private fun ComposeUiTest.exists(name: String) =
        onAllNodes(hasTestTag(name), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.openBloomEntry() {
        waitUntil("Home or the restored Bloom screen", 5_000) {
            exists("mode:bloom") || exists("hp") || exists("bloom-result")
        }
        if (exists("mode:bloom")) tag("mode:bloom").performClick()
    }

    private fun ComposeUiTest.openBloom() {
        openBloomEntry()
        await("wheel")
        await("grid")
        await("hp")
    }

    private fun ComposeUiTest.moveClock(clock: Clock, elapsed: Long) {
        runOnIdle { clock.wall += elapsed; clock.monotonic += elapsed }
        mainClock.advanceTimeBy(1_000)
    }

    private fun ComposeUiTest.hp() = tag("hp").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current.toDouble()
    private fun ComposeUiTest.assertHp(expected: Double) {
        waitUntil("HP ${expected.toFloat()}", 5_000) { abs(hp() - expected) < .001 }
    }

    private fun SemanticsNode.text(): String = (config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
        children.map { it.text() }).filter { it.isNotBlank() }.joinToString(" ")
    private fun ComposeUiTest.text(name: String) = tag(name).fetchSemanticsNode().text()
    private fun ComposeUiTest.assertScore(expected: Int) {
        try {
            waitUntil("Bloom score reaches $expected", 5_000) { text("score") == expected.toString() }
        } catch (failure: ComposeTimeoutException) {
            throw AssertionError("Expected score $expected, displayed ${text("score")}", failure)
        }
    }

    private fun ComposeUiTest.awaitStage(stage: Int) {
        waitUntil("Bloom stage $stage", 5_000) { Regex("\\b$stage\\b").containsMatchIn(text("stage")) }
    }

    private data class Bonus(val listed: Boolean, val counted: Boolean)

    private fun ComposeUiTest.readBonus(word: String): Bonus {
        val button = tag("bonus words")
        val description = button.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        val counted = description.any { Regex("\\b1\\b").containsMatchIn(it) } ||
            onAllNodes(hasText("1"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        button.performClick()
        val popupTitle = onNodeWithText("Bonus words", useUnmergedTree = true)
        popupTitle.assertIsDisplayed()
        val listed = onAllNodes(hasText(word, ignoreCase = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        popupTitle.performTouchInput { click() }
        popupTitle.assertDoesNotExist()
        return Bonus(listed, counted)
    }

    private fun spellings(letters: String, prefix: String = ""): Sequence<String> = sequence {
        if (prefix.length >= 3) yield(prefix)
        for (i in letters.indices) yieldAll(spellings(letters.removeRange(i, i + 1), prefix + letters[i]))
    }

    private fun ComposeUiTest.drag(word: String, wheelSize: Int) {
        val wheel = tag("wheel")
        val origin = wheel.fetchSemanticsNode().boundsInRoot.topLeft
        val slots = (0 until wheelSize).toMutableList()
        val path = word.uppercase().map { char ->
            val i = slots.first { text("letter:$it") == char.toString() }
            slots.remove(i)
            tag("letter:$i").fetchSemanticsNode().boundsInRoot.center - origin
        }
        wheel.performTouchInput {
            down(path.first())
            for ((from, to) in path.zipWithNext()) {
                for (i in 1..4) moveTo(lerp(from, center, i / 4f))
                for (i in 1..4) moveTo(lerp(center, to, i / 4f))
            }
            up()
        }
    }
}

@Implements(BloomRun::class, isInAndroidSdk = false)
class BloomSubmitShadow {
    @RealObject private lateinit var run: BloomRun

    @Implementation
    protected fun submit(engine: Engine, word: String, now: Long): Pair<BloomRun, BloomEvent> {
        val held = gate?.takeIf { it.word.equals(word, ignoreCase = true) }
        try {
            if (held != null) {
                held.entered.countDown()
                check(held.release.await(15, TimeUnit.SECONDS)) { "Test did not release the first submission" }
            }
            return Shadow.directlyOn(run, BloomRun::class.java, "submit", ClassParameter.from(Engine::class.java, engine),
                ClassParameter.from(String::class.java, word), ClassParameter.from(Long::class.javaPrimitiveType!!, now))
        } finally {
            if (held != null) held.finished = true
        }
    }

    @Implementation
    protected fun hint(engine: Engine, cell: com.miklushov.wordwisp.engine.Cell, now: Long): Pair<BloomRun, BloomEvent> {
        hintGate?.let {
            it.entered.countDown()
            check(it.release.await(15, TimeUnit.SECONDS)) { "Test did not release the hint" }
        }
        return Shadow.directlyOn(run, BloomRun::class.java, "hint", ClassParameter.from(Engine::class.java, engine),
            ClassParameter.from(com.miklushov.wordwisp.engine.Cell::class.java, cell),
            ClassParameter.from(Long::class.javaPrimitiveType!!, now))
    }

    class Gate(val word: String) {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        @Volatile var finished = false
    }

    companion object {
        @Volatile var gate: Gate? = null
        @Volatile var hintGate: Gate? = null
    }
}
