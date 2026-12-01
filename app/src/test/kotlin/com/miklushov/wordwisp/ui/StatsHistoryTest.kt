package com.miklushov.wordwisp.ui

import android.content.Context
import com.miklushov.wordwisp.DailyStats
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.engine.Cell
import com.miklushov.wordwisp.launchDate
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class StatsHistoryTest {
    @Test fun offDateCalendarSolvesReadSavedHintsAndLeaveStreaksAlone() {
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
        assertEquals(DailyStats(4, 3, 0, 0, 0, 0), store.history(today).first)
    }
}
