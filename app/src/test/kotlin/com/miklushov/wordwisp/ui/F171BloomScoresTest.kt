package com.miklushov.wordwisp.ui

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.readEngine
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class F171BloomScoresTest {
    @Test fun englishStatsShowsHardHistoryWithHardSelected() = statsShowsHardHistory("en")

    @Test fun russianStatsShowsHardHistoryWithHardSelected() = statsShowsHardHistory("ru")

    private fun statsShowsHardHistory(language: String) = f101Window(F101Window(390, 844, 1f, language)) { prefs ->
        val store = ProgressStore(prefs, language)
        val engine = requireNotNull(activity).assets.readEngine(language)
        val stamp = Stamp(1796241600000L, 100L, null)
        runBlocking {
            for ((tier, score) in listOf(Tier.MEDIUM to 91, Tier.HARD to 311)) {
                val run = BloomRun.start(engine, 104, stamp.wall, tier)
                    .copy(score = score, hp = 0.0, ended = stamp.wall)
                checkNotNull(store.saveBloom(BloomSave(run, stamp), record = true, confirmed = null))
            }
        }
        assertEquals(listOf(311), store.bloomScores(Tier.HARD).map { it.score })
        f101App(prefs)
        f101SelectTier(Tier.HARD)
        f101Tap("stats")
        waitUntil("Stats displays Bloom history", 10_000) { motionTagExists("stats-chart:bloom") }
        val description = motionTag("stats-chart:bloom").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
        val chart = description.substringAfter(". ").split(", ").mapNotNull(String::toIntOrNull).filter { it > 0 }
        assertEquals("$language Stats with Hard selected should show Hard Bloom history ($description)", listOf(311), chart)
    }

    @Test fun coldCloseBanksOnlyRunsThatExpiredAtTheirOwnTierInBothLanguages() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val stamp = Stamp(1796241600000L, 100L, 1)
        val later = stamp.copy(wall = stamp.wall + 130_000L, mono = stamp.mono + 130_000L)
        for (language in listOf("en", "ru")) for (tier in listOf(Tier.EASY, Tier.HARD)) {
            val board = context.getSharedPreferences("f171-cold-board-$language-$tier", Context.MODE_PRIVATE)
            val bloom = context.getSharedPreferences("f171-cold-bloom-$language-$tier", Context.MODE_PRIVATE)
            val engine = context.assets.readEngine(language)
            val run = BloomRun.start(engine, 104, stamp.wall, tier).copy(score = 311)
            checkNotNull(ProgressStore(board, language).saveBloom(BloomSave(run, stamp), false, null))
            repeat(2) { ProgressStore.closeSession(board, bloom, language) { later } }
            val store = ProgressStore(board, language, bloom)
            for (boardTier in Tier.entries) {
                val expected = if (tier == Tier.HARD && boardTier == tier) listOf(311) else emptyList()
                assertEquals("$language $tier after 130 closed seconds, board $boardTier", expected,
                    store.bloomScores(boardTier).map { it.score })
            }
        }
    }

    @Test fun invalidSavedTierDoesNotBecomeAResultAtAnotherTier() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val stamp = Stamp(1796241600000L, 100L, 1)
        val later = stamp.copy(wall = stamp.wall + 300_000L, mono = stamp.mono + 300_000L)
        for (language in listOf("en", "ru")) {
            val prefs = context.getSharedPreferences("f171-invalid-$language", Context.MODE_PRIVATE)
            val store = ProgressStore(prefs, language)
            val run = BloomRun.start(context.assets.readEngine(language), 104, stamp.wall, Tier.HARD).copy(score = 311)
            checkNotNull(store.saveBloom(BloomSave(run, stamp), false, null))
            val key = if (language == "en") "bloom-run" else "ru:bloom-run"
            val raw = requireNotNull(prefs.getString(key, null))
            for (invalid in listOf("UNKNOWN", 1, JSONObject.NULL)) {
                val bad = JSONArray(raw).put(18, invalid).toString()
                check(prefs.edit().putString(key, bad).commit())
                assertNull("$language must reject explicit invalid tier $invalid", store.bloom())
                ProgressStore.closeSession(prefs, prefs, language) { later }
                for (tier in Tier.entries) assertEquals("$language $tier after invalid $invalid", emptyList<Int>(),
                    store.bloomScores(tier).map { it.score })
            }
        }
    }
}
