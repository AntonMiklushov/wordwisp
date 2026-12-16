package com.miklushov.wordwisp.ui

import android.content.Context
import com.miklushov.wordwisp.DailyStats
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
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
