package com.miklushov.wordwisp.ui

import android.content.Context
import com.miklushov.wordwisp.DailyStats
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.dailyDate
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Cell
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class StatsHistoryTest {
    @Test fun review073UpgradeKeepsLegacyTimesAndOnlyDraftDailyHints() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences("review073", Context.MODE_PRIVATE)
        val bloom = app.getSharedPreferences("review073-bloom", Context.MODE_PRIVATE)
        val draft = """{"revealed":[0,1],"hinted":[0],"bonus":["east"],"date":"2026-12-01","dailyEligible":true}"""
        val plain = draft.replace("\"hinted\":[0]", "\"hinted\":[]")
        check(prefs.edit().clear().putStringSet("daily:played", setOf("0","1"))
            .putStringSet("daily:completed", setOf("0")).putStringSet("daily:clean", setOf("0"))
            .putStringSet("daily:opened", setOf("0","1","1:HARD"))
            .putString("result:daily:0", "[44,1]").putString("progress:daily:0", plain)
            .putString("progress:daily:1", plain).putString("progress:daily:1:HARD", draft)
            .putString("ru:progress:daily:1", draft).putLong("elapsed:daily:1:HARD", 5000)
            .putInt("index:MEDIUM", 3).putString("result:endless:MEDIUM:3","[32,1]")
            .putString("custom-editor:shape","[0,1,2]").putString("result:custom:abc","[23,1]")
            .commit())
        check(bloom.edit().clear().putString("bloom-top","[[100,\"2026-11-30\"]]").commit())
        ProgressStore.closeSession(prefs,bloom,"en") { Stamp(1,1,1) }
        val store = ProgressStore(prefs,"en",bloom)
        assertEquals(44L,store.result("daily:0")?.seconds)
        assertEquals(DailyStats(2,1) to listOf(44L),store.history())
        assertEquals(setOf(0,1) to mapOf(0 to true),store.dailyActivity(0..1))
        assertEquals(4,store.endlessSolved(Tier.MEDIUM))
        assertEquals(23L,store.result("custom:abc")?.seconds)
        assertEquals(3,store.editorShape()?.size)
        assertEquals(100,store.bloomScores().single().score)
        val level = app.assets.readEngine("en").daily(Tier.HARD,1)
        val cell = setOf(Cell(0,0))
        assertEquals(false,store.started("daily:1"))
        assertEquals(0L,store.elapsed("daily:1:HARD"))
        assertEquals(GameProgress(cell,cell),store.progress("daily:1:HARD",level))
        assertEquals(GameProgress(cell,cell),ProgressStore(prefs,"ru",bloom).progress("daily:1",level))
    }

    @Test fun review073HintedFirstTierMustNotHideCleanSolve() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("review073-days", Context.MODE_PRIVATE)
        val store = ProgressStore(prefs)
        val cell = setOf(Cell(0,0))
        for (day in 0..1) {
            val eligible = day.takeIf { it == 1 }
            store.markPlayed(day,Tier.EASY)
            store.finish("daily:$day",eligible,launchDate.plusDays(1),GameProgress(cell,cell),3000)
            store.markPlayed(day,Tier.HARD)
            store.finish("daily:$day:HARD",eligible,launchDate.plusDays(1),GameProgress(cell),4000)
        }
        assertEquals(mapOf(0 to true,1 to true),store.dailyActivity(0..1).second)
    }

    @Test fun review073MixedDailyAndArchiveSolvesMustNotHideEitherCleanSolve() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("review073-mixed", Context.MODE_PRIVATE)
        val store = ProgressStore(prefs)
        val cell = setOf(Cell(0, 0))
        val clean = GameProgress(cell)
        val hinted = GameProgress(cell, cell)
        for ((day, today) in listOf(hinted, clean, hinted).withIndex()) {
            val key = "daily:$day"
            store.markPlayed(day)
            store.saveProgress(key, today, key, 2_000)
            store.finish(key, day, dailyDate(day), today, 2_000)
        }
        assertEquals(mapOf(0 to false, 1 to true, 2 to false), store.dailyActivity(0..2).second)
        for ((day, archived) in listOf(clean, hinted, hinted).withIndex()) {
            val key = dailyKey(day, Tier.HARD)
            store.markPlayed(day, Tier.HARD)
            store.saveProgress(key, archived, "archive:$day:HARD", 3_000)
            store.finish(key, null, dailyDate(3), archived, 3_000)
        }
        assertEquals(mapOf(0 to true, 1 to true, 2 to false), store.dailyActivity(0..2).second)
    }

    @Test fun oneDailyChoiceSurvivesRestartAndColdStartForThatPuzzleOnly() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences("daily-reset", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val level = app.assets.readEngine("en").daily(Tier.EASY, 0)
        val store = ProgressStore(prefs, "en")
        val key = "daily:0"
        val chosen = level.words.first().cells().take(1).toSet()
        val draft = GameProgress(level.words.first().cells().toSet(), chosen, listOf("bonus"))
        val kept = GameProgress(chosen, chosen)
        store.saveProgress(key, draft, key, 1000)
        store.restartBoard(key)
        assertEquals(kept, store.progress(key, level))
        assertEquals(0L, store.elapsed(key))
        store.saveProgress(key, draft, "archive:0", 2000)
        ProgressStore.closeSession(prefs, prefs, "en") { Stamp(1, 1, 1) }
        assertEquals(kept, ProgressStore(prefs, "en").progress(key, level))
        assertEquals(emptySet<Cell>(), ProgressStore(prefs, "ru").progress(key, level).hinted)
        for (other in listOf("daily:1", "daily:0:MEDIUM")) {
            assertEquals(emptySet<Cell>(), store.progress(other, level).hinted)
        }
    }

    @Test fun offDateCalendarSolvesReadSavedHints() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("stats-history", Context.MODE_PRIVATE)
        val store = ProgressStore(prefs)
        val today = launchDate.plusDays(4)
        val clean = GameProgress(emptySet())
        val hinted = GameProgress(setOf(Cell(0, 0)), hinted = setOf(Cell(0, 0)))

        for ((day, progress) in listOf(clean, hinted).withIndex()) {
            val key = "daily:$day"
            val route = "archive:$day"
            store.markPlayed(day)
            store.saveProgress(key, progress, route, 2_000)
            store.finish(key, null, today, progress, 2_000)
        }
        store.markPlayed(2)
        prefs.edit().putString("result:daily:2", "[2,0]").apply()
        store.markPlayed(3)

        val (played, hintFreeByDay) = store.dailyActivity(0..4)
        assertEquals(setOf(0, 1, 2, 3), played)
        assertEquals(mapOf(0 to true, 1 to false, 2 to null), hintFreeByDay)
        assertEquals(DailyStats(4, 3), store.history().first)
    }
}
