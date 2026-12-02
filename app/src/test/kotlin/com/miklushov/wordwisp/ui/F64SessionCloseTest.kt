package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ActivityScenario
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.ShareCode
import com.miklushov.wordwisp.engine.Tier
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit.SECONDS
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
class F64SessionCloseTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private fun prefs(name: String) = app.getSharedPreferences(name, Context.MODE_PRIVATE)
    private val boardPrefs get() = prefs(PROGRESS_PREFS)
    private val bloomPrefs get() = prefs("wordwisp-bloom")
    private val store get() = ProgressStore(boardPrefs, "en", bloomPrefs)

    @Test fun coldStartRecoversADailySolvedBeforeTheResultWrite() = runEmptyComposeUiTest {
        val today = launchDate.plusDays(1)
        val wall = today.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        check(SystemClock.setCurrentTimeMillis(wall))
        returningPlayer()
        val level = app.assets.readEngine("en").daily(1)
        val key = "daily:1"
        store.rememberLevel(key, level, key)
        store.markPlayed(1)
        val solved = GameProgress(level.words.flatMap(Placed::cells).toSet(), inputDate = today, dailyEligible = true)
        store.saveProgress(key, solved, key, 37_000)
        store.saveElapsed(key, 37_000)
        // The final cell and timer are durable. The process dies before finish() writes the result and streak.
        check(boardPrefs.edit().putString("f64-durable-prefix", "last cell").commit())
        assertNull(store.result(key))

        ActivityScenario.launch(MainActivity::class.java).use {
            waitUntilAtLeastOneExists(hasTestTag("home-screen"), timeoutMillis = 10_000)
            onNodeWithTag("daily", useUnmergedTree = true).performClick()
            waitUntilAtLeastOneExists(hasTestTag("game-menu") or hasTestTag("result"), timeoutMillis = 10_000)
            assertEquals("A Daily solved before the kill keeps its result", GameResult(37, 1), store.result(key))
            assertEquals("The solve earns a clean streak", 1, store.history(today).first.clean)
        }
    }

    @Test fun coldStartRecordsTwoDifferentBloomRunsWithEqualScoresOnTheSameDate() = runBlocking {
        val first = bloomSave(seed = 641).ended()
        checkNotNull(store.saveBloom(first, record = true, confirmed = null))
        store.clearBloom()
        val next = bloomSave(seed = 642)
        checkNotNull(store.saveBloom(next, record = false, confirmed = null))
        val kill = IllegalStateException("Killed between Bloom confirmation and history writes")
        assertEquals(kill.message,
            runCatching { store.saveBloom(next.ended(), record = true) { throw kill } }.exceptionOrNull()?.message)
        assertEquals(next.run.seed, store.bloom()?.run?.seed)
        assertNotNull(store.bloom()?.run?.ended)

        repeat(2) { close(boardPrefs, bloomPrefs) }
        assertEquals("Two different seeds earned the same score on the same date", listOf(180, 180),
            store.bloomScores().map(BloomScore::score))
        assertFalse(bloomPrefs.contains("bloom-confirmed"))
    }

    @Test fun savedStateRestoreFinishesInterruptedColdBloomCleanup() = runEmptyComposeUiTest {
        returningPlayer()
        val abandoned = bloomSave(seed = 643, wall = System.currentTimeMillis())
        runBlocking { checkNotNull(store.saveBloom(abandoned, record = false, confirmed = null)) }
        check(bloomPrefs.edit().putBoolean("f64-durable-prefix", true).commit())
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val other = prefs("f64-unrelated")
        val writer = FutureTask {
            runBlocking {
                ProgressStore(other).saveBloom(abandoned, record = false) {
                    entered.countDown()
                    check(release.await(15, SECONDS))
                }
            }
        }
        Thread(writer, "f64-bloom-writer").start()
        try {
            check(entered.await(5, SECONDS))
            val old = Robolectric.buildActivity(MainActivity::class.java).setup()
            waitUntilAtLeastOneExists(hasTestTag("home-screen"), timeoutMillis = 5000)
            val saved = Bundle()
            old.pause().stop().saveInstanceState(saved).destroy()
            assertFalse(saved.isEmpty)
            assertTrue(bloomPrefs.contains("bloom-run"))
            // Simulate process death by discarding the process-local cleanup job while the disk image is unchanged.
            val field = MainActivity::class.java.getDeclaredField("sessionClosures").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            val pending = field.get(null) as MutableMap<SharedPreferences, Deferred<Unit>>
            runBlocking { checkNotNull(pending.remove(boardPrefs)).cancelAndJoin() }
            release.countDown()
            writer.get(5, SECONDS)

            Robolectric.buildActivity(MainActivity::class.java).setup(saved).use {
                waitUntilAtLeastOneExists(hasTestTag("home-screen"), timeoutMillis = 5000)
                onNodeWithTag("mode:bloom", useUnmergedTree = true).performClick()
                waitUntilAtLeastOneExists(hasTestTag("hp"), timeoutMillis = 10_000)
                assertEquals("The abandoned run is recorded after saved-instance restoration", listOf(180),
                    store.bloomScores().map(BloomScore::score))
                assertNotEquals("Bloom opens a new run", abandoned.run.seed, runBlocking { store.bloom()?.run?.seed })
            }
        } finally {
            release.countDown()
            writer.get(5, SECONDS)
        }
    }

    @Test fun atomicBoardWritesKeepCompletedDataAcrossColdStart() = runBlocking {
        val source = prefs("f64-board-source")
        val sourceStore = ProgressStore(source)
        val date = launchDate.plusDays(1)
        val engine = app.assets.readEngine("en")
        val level = engine.daily(1)
        val daily = "daily:1"
        val endless = "endless:EASY:0"
        val custom = "custom:${ShareCode.encode(level.words.flatMap(Placed::cells).toSet(), seed = 64)}"
        val solved = GameProgress(level.words.flatMap(Placed::cells).toSet(), inputDate = date, dailyEligible = true)
        val partial = GameProgress(level.reveal.toSet(), bonus = listOf("EXAMPLE"))
        fun endlessLevel() = checkNotNull(sourceStore.level(endless))
        fun endlessProgress() = GameProgress(endlessLevel().words.flatMap(Placed::cells).toSet())
        val steps = listOf<Pair<String, suspend () -> Unit>>(
            "remember level" to { sourceStore.rememberLevel(daily, level, daily) },
            "mark played" to { sourceStore.markPlayed(1) },
            "save progress" to { sourceStore.saveProgress(daily, partial, daily, 10_000) },
            "save elapsed" to { sourceStore.saveElapsed(daily, 12_000) },
            "restart" to { sourceStore.restartBoard(daily) },
            "save final Daily progress" to { sourceStore.saveProgress(daily, solved, daily, 20_000) },
            "save final Daily elapsed" to { sourceStore.saveElapsed(daily, 20_000) },
            "finish Daily" to { sourceStore.finish(daily, 1, date, solved, 20_000) },
            "install salt before draft" to { check(source.edit().putLong(ENDLESS_SALT_KEY, 64L).commit()) },
            "prefetch Endless" to { sourceStore.endless(engine, Tier.EASY, 0) },
            "open Endless" to { sourceStore.rememberLevel(endless, endlessLevel(), endless) },
            "save final Endless progress" to { sourceStore.saveProgress(endless, endlessProgress(), endless, 20_000) },
            "save final Endless elapsed" to { sourceStore.saveElapsed(endless, 20_000) },
            "finish Endless" to { sourceStore.finish(endless, null, date, endlessProgress(), 20_000) },
            "advance Endless" to { sourceStore.advance(Tier.EASY, 0, endless) },
            "close board" to { sourceStore.closeBoard() },
            "prefetch next Endless" to { sourceStore.endless(engine, Tier.EASY, 1) },
            "open next Endless" to {
                val next = "endless:EASY:1"
                sourceStore.rememberLevel(next, checkNotNull(sourceStore.level(next)), next)
            },
            "save Custom definition" to { sourceStore.rememberLevel(custom, level) },
            "open Custom" to { sourceStore.rememberLevel(custom, level, custom) },
            "save Custom progress" to { sourceStore.saveProgress(custom, partial, custom, 5_000) },
        )
        for ((i, step) in steps.withIndex()) {
            val (phase, write) = step
            write()
            val disk = source.all.toMap()
            val restored = prefs("f64-board-cut-$i")
            copyPrefs(disk, restored)
            close(restored, restored)
            val protected = disk.filterKeys { key ->
                key != "active-board" && !key.startsWith("elapsed:") &&
                    (!key.startsWith("progress:") || "result:${key.removePrefix("progress:")}" in disk)
            }
            assertEquals("Durable data after $phase", protected, restored.all.filterKeys { it in protected })
            assertFalse("Active route after $phase", restored.contains("active-board"))
            assertFalse("Elapsed state after $phase", restored.all.keys.any { it.startsWith("elapsed:") })
            val partialKey = when (phase) {
                "save progress", "save elapsed" -> daily
                "save Custom progress" -> custom
                else -> null
            }
            if (partialKey != null) assertFalse("Unfinished progress after $phase", restored.contains("progress:$partialKey"))
        }
    }

    @Test fun bloomWriteCutsRecordActiveRunsOnceAcrossMigrationAndRestart() = runBlocking {
        val source = prefs("f64-bloom-source")
        val sourceStore = ProgressStore(source)
        val active = bloomSave(seed = 644)
        suspend fun recover(label: String, board: Map<String, *>, bloom: Map<String, *>, expected: List<Int>) {
            val boardFile = prefs("f64-bloom-board-$label")
            val bloomFile = prefs("f64-bloom-store-$label")
            copyPrefs(board, boardFile)
            copyPrefs(bloom, bloomFile)
            repeat(2) { close(boardFile, bloomFile) }
            assertEquals("Bloom history after $label", expected,
                ProgressStore(boardFile, "en", bloomFile).bloomScores().map(BloomScore::score))
            assertFalse("Transient confirmation after $label", bloomFile.contains("bloom-confirmed"))
        }

        recover("before-write", emptyMap<String, Any>(), emptyMap<String, Any>(), emptyList())
        recover("after-open-route-before-run", mapOf("active-board" to "bloom"), emptyMap<String, Any>(), emptyList())
        checkNotNull(sourceStore.saveBloom(active, record = false, confirmed = null))
        val legacy = source.all.toMap()
        val migrated = legacy + ("migrated" to true)
        recover("before-migration", legacy, emptyMap<String, Any>(), listOf(180))
        recover("after-migration-copy", legacy, migrated, listOf(180))
        recover("after-migration-removal", emptyMap<String, Any>(), migrated, listOf(180))

        val updated = active.copy(run = active.run.copy(score = 190))
        val kill = IllegalStateException("Killed after word confirmation")
        assertEquals(kill.message,
            runCatching { sourceStore.saveBloom(updated, record = false) { throw kill } }.exceptionOrNull()?.message)
        recover("after-word-confirmation", emptyMap<String, Any>(), source.all, listOf(190))
        checkNotNull(sourceStore.saveBloom(updated, record = false, confirmed = null))
        recover("after-word-snapshot", emptyMap<String, Any>(), source.all, listOf(190))
        val left = updated.copy(run = updated.run.advance(updated.run.at + 1000))
        sourceStore.leaveBloom(left)
        assertEquals(left, sourceStore.bloom())
        recover("after-leave-checkpoint", emptyMap<String, Any>(), source.all, listOf(190))

        checkNotNull(sourceStore.saveBloom(updated.ended(), record = true, confirmed = null))
        recover("after-death-and-record", emptyMap<String, Any>(), source.all, listOf(190))
        recover("after-result-route-removal", emptyMap<String, Any>(), source.all, listOf(190))
        sourceStore.clearBloom()
        recover("after-result-snapshot-removal", mapOf("active-board" to "bloom"), source.all, listOf(190))
        recover("after-result-dismiss", emptyMap<String, Any>(), source.all, listOf(190))

        checkNotNull(sourceStore.saveBloom(active, record = false, confirmed = null))
        sourceStore.endBloom({ active.stamp }, active)
        recover("after-restart-consumes", emptyMap<String, Any>(), source.all, listOf(190, 180))
        val fresh = bloomSave(seed = 645).let { it.copy(run = it.run.copy(score = 0)) }
        checkNotNull(sourceStore.saveBloom(fresh, record = false, confirmed = null))
        recover("after-restart-saves-new-run", emptyMap<String, Any>(), source.all, listOf(190, 180, 0))

        val russian = ProgressStore(source, "ru")
        val ruRun = BloomRun.start(app.assets.readEngine("ru"), 646, active.stamp.wall).copy(score = 170)
        checkNotNull(russian.saveBloom(BloomSave(ruRun, active.stamp), record = false, confirmed = null))
        sourceStore.endBloom({ fresh.stamp })
        recover("after-English-cleanup-before-Russian", emptyMap<String, Any>(), source.all, listOf(190, 180, 0))
        val resumedFile = prefs("f64-bloom-store-after-English-cleanup-before-Russian")
        assertEquals(listOf(170), ProgressStore(resumedFile, "ru").bloomScores().map(BloomScore::score))
        assertFalse(resumedFile.contains("ru:bloom-run"))
    }

    @Test
    @Config(qualifiers = "ru-w240dp-h640dp-port-notnight-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun menuActionsHaveReadableLabelsInNarrowRussianSplitScreen() {
        val fontScale = RuntimeEnvironment.getFontScale()
        try {
            RuntimeEnvironment.setFontScale(2f)
            runEmptyComposeUiTest {
                returningPlayer("ru")
                ProgressStore(boardPrefs, "ru", bloomPrefs).openBoard("daily:1")
                Robolectric.buildActivity(MainActivity::class.java).setup(Bundle()).use { activity ->
                    assertEquals(240, activity.get().window.decorView.width)
                    assertEquals(2f, activity.get().resources.configuration.fontScale, .001f)
                    waitUntilAtLeastOneExists(hasTestTag("game-menu"), timeoutMillis = 5000)
                    onNodeWithTag("game-menu", useUnmergedTree = true).performClick()
                    val clipped = mutableListOf<String>()
                    for (tag in listOf("menu-continue", "menu-restart", "menu-home")) {
                        val layouts = mutableListOf<TextLayoutResult>()
                        onNodeWithTag(tag, useUnmergedTree = true)
                            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                        val layout = layouts.single()
                        if (layout.hasVisualOverflow) clipped += layout.layoutInput.text.text
                    }
                    assertEquals("Menu labels clipped at 240dp and 200% font", emptyList<String>(), clipped)
                }
            }
        } finally {
            RuntimeEnvironment.setFontScale(fontScale)
        }
    }

    private fun returningPlayer(language: String = "en") {
        check(boardPrefs.edit().putString(LANGUAGE_KEY, language).putBoolean("tutorial-done", true)
            .putBoolean("sound", false).putBoolean("haptics", false).commit())
    }

    private fun bloomSave(seed: Long, wall: Long = launchDate.atTime(12, 0)
        .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()): BloomSave {
        val run = BloomRun.start(app.assets.readEngine("en"), seed, wall).copy(score = 180)
        return BloomSave(run, Stamp(wall, SystemClock.elapsedRealtime(), null))
    }

    private fun BloomSave.ended() = copy(run = run.copy(hp = 0.0, ended = run.at))

    private suspend fun close(board: SharedPreferences, bloom: SharedPreferences) {
        ProgressStore.closeSession(board, bloom, "en") {
            Stamp(launchDate.atTime(12, 1).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), 60_000L, null)
        }.await()
    }

    private fun copyPrefs(source: Map<String, *>, target: SharedPreferences) {
        val edit = target.edit()
        for ((key, value) in source) when (value) {
            is String -> edit.putString(key, value)
            is Int -> edit.putInt(key, value)
            is Long -> edit.putLong(key, value)
            is Boolean -> edit.putBoolean(key, value)
            is Set<*> -> edit.putStringSet(key, value.filterIsInstance<String>().toSet())
            else -> error("Unexpected preference $key")
        }
        check(edit.commit())
    }
}
