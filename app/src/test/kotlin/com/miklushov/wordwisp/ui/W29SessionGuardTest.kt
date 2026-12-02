package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.SharedPreferences
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.readEngine
import kotlinx.coroutines.runBlocking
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
