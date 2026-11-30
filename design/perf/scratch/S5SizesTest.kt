package com.miklushov.wordwisp.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.*
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class S5SizesTest {
    @Test fun sizes() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val engine = context.motionEngine()
        val prefs = context.getSharedPreferences("s5sizes", Context.MODE_PRIVATE)
        val store = ProgressStore(prefs)
        val sb = StringBuilder()
        // A year of Dailies: cached level + finished progress + result.
        val t0 = System.nanoTime()
        for (day in 0 until 365) {
            val level = engine.daily(day)
            val key = "daily:$day"
            store.rememberLevel(key, level)
            val progress = GameProgress(level.words.flatMap { it.cells() }.toSet(), bonus = listOf("ABC", "DEFG"), inputDate = dailyDate(day), dailyEligible = true)
            store.saveProgress(key, progress, key, 123_000)
            store.finish(key, day, dailyDate(day), progress, 123_000)
        }
        val yearChars = prefs.all.entries.sumOf { (k, v) -> k.length + v.toString().length + 20 }
        sb.append("[sizes] one year of Dailies: ${prefs.all.size} keys, ~$yearChars chars of XML payload\n")
        // Bloom run after N stages with every grid word found.
        var run = BloomRun.start(engine, 7, 0)
        var now = 0L
        for (stage in 1..60) {
            for (w in run.stage.words.map { it.word }) { now += 500; run = run.submit(engine, w, now).first }
            if (stage in setOf(1, 10, 20, 40, 60)) {
                val save = BloomSave(run, Stamp(now, now, 1))
                runBlocking { store.saveBloom(save, false, null) }
                val payload = prefs.getString("bloom-run", null)?.length ?: -1
                // Time the JSON+prefs write path on the JVM.
                val t = System.nanoTime(); repeat(50) { runBlocking { store.saveBloom(save.copy(stamp = Stamp(now + it, now + it, 1)), false, null) } }
                val ms = (System.nanoTime() - t) / 50e6
                sb.append("[sizes] bloom stage ${run.stage.stage}: payload $payload chars, used ${run.stage.used.size}, found ${run.found.size}; saveBloom %.2f ms (JVM, Robolectric)\n".format(ms))
            }
        }
        File("/home/admin/toolchain/tmp/s5/sizes.txt").writeText(sb.toString())
    }
}
