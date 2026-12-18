@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
package com.miklushov.wordwisp.ui

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.*
import kotlinx.coroutines.*
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class F34SaveTest {
    private val prefs = app34.getSharedPreferences("routing", 0)
    init { resetPrefs() }
    private fun resetPrefs() {
        prefs.edit().clear().currentTestInstall().putString(LANGUAGE_KEY, "ru").putLong(ENDLESS_SALT_KEY, 1).apply()
    }
    private val store get() = ProgressStore(prefs, "ru")

    @Test fun oldLevelsHaveFalseMarkerEvenWithChaos() {
        val json = JSONArray(ru.daily(Tier.MEDIUM, 123).encode(true))
        assertNull(store.marker(first))
        for (n in 11 downTo 9) {
            prefs.edit().putString("ru:level:$first", json.toString()).apply()
            assertEquals("length $n", false, store.marker(first))
            json.remove(n - 1)
        }
    }

    private fun roundTrip(chaos: Boolean, hints: Boolean, yo: Boolean) = runBlocking {
        val engine = if (yo) yoRu else ru
        val base = BloomRun.start(engine, 123, 1, Tier.MEDIUM, chaos)
        val cell = base.stage.words.first().cells().first()
        val save = BloomSave(if (hints && yo) base.hint(engine, cell, 1).first else base, Stamp(1, 1, 1))
        store.saveBloom(save, false, null)
        val json = JSONArray(prefs.getString("ru:bloom-run", null)!!)
        if (!yo) json.put(false).put(JSONArray())
        if (yo) {
            assertEquals(22, json.length())
            assertEquals(chaos, json.getBoolean(19))
            assertEquals(if (hints) "[[${cell.r},${cell.c}]]" else "[]", json.getJSONArray(20).toString())
            assertTrue(json.getBoolean(21))
        }
        // Play filters chaotic runs after decoding.
        val decode = ProgressStore::class.java.getDeclaredMethod("decodeBloom", String::class.java).apply { isAccessible = true }
        for (n in json.length() downTo if (yo) 22 else 18) {
            assertEquals("length $n", save, decode.invoke(store, json.toString()))
            json.remove(n - 1)
        }
    }
    @Test fun legacyBloomDefaultsOff() = roundTrip(false, true, false)
    @Test fun plainYoKeepsPadding() = roundTrip(false, false, true)
    @Test fun paidYoKeepsCells() = roundTrip(false, true, true)
    @Test fun chaoticYoKeepsBothFlags() = roundTrip(true, false, true)

    @Test fun englishIgnoresRussianAnswer() {
        assertNull(store.answer())
        store.choose(true)
        assertEquals(false, ProgressStore(prefs).answer())
        assertEquals("ru-yo", store.dictionary())
        assertEquals("en", ProgressStore(prefs).dictionary())
        assertEquals(true, store.answer())
    }

    private fun restore(yo: Boolean, solved: Boolean) = f101Window { _ ->
        prefs.edit().putBoolean("yo", !yo).apply()
        val engine = if (yo) yoRu else ru
        val level = generateSequence(0) { it + 1 }.map { engine.endless(Tier.MEDIUM, it, 1L, false) }
            .take(500).first { !yo || 'ё' in it.wheel.lowercase() }
        val json = JSONArray(level.encode())
        if (yo) json.put(false).put(true)
        prefs.edit().putString("ru:level:$first", json.toString()).apply()
        val cells = level.words.flatMap { it.cells() }.toSet()
        val progress = GameProgress(if (solved) cells else setOf(cells.first { it !in level.reveal }))
        store.saveProgress(first, progress, first, 1000)
        if (solved) store.finish(first, null, launchDate, progress, 1000)
        fun verify(expected: GameProgress) {
            val restored = store
            assertEquals(level, restored.level(first))
            restored.rememberLevel(first, level, first)
            assertEquals(json.toString(), prefs.raw(first).toString())
            assertEquals(expected, restored.progress(first, level))
            assertEquals(if (solved) GameResult(1) else null, restored.result(first))
        }
        assertEquals(level, store.level(first))
        val restoration = StateRestorationTester(this)
        var visible by mutableStateOf(true)
        restoration.setContent { if (visible) Session(prefs) }
        val page = if (solved) "result" else "game"
        await34(page)
        restoration.emulateSaveAndRestore()
        await34(page)
        verify(progress)
        runOnIdle { visible = false }
        waitForIdle()
        prefs.cold()
        assertEquals("board lost during cleanup", json.toString(), prefs.getString("ru:level:$first", null))
        store.openBoard(first)
        runOnIdle { visible = true }
        await34(page)
        verify(if (solved) progress else GameProgress(level.reveal.toSet()))
        assertFalse(store.stale(first))
    }
    @Test fun shownFoldedDropsOnlyDraft() = restore(false, false)
    @Test fun solvedFoldedKeepsLetters() = restore(false, true)
    @Test fun shownYoDropsOnlyDraft() = restore(true, false)
    @Test fun solvedYoKeepsLetters() = restore(true, true)

    private fun race(on: Boolean, held: Boolean = false, shown: Boolean = false, both: Boolean = false) = runBlocking {
        fun change(value: Boolean) {
            store.choose(value)
            if (both) prefs.edit().putBoolean("chaos", value).apply()
        }
        change(on)
        val n = store.make(engines34, 0)
        store.saveProgress(first, GameProgress(setOf(n.words.first().cells().first())), first, 1)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val prefetch = async(Dispatchers.Default) {
            store.make({ name ->
                entered.complete(Unit)
                if (held) release.await()
                engines34(name)
            }, 1)
        }
        try {
            if (held) withTimeout(10000) { entered.await() }
            else if (shown) {
                store.rememberLevel(second, prefetch.await(), second)
                prefs.edit().remove("ru:elapsed:$second").apply()
            } else prefetch.await()
            change(!on)
            assertEquals(n, store.make({ error("replaced started board") }, 0))
            assertEquals(on, store.marker(first))
            if (on) {
                assertEquals(both, prefs.raw(first).getBoolean(10))
                assertTrue(prefs.raw(first).getBoolean(11))
            }
            assertEquals(0, store.endlessIndex(Tier.MEDIUM))
            store.advance(Tier.MEDIUM, 0, first)
            val next = async(start = CoroutineStart.UNDISPATCHED) { store.make(engines34, 1) }
            if (held) withTimeout(10000) {
                while (!waitingForDraft()) {
                    check(!next.isCompleted) { "opener bypassed held prefetch" }
                    yield()
                }
            }
            release.complete(Unit)
            val expected = if (shown) on else !on
            val chaos = expected && both
            val board = next.await()
            assertEquals((if (expected) yoRu else ru).endless(Tier.MEDIUM, 1, 1L, chaos), board)
            assertEquals(expected, store.marker(second))
            assertEquals(chaos, prefs.raw(second).optBoolean(10))
            assertEquals(1, store.endlessIndex(Tier.MEDIUM))
        } finally { release.complete(Unit) }
    }
    @Test fun discardFoldedDraft() = race(false)
    @Test fun discardYoDraft() = race(true)
    @Test fun lateFoldedPrefetchCannotWin() = race(false, held = true)
    @Test fun lateYoPrefetchCannotWin() = race(true, held = true)
    @Test fun keepShownFolded() = race(false, shown = true)
    @Test fun keepShownYo() = race(true, shown = true)
    @Test fun bothSwitchesRemakeDraft() {
        org.junit.Assume.assumeTrue(BuildConfig.CHAOS)
        race(false, both = true)
        resetPrefs()
        race(true, both = true)
    }
}
