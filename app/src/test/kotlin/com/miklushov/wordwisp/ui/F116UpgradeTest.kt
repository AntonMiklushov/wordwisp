package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.engine.GEN_VERSION
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 0.6.5 state in both languages, with interrupted and failing writes of the first start. */
@RunWith(RobolectricTestRunner::class)
class F116UpgradeTest {
    private val app = ApplicationProvider.getApplicationContext<Context>()
    private class Killed : RuntimeException()

    /** Counts commits; [fail] returns false (memory changed anyway), [kill] dies after that write. */
    private class Faulty(val real: SharedPreferences, val count: IntArray, val fail: Int, val kill: Int) :
        SharedPreferences by real {
        override fun edit(): SharedPreferences.Editor = wrap(real.edit())
        private fun wrap(e: SharedPreferences.Editor): SharedPreferences.Editor = object : SharedPreferences.Editor by e {
            override fun putString(k: String?, v: String?) = apply { e.putString(k, v) }
            override fun putStringSet(k: String?, v: MutableSet<String>?) = apply { e.putStringSet(k, v) }
            override fun putInt(k: String?, v: Int) = apply { e.putInt(k, v) }
            override fun putLong(k: String?, v: Long) = apply { e.putLong(k, v) }
            override fun putFloat(k: String?, v: Float) = apply { e.putFloat(k, v) }
            override fun putBoolean(k: String?, v: Boolean) = apply { e.putBoolean(k, v) }
            override fun remove(k: String?) = apply { e.remove(k) }
            override fun clear() = apply { e.clear() }
            override fun commit(): Boolean {
                val n = ++count[0]
                val ok = e.commit()
                if (n == kill) throw Killed()
                return ok && n != fail
            }
        }
    }

    private val old = """["MEDIUM","abcdef","abcdef",[["abc",0,0,0]],[],[],6.0,0,5]"""
    private val live = """[104,[1,"START","имрт",[["ритм",0,0,0],["тир",-1,1,1]],["ритм","тир"],[],["имрт"],["ритм","тир"],30,1],1796256000000,1,0.1,1796256000000,30,["ритм"],[0],1,"ритм",0.1,null,1796256000000,100,[],42,false]"""
    private val progress = """{"revealed":[1],"hinted":[],"bonus":["кот"],"hidden":["ток"],"dailyEligible":false}"""

    private fun seed(legacyBloom: Boolean): Pair<SharedPreferences, SharedPreferences> {
        val board = app.getSharedPreferences("f116", 0)
        val bloom = app.getSharedPreferences("f116-bloom", 0)
        bloom.edit().clear().commit()
        val e = board.edit().clear()
        e.putString("game-language", "ru").putLong("endless-salt", 7).putBoolean("sound", false)
            .putString("theme", "dark").putString("active-board", "daily:2").putString("ru:active-board", "bloom")
        for ((p, tierBase) in listOf("" to 3, "ru:" to 20)) {
            listOf("EASY", "MEDIUM", "HARD", "EXPERT").forEachIndexed { i, t -> e.putInt("${p}index:$t", tierBase + i) }
            for (name in listOf("played", "completed", "clean")) e.putStringSet("${p}daily:$name", setOf("0", "1"))
            // finished, solved Daily; unfinished Daily
            e.putString("${p}result:daily:1", "[13,2]").putString("${p}progress:daily:1", progress)
            e.putString("${p}level:daily:2", old).putString("${p}progress:daily:2", progress).putLong("${p}elapsed:daily:2", 9)
            // solved Endless not left (EASY), unfinished Endless (MEDIUM), prefetched next ones
            val easy = "endless:EASY:$tierBase"
            e.putString("${p}level:$easy", old).putString("${p}progress:$easy", progress).putString("${p}result:$easy", "[5,0]")
            val medium = "endless:MEDIUM:${tierBase + 1}"
            e.putString("${p}level:$medium", old).putString("${p}progress:$medium", progress).putLong("${p}elapsed:$medium", 4)
            e.putString("${p}level:endless:EASY:${tierBase + 1}", old)
            e.putString("${p}level:custom:AAAA", old).putString("${p}progress:custom:AAAA", progress)
            e.putString("${p}custom-editor:fill", "[$old,\"AAAA\"]").putString("${p}custom-editor:shape", "[1,2,3]")
        }
        e.commit()
        (if (legacyBloom) board else bloom).edit().putString("ru:bloom-run", live)
            .putString("ru:bloom-top", """[[275,"2026-12-02"]]""").putString("bloom-top", """[[90,"2026-12-01"]]""").commit()
        return board to bloom
    }

    // The run died long ago, so the first start must record its score exactly once.
    private fun start(board: SharedPreferences, bloom: SharedPreferences) =
        ProgressStore.closeSession(board, bloom, "ru") { Stamp(1796356000000, 100_000_100, 42) }

    private fun image(board: SharedPreferences, bloom: SharedPreferences) =
        board.all.toSortedMap().toString() + (bloom.all - "session-generation").toSortedMap().toString()

    private fun expected(before: Map<String, *>): Map<String, Any?> {
        val out = before.toMutableMap<String, Any?>()
        out["generator"] = GEN_VERSION
        for ((p, base) in listOf("" to 3, "ru:" to 20)) {
            out["${p}index:EASY"] = base + 1
            out.keys.removeAll { k ->
                k.startsWith("${p}level:") || k.startsWith("${p}elapsed:") || k == "${p}active-board" ||
                    k == "${p}custom-editor:fill" || k == "${p}progress:daily:2" || k.startsWith("${p}progress:endless") ||
                    k.startsWith("${p}result:endless") || k.startsWith("${p}progress:custom")
            }
        }
        return out
    }

    @Test fun cleanStartKeepsEverythingAndLaterStartsChangeNothing() {
        for (legacy in listOf(false, true)) {
            val (board, bloom) = seed(legacy)
            val before = board.all.filterKeys { "bloom" !in it }
            start(board, bloom)
            assertEquals(expected(before).toSortedMap().toString(),
                board.all.filterKeys { "bloom" !in it && it != "session-generation" && it != "migrated" }.toSortedMap().toString())
            val ru = bloom.getString("ru:bloom-top", "")!!
            assertEquals(ru, 1, Regex("\\[30,").findAll(ru).count())
            assertEquals(1, Regex("\\[275,").findAll(ru).count())
            assertEquals("""[[90,"2026-12-01"]]""", bloom.getString("bloom-top", null))
            val first = image(board, bloom)
            start(board, bloom)
            start(board, bloom)
            assertEquals(first, image(board, bloom))
        }
    }

    @Test fun killOrFailedCommitAtEveryWriteConverges() {
        for (legacy in listOf(false, true)) {
            val (cleanBoard, cleanBloom) = seed(legacy)
            val count = IntArray(1)
            start(Faulty(cleanBoard, count, 0, 0), Faulty(cleanBloom, count, 0, 0))
            val writes = count[0]
            assertNotEquals(0, writes)
            val clean = image(cleanBoard, cleanBloom)
            for (n in 1..writes) for (killing in listOf(true, false)) {
                val (board, bloom) = seed(legacy)
                val counter = IntArray(1)
                val fail = if (killing) 0 else n
                val kill = if (killing) n else 0
                try { start(Faulty(board, counter, fail, kill), Faulty(bloom, counter, fail, kill)) }
                catch (_: Killed) { }
                assertEquals("fixture reached write $n", true, counter[0] >= n)
                start(board, bloom)
                assertEquals("legacy=$legacy write=$n killed=$killing", clean, image(board, bloom))
            }
        }
    }
}
