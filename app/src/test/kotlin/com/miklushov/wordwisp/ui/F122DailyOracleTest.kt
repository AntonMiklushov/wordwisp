package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.Intent
import android.os.Looper
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.StateRestorationTester
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import com.miklushov.wordwisp.Stamp
import org.junit.Assert.assertNull
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.test.core.app.ActivityScenario
import com.miklushov.wordwisp.DailyStats
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.MainActivity
import com.miklushov.wordwisp.PROGRESS_PREFS
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.dailyDate
import com.miklushov.wordwisp.encode
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.level
import com.miklushov.wordwisp.readEngine
import java.time.ZoneId
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers.ClassParameter

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h900dp")
@OptIn(ExperimentalTestApi::class)
class F122DailyOracleTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)

    @Test fun fourDailiesKeepSeparatePuzzlesAndOnlySolvedProgressSurvivesColdStart() = runEmptyComposeUiTest {
        prepare(8, Tier.EASY)
        val boards = Tier.entries.associateWith { daily("en", it, 8) }
        val keys = mutableMapOf<Tier, String>()
        launch {
            await("home-screen")
            for ((tier, board) in boards) {
                f101SelectTier(tier)
                keys[tier] = awaitStored(board)
                assertTrue("A silhouette is stored before clicking Play", !prefs.contains("progress:${keys[tier]}"))
                assertTrue("Untouched $tier should say Play", labels("daily").any { it == "Play" })
                tap("daily")
                assertWheel(board)
                motionTag("hints-left").assertTextEquals("1")
                when (tier) {
                    Tier.EASY -> solve(board)
                    Tier.MEDIUM -> {
                        motionTrace(board.words.first().word)
                        awaitPreference("progress:${keys.getValue(tier)}")
                    }
                    else -> Unit
                }
                toHome()
            }
            f101SelectTier(Tier.EASY)
            assertTrue("Solved status must include its own time", labels("daily").any { it.startsWith("Solved ·") })
            f101SelectTier(Tier.MEDIUM)
            assertTrue("Started Medium should say Continue", labels("daily").any { it == "Continue" })
        }
        assertEquals("Four independent puzzle records", 4, keys.values.toSet().size)
        val easy = keys.getValue(Tier.EASY)
        val medium = keys.getValue(Tier.MEDIUM)
        val result = prefs.getString("result:$easy", null)
        val solvedProgress = prefs.getString("progress:$easy", null)
        assertTrue("Solving persists both result and progress", result != null && solvedProgress != null)
        launch {
            await("home-screen")
            for ((tier, board) in boards) assertEquals(board, stored().getValue(keys.getValue(tier)))
            assertFalse("Cold start clears unfinished Medium progress", prefs.contains("progress:$medium"))
            assertFalse("Cold start clears unfinished Medium time", prefs.contains("elapsed:$medium"))
            assertEquals(result, prefs.getString("result:$easy", null))
            assertEquals(solvedProgress, prefs.getString("progress:$easy", null))
            tap("daily")
            assertWheel(boards.getValue(Tier.MEDIUM))
            val first = boards.getValue(Tier.MEDIUM).words.first().cells().first()
            assertFalse("Unfinished board starts with blank cells",
                labels("cell:${first.r}:${first.c}").any { it.any(Char::isLetter) })
        }
    }

    @Test fun countsDeduplicateDatesButEveryResultContributesItsTime() = runAndroidComposeUiTest<ComponentActivity> {
        prepare(3, Tier.EASY)
        val date = mutableStateOf(dailyDate(3))
        val engine = app.assets.readEngine("en")
        check(prefs.edit().currentTestInstall().commit())
        // A 0.6.1 clean result and its calendar marks.
        prefs.edit().putStringSet("daily:played", setOf("1")).putStringSet("daily:completed", setOf("1"))
            .putStringSet("daily:clean", setOf("1")).putString("result:daily:1", "[17,1]").commit()
        setContent { App(engine, prefs, today = { date.value }, now = { SystemClock.uptimeMillis() }) }
        await("home-screen")
        val store = ProgressStore(prefs)
        val savedTimes = mutableListOf(17L)
        for ((tier, duration) in listOf(Tier.EASY to 23L, Tier.MEDIUM to 37L)) {
            f101SelectTier(tier)
            val board = daily("en", tier, 3)
            val key = awaitStored(board)
            tap("daily")
            assertWheel(board)
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(duration))
            solve(board)
            savedTimes += requireNotNull(store.result(key)).seconds
            toHome()
        }
        tap("archive")
        tap("archive:3")
        val archive = daily("en", Tier.MEDIUM, 2)
        assertWheel(archive)
        val key = awaitStored(archive)
        // Match the archive day at submit time so only the archive route can deny credit.
        runOnIdle { date.value = dailyDate(2) }
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(41))
        solve(archive)
        assertEquals("Archive solve occurs on its puzzle date", dailyDate(2), store.progress(key, archive).inputDate)
        savedTimes += requireNotNull(store.result(key)).seconds
        assertEquals("Each solve has a distinct recorded time", 4, savedTimes.toSet().size)
        assertEquals(DailyStats(3, 3) to savedTimes.sorted(),
            store.history().let { it.first to it.second.sorted() })
        assertEquals("0.6.1 without-hints mark", true, store.dailyActivity(0..3).second[1])
    }

    @Test
    @Config(shadows = [F122DailyGenerationShadow::class], instrumentedPackages = ["com.miklushov.wordwisp.engine"])
    fun homeRendersWithBlockedGenerationAndEachReachedStopGeneratesOnce() = runEmptyComposeUiTest {
        prepare(8, Tier.EASY)
        val shadow = F122DailyGenerationShadow
        shadow.started.clear()
        shadow.block = CountDownLatch(1)
        try {
            launch {
                await("home-screen")
                assertTrue("Status is actionable before silhouette", "Play" in labels("daily"))
                waitUntil(timeoutMillis = 5_000) { shadow.started.isNotEmpty() }
                assertEquals(listOf(Triple(Tier.EASY, 8, false)), shadow.started.toList())
                assertTrue("No Daily puzzle has returned from the blocked call", stored().values.none { it.tier == Tier.EASY })
                val slider = motionTag("difficulty")
                slider.performTouchInput {
                    down(Offset(24f, bottom - 16f))
                    moveTo(Offset(width * .43f, bottom - 16f))
                }
                repeat(20) { mainClock.advanceTimeByFrame() }
                // The held slider already shows the stop it reached, silhouette included.
                assertEquals("The reached stop generates its puzzle", listOf(Tier.EASY, Tier.MEDIUM),
                    shadow.started.map { it.first })
                slider.performTouchInput {
                    moveTo(Offset(width - 24f, bottom - 16f))
                    up()
                }
                shadow.block?.countDown()
                waitUntil(timeoutMillis = 10_000) { stored().values.any { it.tier == Tier.EXPERT } }
                assertEquals("Each reached stop generates once", listOf(Tier.EASY, Tier.MEDIUM, Tier.EXPERT),
                    shadow.started.map { it.first })
                tap("archive")
                tap("home")
                await("home-screen")
                assertEquals("A previously shown silhouette is reused", listOf(Tier.EASY, Tier.MEDIUM, Tier.EXPERT),
                    shadow.started.map { it.first })
            }
        } finally {
            shadow.block?.countDown()
            shadow.block = null
        }
    }

    @Test
    @Config(shadows = [F122DailyGenerationShadow::class], instrumentedPackages = ["com.miklushov.wordwisp.engine"])
    fun dailyActionAcceptsAPlayPressBeforeTheSilhouetteReturns() = runEmptyComposeUiTest {
        prepare(8, Tier.EASY)
        val shadow = F122DailyGenerationShadow
        shadow.started.clear()
        shadow.block = CountDownLatch(1)
        try {
            launch {
                await("home-screen")
                waitUntil(timeoutMillis = 5_000) { shadow.started.isNotEmpty() }
                tap("daily")
                assertFalse("Play must navigate while Daily generation is blocked", motionTagExists("home-screen"))
                shadow.block?.countDown()
                await("wheel")
            }
        } finally {
            shadow.block?.countDown()
            shadow.block = null
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun archiveShowsTheSelectedTierAndRecognizesSolvesInAnotherTier() = runEmptyComposeUiTest {
        prepare(8, Tier.EASY)
        val easy = daily("en", Tier.EASY, 7)
        val medium = daily("en", Tier.MEDIUM, 7)
        launch {
            await("home-screen")
            f101SelectTier(Tier.MEDIUM)
            tap("archive")
            await("archive:8")
            val before = archiveTilePixels()
            tap("home")
            f101SelectTier(Tier.EASY)
            tap("archive")
            tap("archive:8")
            assertWheel(easy)
            solve(easy)
            tap("home")
            f101SelectTier(Tier.MEDIUM)
            tap("archive")
            val labels = labels("archive:8")
            assertTrue("Selected Medium should be unplayed: $labels", "Unplayed" in labels)
            assertFalse("A solve in Easy must visibly mark the otherwise Unplayed Medium tile",
                before.contentEquals(archiveTilePixels()))
            motionTag("difficulty").assertDoesNotExist()
            tap("archive:8")
            assertWheel(medium)
        }
    }

    @Test fun russianDailyResultAndActualSharePayloadNameTheTier() = runEmptyComposeUiTest {
        prepare(7, Tier.MEDIUM, "ru")
        val board = daily("ru", Tier.MEDIUM, 7)
        launch {
            tap("daily")
            solve(board)
            val caption = "Дейлик №8 · пн · Средний"
            assertTrue("Result must name the selected difficulty: ${labels("result")}",
                labels("result").any { caption in it })
            tap("share")
            val intent = requireNotNull(shadowOf(app).nextStartedActivity)
            @Suppress("DEPRECATION")
            val send = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
            val payload = requireNotNull(send).getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            assertTrue("Share payload must name the selected difficulty: $payload", caption in payload)
        }
    }

    @Test fun dailyDatesAndArchiveExtendPastTheOldCap() = runEmptyComposeUiTest {
        prepare(3651, Tier.MEDIUM)
        launch {
            await("home-screen")
            assertTrue("Date beyond the old archive must show #3652", labels("daily-card").any { "3652" in it })
            tap("archive")
            await("archive:3651")
        }
    }

    @Test fun releasedWeekdayResultsOpenFinishedOnlyInTheirOldTier() = runEmptyComposeUiTest {
        prepare(7, Tier.EASY)
        val weekdays = listOf(Tier.EASY, Tier.EASY, Tier.MEDIUM, Tier.MEDIUM, Tier.HARD, Tier.HARD, Tier.EXPERT)
        prefs.edit().apply {
            for ((day, _) in weekdays.withIndex()) putString("result:daily:$day", "[${day + 11},${day + 1}]")
            val days = weekdays.indices.map(Int::toString).toSet()
            putStringSet("daily:played", days).putStringSet("daily:completed", days)
        }.commit()
        launch {
            assertEquals(DailyStats(7, 7) to (11L..17L).toList(),
                ProgressStore(prefs).history().let { it.first to it.second.sorted() })
            for ((day, tier) in weekdays.withIndex()) {
                await("difficulty")
                f101SelectTier(Tier.entries[(tier.ordinal + 1) % Tier.entries.size])
                tap("archive")
                await("archive:${day + 1}")
                val wrongTier = labels("archive:${day + 1}")
                assertTrue("Legacy day $day belongs only to $tier: $wrongTier", "Unplayed" in wrongTier)
                tap("home")
                f101SelectTier(tier)
                tap("archive")
                tap("archive:${day + 1}")
                await("result")
                motionTag("wheel").assertDoesNotExist()
                assertFilled(daily("en", tier, day))
                tap("home")
            }
        }
    }

    @Test fun generatorThreePuzzleIsKeptAndPlayableThroughSolvingColdStartAndArchive() = runEmptyComposeUiTest {
        prepare(8, Tier.MEDIUM)
        val generated = daily("en", Tier.MEDIUM, 8)
        val pinned = differentPuzzle(generated)
        val key = discoverKey(generated)
        seed(key, pinned, 3)
        launch {
            tap("daily")
            assertWheel(pinned)
            solve(pinned)
            assertFilled(pinned)
        }
        assertEquals(pinned, stored()[key])
        setDate(9)
        launch {
            tap("archive")
            tap("archive:9")
            await("result")
            assertFilled(pinned)
        }
        assertEquals(pinned, stored()[key])
    }

    @Test fun unfinishedUnversionedDailyIsAbsentAndRegeneratedWithoutItsProgress() = runEmptyComposeUiTest {
        prepare(8, Tier.MEDIUM)
        val generated = daily("en", Tier.MEDIUM, 8)
        val stale = differentPuzzle(generated)
        val key = discoverKey(generated)
        seed("daily:8", stale, null)
        if (key != "daily:8") prefs.edit().remove("level:$key").commit()
        launch {
            tap("daily")
            assertWheel(generated)
            awaitStored(generated)
            assertFalse("Old unfinished letters are gone", prefs.contains("progress:$key"))
            assertFalse("Old unfinished time is gone", prefs.contains("elapsed:$key"))
        }
    }

    private val day = mutableStateOf(8)
    private val mounted = mutableStateOf(true)
    private lateinit var restore: StateRestorationTester
    private val store get() = ProgressStore(prefs)
    private val monday by lazy { daily("en", Tier.EASY, 7) }

    private fun week(today: Int = 8, language: String = "en", tier: Tier = Tier.EASY,
                     seed: () -> Unit = {}, test: ComposeUiTest.() -> Unit) = runAndroidComposeUiTest<ComponentActivity> {
        prepare(today, tier, language)
        day.value = today
        prefs.edit().currentTestInstall().commit()
        seed()
        val engine = app.assets.readEngine(language)
        restore = StateRestorationTester(this)
        restore.setContent { if (mounted.value) App(engine, prefs, today = { dailyDate(day.value) }) }
        await("home-screen")
        waitForIdle()
        test()
    }

    private fun ComposeUiTest.pick(index: Int = 7) {
        motionTag("day:$index").assertExists("Missing selectable Home day $index").assertIsEnabled()
        f101Tap("day:$index")
        motionTag("day:$index").assertIsSelected()
    }

    private fun ComposeUiTest.replay(index: Int = 7) {
        pick(index)
        tap("daily")
        await("wheel")
    }

    private fun ComposeUiTest.leave() {
        tap("game-menu")
        tap("menu-home")
        await("home-screen")
    }

    @Test fun freshMondayDisablesFutureDays() = week(7) {
        mondayOnly(7)
    }

    private fun ComposeUiTest.mondayOnly(index: Int) {
        motionTag("day:$index").assertIsEnabled().assertIsSelected()
        for (future in index + 1..index + 6) {
            motionTag("day:$future").assertIsNotEnabled().performTouchInput { click() }
            waitForIdle()
            motionTag("day:$index").assertIsSelected()
            motionTag("home-screen").assertExists()
        }
    }

    @Test fun freshSundayOffersAllSevenDays() = week(13) {
        motionTag("day:13").assertIsSelected()
        for (index in 7..13) pick(index)
        tap("daily")
        await("game")
        assertEquals("daily:13:EASY", store.activeRoute())
    }

    @Test fun stalePlayAfterClockRollbackCannotOpenTomorrow() = stalePlay(7)
    @Test fun stalePlayOnNewMondayCannotPruneOrLaunchSundaySelection() = stalePlay(14)

    private fun stalePlay(mondayIndex: Int) = f101Window { saved ->
        var date = dailyDate(13)
        val engine = app.assets.readEngine("en")
        setContent { App(engine, saved, today = { date }) }
        await("home-screen")
        pick(12)
        val old = "elapsed:replay:3"
        saved.edit().putLong(old, 321).commit()
        date = dailyDate(mondayIndex)
        f101Tap("daily")
        mondayOnly(mondayIndex)
        assertNull(ProgressStore(saved).activeRoute())
        assertEquals(321L, saved.getLong(old, 0))
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun solvedArchiveIsUntouchedByReplay() = archiveIsolation(true)
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun unfinishedArchiveIsUntouchedByReplay() = archiveIsolation(false)

    private fun archiveIsolation(solved: Boolean) = week {
        tap("archive")
        tap("archive:8")
        assertWheel(monday)
        if (solved) {
            solve(monday)
            tap("home")
        } else {
            hint(monday)
            motionTrace(monday.words.last().word)
            leave()
        }
        fun archiveState(): Pair<List<String>, List<Int>> {
            tap("archive")
            await("archive:8")
            return (labels("archive:8") to archiveTilePixels().toList()).also { tap("home") }
        }
        fun counted() = prefs.all.filterKeys { ":replay:" !in it }
        val tile = archiveState()
        awaitPreference("level:daily:8")
        val before = counted()
        val stats = store.history()
        val activity = store.dailyActivity(0..8)
        replay()
        hint(monday)
        solve(monday)
        motionTag("replay-note").assertIsDisplayed()
        tap("home")
        assertEquals(before, counted())
        assertEquals(stats, store.history())
        assertEquals(activity, store.dailyActivity(0..8))
        assertEquals(tile, archiveState())
        tap("archive")
        tap("archive:8")
        if (solved) {
            await("result")
            assertFilled(monday)
        } else {
            assertWheel(monday)
            motionTag("hint").assertIsNotEnabled()
            solve(monday)
            assertEquals(DailyStats(1, 1), store.history().first)
        }
    }

    @Test fun russianReplayGeneratesSelectedTierWithoutCreatingDaily() = week(language = "ru", tier = Tier.HARD) {
        replay()
        val expected = daily("ru", Tier.HARD, 7)
        assertWheel(expected)
        val russian = ProgressStore(prefs, "ru")
        assertEquals("replay:7:HARD", russian.activeRoute())
        assertEquals(expected, russian.level("replay:7:HARD"))
        assertFalse(prefs.contains("ru:level:daily:7:HARD"))
    }

    @Test fun storedDailyWinsOverNewGenerator() = week(seed = { seed("daily:7", differentPuzzle(monday), 3) }) {
        replay()
        assertWheel(differentPuzzle(monday))
        assertEquals(differentPuzzle(monday), store.level("replay:7"))
    }

    private fun ComposeUiTest.spent(level: Level) {
        assertWheel(level)
        val first = level.words.first()
        val cell = first.cells().first()
        assertEquals(setOf(cell), store.progress("replay:7", level).hinted)
        motionTag("cell:${cell.r}:${cell.c}").assertTextContains(first.word.first().uppercase())
        motionTag("hint").assertIsNotEnabled()
        motionTag("hints-left").assertTextEquals("0")
    }

    private fun ComposeUiTest.coldStart() {
        runOnIdle { mounted.value = false }
        waitForIdle()
        runOnIdle {
            ProgressStore.closeSession(prefs, prefs, "en") { Stamp(0, 0, 1) }
            mounted.value = true
        }
        await("home-screen")
    }

    @Test fun unfinishedReplayKeepsOneLetterAcrossRestartRestoreReturnAndColdStart() = week {
        replay()
        val chosen = hint(monday)
        motionTrace(monday.words.last().word)
        waitForIdle()
        val progress = store.progress("replay:7", monday)
        val elapsed = store.elapsed("replay:7")
        assertTrue(progress.revealed.size > 1)
        restore.emulateSaveAndRestore()
        spent(monday)
        assertEquals(progress, store.progress("replay:7", monday))
        assertTrue(store.elapsed("replay:7") >= elapsed)
        leave()
        f101SelectTier(Tier.HARD)
        f101SelectTier(Tier.EASY)
        replay()
        spent(monday)
        tap("game-menu")
        tap("menu-restart")
        spent(monday)
        val reset = GameProgress(setOf(chosen), setOf(chosen))
        assertEquals(reset, store.progress("replay:7", monday))
        assertEquals(0L, store.elapsed("replay:7"))
        leave()
        store.saveProgress("replay:7", progress.copy(bonus = listOf("CAT")), "replay:7", 9000)
        coldStart()
        replay()
        spent(monday)
        assertEquals(reset, store.progress("replay:7", monday))
        assertEquals(0L, store.elapsed("replay:7"))
    }

    @Test fun finishedReplayResetsOnlyOnDeliberatePlay() = week {
        replay()
        hint(monday)
        solve(monday)
        val result = requireNotNull(store.result("replay:7"))
        restore.emulateSaveAndRestore()
        await("result")
        tap("home")
        pick()
        assertTrue("Play" in labels("daily"))
        assertEquals(result, store.result("replay:7"))
        tap("daily")
        assertWheel(monday)
        assertNull(store.result("replay:7"))
        assertEquals(GameProgress(emptySet()), store.progress("replay:7", monday))
        assertEquals(0L, store.elapsed("replay:7"))
        hint(monday)
    }

    @Test fun sundayReplayFinishesOnMondayThenExpiresOnlyAtNextPlay() = week(13) {
        replay()
        runOnIdle { day.value = 14 }
        waitForIdle()
        assertEquals("replay:7", store.activeRoute())
        solve(monday)
        tap("home")
        mondayOnly(14)
        motionTag("day:7").assertDoesNotExist()
        assertEquals(DailyStats(0, 0), store.history().first)
        runOnIdle { day.value = 15 }
        waitForIdle()
        val expired = listOf("", "ru:").flatMap { prefix ->
            listOf("level", "progress", "elapsed", "result").flatMap { field ->
                listOf("6:MEDIUM", "7", "16:HARD").map { "$prefix$field:replay:$it" }
            }
        }
        val keep = listOf("level:daily:7", "elapsed:archive:7", "other:replay:7", "level:replay:7:NO",
            "level:replay:7:HARD:x", "xx:level:replay:7", "ru:progress:replay:14", "ru:level:replay:15:HARD",
            "ru:result:replay:14", "ru:elapsed:replay:14", "result:daily:7", "daily:clean")
        assertTrue(prefs.contains("result:replay:7"))
        prefs.edit().apply {
            for (name in expired + keep) if (!prefs.contains(name)) when {
                name == "daily:clean" -> putStringSet(name, setOf("7"))
                "elapsed:" in name -> putLong(name, 42)
                "level:" in name -> putString(name, monday.encode())
                "progress:" in name -> putString(name, GameProgress(emptySet()).encode())
                else -> putString(name, "[42]")
            }
        }.commit()
        val before = prefs.all
        pick(14)
        assertEquals(before.filterKeys { it in expired + keep }, prefs.all.filterKeys { it in expired + keep })
        tap("daily")
        await("wheel")
        assertTrue("Expired keys remain: ${expired.filter(prefs::contains)}", expired.none(prefs::contains))
        assertEquals(before.filterKeys { it in keep }, prefs.all.filterKeys { it in keep })
    }

    @Test
    @Config(shadows = [F122DailyGenerationShadow::class], instrumentedPackages = ["com.miklushov.wordwisp.engine"])
    fun lastWeeksHomePreviewFinishesAfterWeekChangeAndCleanup() = week(13) {
        val generation = F122DailyGenerationShadow
        awaitPreference("level:daily:13:EASY")
        val gate = CountDownLatch(1)
        generation.blockDay = 7
        generation.block = gate
        generation.started.clear()
        try {
            pick()
            waitUntil("old preview in flight", 5000) { generation.started.any { it.second == 7 } }
            prefs.edit().putLong("elapsed:replay:6", 42).commit()
            runOnIdle { day.value = 15 }
            waitForIdle()
            replay(14)
            assertFalse(prefs.contains("elapsed:replay:6"))
        } finally {
            gate.countDown()
            generation.block = null
            generation.blockDay = null
        }
        awaitPreference("level:replay:7")
        assertEquals("replay:14", store.resumeRoute())
        restore.emulateSaveAndRestore()
        await("game")
        assertEquals("replay:14", store.activeRoute())
        leave()
        motionTag("day:7").assertDoesNotExist()
        assertEquals(DailyStats(0, 0), store.history().first)
        replay(14)
        assertFalse(prefs.contains("level:replay:7"))
    }

    @Test fun hintedBeforeUpgradeThenArchiveFirstKeepsBothGrids() = upgrade(true)
    @Test fun hintedBeforeUpgradeThenReplayFirstKeepsBothGrids() = upgrade(false)

    private fun upgrade(archiveFirst: Boolean) = week(seed = {
        store.rememberLevel("replay:7", differentPuzzle(monday))
    }) {
        val previous = differentPuzzle(monday)
        replay()
        assertWheel(previous)
        hint(previous)
        leave()
        // Simulate a compatible generator mismatch, as in generatorThreePuzzleIsKept...
        prefs.edit().putInt("generator", 3)
            .putString("level:replay:7", JSONArray(previous.encode()).put(9, 3).toString()).commit()
        coldStart()
        if (!archiveFirst) {
            replay()
            spent(previous)
            leave()
        }
        tap("archive")
        tap("archive:8")
        assertWheel(monday)
        val chosen = hint(monday)
        leave()
        val counted = prefs.all.filterKeys { "daily:" in it }
        replay()
        spent(previous)
        assertEquals(previous, store.level("replay:7"))
        assertEquals(counted, prefs.all.filterKeys { "daily:" in it })
        leave()
        tap("archive")
        tap("archive:8")
        assertWheel(monday)
        assertEquals(monday, store.level("daily:7"))
        assertEquals(setOf(chosen), store.progress("daily:7", monday).hinted)
        motionTag("hint").assertIsNotEnabled()
    }

    // Guard today's counted path independently of the picker.
    @Test fun todayResumesItsHintAndCountsOnce() = f101Window { saved ->
        val engine = app.assets.readEngine("en")
        val store = ProgressStore(saved)
        store.saveDifficulty(Tier.EASY)
        val instance = mutableStateOf(0)
        setContent { key(instance.value) { App(engine, saved, today = { dailyDate(8) }) } }
        tap("daily")
        val board = engine.daily(Tier.EASY, 8)
        assertWheel(board)
        val chosen = hint(board)
        runOnIdle { instance.value++ }
        waitForIdle()
        assertWheel(board)
        assertEquals("daily:8", store.activeRoute())
        assertEquals(setOf(chosen), store.progress("daily:8", board).hinted)
        motionTag("hint").assertIsNotEnabled()
        solve(board)
        assertEquals(DailyStats(1, 1) to listOf(requireNotNull(store.result("daily:8")).seconds), store.history())
        assertEquals(setOf("8"), saved.getStringSet("daily:completed", null))
    }

    private fun ComposeUiTest.hint(board: Level) = board.words.first().cells().first().also {
        motionTag("hints-left").assertTextEquals("1")
        tap("hint")
        motionTag("cell:${it.r}:${it.c}").performTouchInput { click() }
        waitForIdle()
        motionTag("hints-left").assertTextEquals("0")
    }

    private fun daily(language: String, tier: Tier, day: Int): Level {
        fun asset(name: String) = app.assets.open(if (language == "en") name else "$language/$name").use { it.readBytes() }
        return Engine(asset("lexicon.bin"), asset("certified.bin")).daily(tier, day)
    }

    private fun prepare(day: Int, tier: Tier, language: String = "en") {
        check(prefs.edit().clear().putBoolean("yo", false).putString(LANGUAGE_KEY, language).putBoolean("tutorial-done", true)
            .putBoolean("sound", false).putBoolean("haptics", false).commit())
        ProgressStore(prefs, language).saveDifficulty(tier)
        setDate(day)
    }

    private fun setDate(day: Int) {
        val noon = dailyDate(day).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        check(SystemClock.setCurrentTimeMillis(noon))
    }

    private lateinit var scenario: ActivityScenario<MainActivity>

    private fun launch(block: () -> Unit) = ActivityScenario.launch(MainActivity::class.java).use {
        scenario = it
        block()
    }
    private fun stored() = prefs.all.mapNotNull { (name, value) ->
        if (!name.startsWith("level:daily:")) null else name.removePrefix("level:") to JSONArray(value as String).level()
    }.toMap()

    private fun ComposeUiTest.awaitStored(level: Level): String {
        waitUntil("Daily puzzle stored before opening", 10_000) { level in stored().values }
        return stored().entries.single { it.value == level }.key
    }

    private fun ComposeUiTest.discoverKey(level: Level): String {
        var key = ""
        launch {
            await("home-screen")
            tap("daily")
            assertWheel(level)
            key = awaitStored(level)
        }
        return key
    }

    private fun differentPuzzle(from: Level) = from.copy(wheel = "trcae", root = "cater",
        words = listOf(Placed("cater", 0, 0, 0), Placed("car", 0, 0, 1)),
        reveal = emptyList(), autoFound = emptyList()).also {
        assertTrue("The pinned fixture must differ from generated content", it.wheel != from.wheel)
    }

    private fun seed(key: String, level: Level, version: Int?) {
        val array = JSONArray(level.encode()).apply { if (version == null) remove(9) else put(9, version) }
        check(prefs.edit().putString("level:$key", array.toString())
            .putString("progress:$key", GameProgress(setOf(level.words.first().cells().first())).encode())
            .putLong("elapsed:$key", 4000L).commit())
    }

    private fun ComposeUiTest.awaitPreference(key: String) = waitUntil("stored $key", 10_000) { prefs.contains(key) }
    private fun ComposeUiTest.await(tag: String) =
        waitUntil("visible $tag", 10_000) { onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.tap(tag: String) {
        await(tag)
        onNodeWithTag(tag, useUnmergedTree = true).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.toHome() {
        if (motionTagExists("result")) tap("home")
        else {
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            await("home-screen")
        }
    }

    private fun ComposeUiTest.assertWheel(level: Level) {
        await("wheel")
        val letters = onAllNodes(androidx.compose.ui.test.SemanticsMatcher("wheel letter") {
            it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("letter:") == true
        }, useUnmergedTree = true).fetchSemanticsNodes()
            .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { text -> text.text } }
        assertEquals("Wheel must come from the selected or stored Daily",
            level.wheel.uppercase().map(Char::toString).sorted(), letters.sorted())
    }

    private fun ComposeUiTest.solve(level: Level) {
        await("wheel")
        for (word in level.words) {
            if (motionTagExists("result") || !motionTagExists("wheel")) break
            motionTrace(word.word)
        }
        await("result")
        waitForIdle()
    }

    private fun ComposeUiTest.assertFilled(board: Level) {
        for (word in board.words) for ((index, cell) in word.cells().withIndex()) {
            motionTag("cell:${cell.r}:${cell.c}").assertTextContains(word.word[index].uppercase())
        }
    }

    private fun ComposeUiTest.archiveTilePixels(): IntArray {
        waitForIdle()
        val image = motionTag("archive:8").captureToImage().toPixelMap()
        return IntArray(image.width * image.height) { i -> image[i % image.width, i / image.width].toArgb() }
    }

    private fun descendants(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::descendants)
    private fun ComposeUiTest.labels(tag: String) = descendants(motionTag(tag).fetchSemanticsNode())
        .flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }
}

@Implements(Engine::class, isInAndroidSdk = false)
class F122DailyGenerationShadow {
    @RealObject private lateinit var engine: Engine

    @Implementation
    protected fun daily(tier: Tier, day: Int): Level {
        started.add(Triple(tier, day, Looper.myLooper() == Looper.getMainLooper()))
        // A week change, a replay and a cleanup run while blockDay is held; the cases that only render Home keep 5 s.
        val limit = if (blockDay == null) 5L else 30L
        if (blockDay == null || blockDay == day) check(block?.await(limit, TimeUnit.SECONDS) != false) { "Home did not render while Daily generation was blocked" }
        return Shadow.directlyOn(engine, Engine::class.java, "daily",
            ClassParameter.from(Tier::class.java, tier), ClassParameter.from(Int::class.javaPrimitiveType!!, day))
    }

    companion object {
        val started = ConcurrentLinkedQueue<Triple<Tier, Int, Boolean>>()
        @Volatile var blockDay: Int? = null
        @Volatile var block: CountDownLatch? = null
    }
}
