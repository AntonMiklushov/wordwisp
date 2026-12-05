package com.miklushov.wordwisp.ui

import android.content.Context
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.Tier
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** DD7: the numbers of a 0.6.5 save, written in 0.6.5 key formats, in both languages. */
@RunWith(RobolectricTestRunner::class)
class F126UpgradeTest {
    @Test fun everyNumberSurvivesTheFirstStartAndLaterOpens() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences("f126-up", Context.MODE_PRIVATE)
        val edit = prefs.edit().clear()
        for (p in listOf("", "ru:")) {
            edit.putStringSet("${p}daily:played", setOf("0", "1", "2", "3", "5", "6"))
            edit.putStringSet("${p}daily:completed", setOf("1", "2", "3"))
            edit.putStringSet("${p}daily:clean", setOf("2", "3"))
            for ((day, hinted) in mapOf(0 to "[1]", 1 to "[1]", 2 to "[]", 3 to "[]", 5 to "[]")) {
                edit.putString("${p}result:daily:$day", "[${(day + 1) * 100},1]")
                edit.putString("${p}progress:daily:$day",
                    """{"revealed":[1],"hinted":$hinted,"bonus":[],"hidden":[],"dailyEligible":false}""")
            }
        }
        edit.commit()
        val today = dailyDate(4)
        ProgressStore.closeSession(prefs, prefs, "en") { Stamp(1, 1, 1) }
        for (language in listOf("en", "ru")) {
            val store = ProgressStore(prefs, language)
            val engine = app.assets.readEngine(language)
            fun numbers() = listOf(store.history(today).first, store.history(today).second.sorted(),
                store.streak(today), store.dailyActivity(0..6))
            val expected = listOf(DailyStats(6, 5, 3, 3), listOf(100L, 200L, 300L, 400L, 600L), 3,
                setOf(0, 1, 2, 3, 5, 6) to mapOf(0 to false, 1 to false, 2 to true, 3 to true, 5 to true))
            assertEquals(language, expected, numbers())
            val old = listOf(Tier.EASY, Tier.EASY, Tier.MEDIUM, Tier.MEDIUM, Tier.HARD, Tier.HARD, Tier.EXPERT)
            for (day in 0..6) for (tier in Tier.entries) {
                assertEquals("$language solved $day $tier", day in setOf(0, 1, 2, 3, 5) && tier == old[day],
                    store.solvedDaily(day, tier))
                assertEquals("$language opened $day $tier", day != 4 && tier == old[day], store.openedDaily(day, tier))
            }
            for (day in listOf(0, 1, 2, 3, 5)) {
                val key = "daily:${dailyId(day, old[day])}"
                val level = engine.daily(old[day], day)
                store.rememberLevel(key, level, "archive:$day")
                store.markPlayed(day, old[day])
                assertEquals("$language filled $day", level.words.flatMap { it.cells() }.toSet(),
                    store.progress(key, level).revealed)
                assertEquals((day + 1) * 100L, store.result(key)!!.seconds)
            }
            // Opening another tier of a 0.6.5 day keeps the old tier's state and the day counts.
            store.markPlayed(6, Tier.EASY)
            assertEquals(true, store.openedDaily(6, old[6]))
            assertEquals(true, store.openedDaily(6, Tier.EASY))
            assertEquals("$language after opens", expected, numbers())
        }
    }
}
