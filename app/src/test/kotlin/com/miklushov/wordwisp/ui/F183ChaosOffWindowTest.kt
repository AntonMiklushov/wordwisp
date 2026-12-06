package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.readEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.lang.management.ManagementFactory
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit.SECONDS
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
class F183ChaosOffWindowTest {
    @Test fun switchOffLeavesNoChaoticBoardOrPlayStateInEitherLanguage() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val raw = context.getSharedPreferences("f183-off-window", Context.MODE_PRIVATE)
        check(raw.edit().clear().putBoolean("chaos", true).commit())
        val key = "endless:EASY:3"
        val levels = listOf("en", "ru").associateWith {
            context.assets.readEngine(it).endless(Tier.EASY, 3, 777L, chaotic = true)
        }

        val snapshotTaken = CountDownLatch(1)
        val publishOff = CountDownLatch(1)
        lateinit var off: Thread
        val prefs = object : SharedPreferences by raw {
            override fun getAll(): Map<String, *> {
                val snapshot = raw.all
                if (Thread.currentThread() === off && snapshotTaken.count == 1L) {
                    snapshotTaken.countDown()
                    publishOff.await()
                }
                return snapshot
            }
        }
        val switchOff = FutureTask<Unit> {
            val store = ProgressStore(prefs, "en")
            store.saveSettings(store.settings().copy(chaos = false))
        }
        val writeBoards = FutureTask<Unit> {
            for ((language, level) in levels) {
                val store = ProgressStore(prefs, language)
                val progress = GameProgress(level.reveal.toSet())
                store.rememberLevel(key, level, chaotic = true)
                store.finish(key, null, LocalDate.of(2026, 12, 6), progress, 2000L)
                store.saveElapsed(key, 2000L)
            }
        }
        off = thread(start = false, isDaemon = true, name = "f183-switch-off") { switchOff.run() }
        off.start()
        try {
            check(snapshotTaken.await(15, SECONDS)) { "Switch-off did not take its cleanup snapshot" }
            val writer = thread(isDaemon = true, name = "f183-board-writer") { writeBoards.run() }
            val threads = ManagementFactory.getThreadMXBean()
            val deadline = System.nanoTime() + SECONDS.toNanos(15)
            // A completed write hit the open window. A writer waiting for prefs must run after publication.
            while (!writeBoards.isDone) {
                val waiting = threads.getThreadInfo(writer.id)
                if (waiting?.lockOwnerId == off.id &&
                    waiting.lockInfo?.identityHashCode == System.identityHashCode(prefs)) break
                check(System.nanoTime() < deadline) { "Writer neither finished nor blocked on the prefs monitor" }
                Thread.sleep(1)
            }
        } finally {
            publishOff.countDown()
        }
        switchOff.get(15, SECONDS)
        writeBoards.get(15, SECONDS)

        val stored = raw.all
        assertEquals("Chaos switch after publication", false, stored["chaos"])
        val boardKeys = listOf("", "ru:").flatMap { prefix ->
            listOf("level", "progress", "elapsed", "result").map { "$prefix$it:$key" }
        }
        val leftovers = stored.keys.filter { name ->
            name in boardKeys || name.removePrefix("ru:").startsWith("level:") &&
                (stored[name] as? String)?.endsWith(",true]") == true
        }.sorted()
        val marked = leftovers.filter { (stored[it] as? String)?.endsWith(",true]") == true }
        assertTrue("chaos=false; remaining board keys: $leftovers; marked chaotic: $marked", leftovers.isEmpty())
    }
}
