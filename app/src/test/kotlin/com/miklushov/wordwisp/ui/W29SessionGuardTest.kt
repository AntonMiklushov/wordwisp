package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.SharedPreferences
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.readEngine
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class W29SessionGuardTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val started = Stamp(1_800_000_000_000, 10_000, 1)
    private val expired = started.copy(wall = started.wall + 160_000, mono = started.mono + 160_000)

    @Test fun coldCloseRetriesTheBoardWipeAfterAFailedCommit() {
        val board = FailingCommit(prefs("board"))
        val bloom = prefs("bloom")
        board.edit().putString("active-board", "daily:0").putLong("elapsed:daily:0", 75_000).apply()
        val original = board.all

        ProgressStore.closeSession(board, bloom, "en") { expired }
        assertEquals(original, board.all)

        board.fail = false
        ProgressStore.closeSession(board, bloom, "en") { expired }
        assertFalse(board.contains("active-board"))
        assertFalse(board.contains("elapsed:daily:0"))
    }

    @Test fun coldCloseKeepsLegacyBloomUntilTheDestinationCommitSucceeds() = runBlocking {
        val board = prefs("board")
        val bloom = FailingCommit(prefs("bloom"))
        val original = seedBloom(board)
        val top = """[[500,"2026-12-01"]]"""
        board.edit().putString("bloom-top", top).apply()

        ProgressStore.closeSession(board, bloom, "en") { expired }
        assertEquals(original, ProgressStore(board).bloom())
        assertEquals(top, board.getString("bloom-top", null))
        assertEquals(emptyMap<String, Any>(), bloom.all)

        bloom.fail = false
        repeat(2) { ProgressStore.closeSession(board, bloom, "en") { expired } }
        assertFalse(board.contains("bloom-run"))
        assertFalse(board.contains("bloom-top"))
        assertFalse(bloom.contains("bloom-run"))
        assertEquals(listOf(500, 180), ProgressStore(board, bloomPrefs = bloom).bloomScores().map { it.score })
    }

    @Test fun coldRetryKeepsBothLanguagesTierScoresAndRecordsExpiredRunOnce() = runBlocking {
        val board = prefs("tier-board")
        val bloom = FailingCommit(prefs("tier-bloom"))
        val scoreKeys = listOf("", "ru:").flatMap { prefix ->
            listOf("", ":easy", ":hard", ":expert").map { suffix -> "${prefix}bloom-top$suffix" }
        }
        val scores = scoreKeys.mapIndexed { index, key ->
            key to """[[${500 + index},"2026-12-02"],[${300 + index},"2026-12-01"]]"""
        }.toMap()
        val run = BloomRun.start(app.assets.readEngine("ru"), 30, started.wall).copy(hp = 0.1, score = 180)
        checkNotNull(ProgressStore(board, "ru").saveBloom(BloomSave(run, started), false, null))
        val runKey = "ru:bloom-run"
        // Seed a D2 save even when running this oracle against pre-D2 code.
        val checkpoint = JSONArray(board.getString(runKey, null)).put(18, "HARD").toString()
        val source = scores + (runKey to checkpoint)
        check(board.edit().apply { source.forEach { (key, value) -> putString(key, value) } }.commit())

        ProgressStore.closeSession(board, bloom, "ru") { expired }
        assertEquals("Failed destination commit must leave the entire source available for retry", source, board.all)
        assertEquals("Failed destination commit must leave no migrated keys", emptyMap<String, Any>(), bloom.all)

        val scoreDay = Instant.ofEpochMilli(started.wall).atZone(ZoneId.systemDefault()).toLocalDate()
        val runScoreKey = "ru:bloom-top:hard"
        val expected = scores + (runScoreKey to (scores.getValue(runScoreKey).dropLast(1) + """,[180,"$scoreDay"]]"""))
        bloom.fail = false
        repeat(2) { close ->
            ProgressStore.closeSession(board, bloom, "ru") { expired }
            assertEquals("Cold close ${close + 1} must keep each list and bank one score in Russian Hard",
                expected, bloom.all.filterKeys { "bloom-top" in it })
            for (file in listOf(board, bloom)) {
                assertFalse(file.contains(runKey))
                assertFalse(file.contains("ru:bloom-confirmed"))
            }
            assertEquals("Migrated score keys must be absent from the board file", emptySet<String>(),
                board.all.keys.filter { "bloom-top" in it }.toSet())
        }
    }

    @Test fun failedBloomEndPreservesTheRunAndHistoryForStatsAndStartOver() = runBlocking {
        for (abandon in listOf(false, true)) {
            val prefs = prefs("end-$abandon")
            val original = seedBloom(prefs)
            val bloom = FailingCommit(prefs)
            val store = ProgressStore(bloom)
            val before = prefs.all
            val clock = { if (abandon) started else expired }
            val visible = original.takeIf { abandon }

            store.endBloom(clock, visible, abandon)
            assertEquals(before, prefs.all)
            assertEquals(original, store.bloom())

            bloom.fail = false
            store.endBloom(clock, visible, abandon)
            assertEquals(listOf(180), store.bloomScores().map { it.score })
            if (abandon) assertNull(store.bloom())
            else assertEquals(expired.wall - 10_000, store.bloom()?.run?.ended)
        }
    }

    private fun prefs(name: String) = app.getSharedPreferences(name, Context.MODE_PRIVATE)

    private suspend fun seedBloom(prefs: SharedPreferences): BloomSave {
        val run = BloomRun.start(app.assets.readEngine("en"), 29, started.wall).copy(score = 180)
        return checkNotNull(ProgressStore(prefs).saveBloom(BloomSave(run, started), false, null))
    }

    private class FailingCommit(private val prefs: SharedPreferences) : SharedPreferences by prefs {
        var fail = true

        override fun edit(): SharedPreferences.Editor {
            val editor = prefs.edit()
            return object : SharedPreferences.Editor by editor {
                override fun putString(key: String, value: String?) = apply { editor.putString(key, value) }
                override fun putLong(key: String, value: Long) = apply { editor.putLong(key, value) }
                override fun putBoolean(key: String, value: Boolean) = apply { editor.putBoolean(key, value) }
                override fun remove(key: String) = apply { editor.remove(key) }

                override fun commit(): Boolean {
                    if (!fail) return editor.commit()
                    // Android publishes the in-memory edit before attempting the disk write.
                    editor.apply()
                    return false
                }
            }
        }
    }
}
