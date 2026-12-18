@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
package com.miklushov.wordwisp.ui

import android.content.SharedPreferences
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import android.content.res.AssetManager
import org.robolectric.annotation.*
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowArscAssetManager14
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class F34BloomTest {
    private val time = mutableLongStateOf(123)
    private val mounted = Mounted()
    private lateinit var store: ProgressStore
    private lateinit var prefs: SharedPreferences
    private var visit by mutableIntStateOf(0)
    private fun read() = runBlocking {
        withTimeout(5000) {
            var save = store.bloom()
            while (save == null) {
                delay(1)
                save = store.bloom()
            }
            save
        }
    }
    private fun mountedSave() = try { mounted.save() } catch (_: NoSuchElementException) { null }
    private fun start(yo: Boolean = true) = BloomRun.start(if (yo) yoRu else ru, 77, 123).copy(score = 35)
    private fun save(run: BloomRun, confirmed: Boolean = false) {
        runBlocking { store.saveBloom(BloomSave(run, Stamp(123, 123, 1)), false, null) }
        if (confirmed) prefs.edit().putString("ru:bloom-confirmed", prefs.getString("ru:bloom-run", null))
            .remove("ru:bloom-run").apply()
    }
    private fun window(body: AndroidComposeUiTest<androidx.activity.ComponentActivity>.() -> Unit) = f101Window {
        prefs = it
        prefs.edit().putString(LANGUAGE_KEY, "ru").putBoolean("yo", false).apply()
        store = ProgressStore(prefs, "ru")
        body()
    }
    private fun ComposeUiTest.open(boot: Int? = 1, provider: Engines? = engines34) {
        setContent {
            mounted.watch()
            key(visit) { WithBloom(store, { time.longValue }, boot, provider) }
        }
    }
    private fun ComposeUiTest.restart() { f101Tap("game-menu"); f101Tap("menu-restart") }
    private fun rejected() {
        var trace: Trace? = null
        var hint: Pair<Boolean, Boolean>? = null
        mounted.word(mounted.level().words.first().word) { trace = it }
        mounted.hint(mounted.level().words.first().cells().first()) { opened, cleared -> hint = opened to cleared }
        assertEquals(Trace.None, trace)
        assertEquals(false to false, hint)
    }

    @Test fun paidHintClearsSavedYo() = clear(false)
    @Test fun paidHintClearsConfirmedYo() = clear(true)
    @Test fun foldedConfirmedKeepsPaidHint() = clear(true, false)
    private fun clear(confirmed: Boolean, yo: Boolean = true) = window {
        val engine = if (yo) yoRu else ru
        val base = BloomRun.start(engine, 123, 123)
        val partial = base.stage.words.dropLast(1).fold(base) { r, slot -> r.submit(engine, slot.word, 123).first }
        val opened = partial.solved.flatMap { partial.stage.words[it].cells() }
        val cells = partial.stage.words.last().cells() - opened.toSet()
        val run = cells.dropLast(1).fold(partial) { r, cell -> r.hint(engine, cell, 123).first }
        val expected = run.hint(engine, cells.last(), 123)
        check(expected.second.cleared && run.hinted.isNotEmpty()) { "Bad hint fixture $run" }
        save(run, confirmed)
        prefs.edit().putBoolean("yo", !yo).apply()
        open(provider = if (yo) engines34 else null)
        await34("game")
        assertEquals(run, mounted.save().run)
        var reply: Pair<Boolean, Boolean>? = null
        runOnIdle { mounted.hint(cells.last()) { a, b -> reply = a to b } }
        waitUntil("hint reply", 5000) { reply != null }
        assertEquals(true to true, reply)
        assertEquals(expected.first, read().run)
    }

    @Test fun noProviderCannotPlaySavedYo() = window {
        save(start())
        open(provider = null)
        waitUntil("saved run", 5000) { motionTagExists("game") || motionTagExists("bloom-unavailable") }
        motionTag("bloom-unavailable").assertExists()
        motionTag("game").assertDoesNotExist()
    }

    @Test @Config(sdk = [35], shadows = [MissingYo::class]) fun failedLiveYoDropsCold() = failedLoad(false)
    @Test @Config(sdk = [35], shadows = [MissingYo::class]) fun failedDrainedYoBanksOnce() = failedLoad(true)
    private fun failedLoad(drained: Boolean) = window {
        val run = BloomRun.start(yoRu, 82, 123).copy(score = 35) // азмё
        save(run)
        val bytes = prefs.getString("ru:bloom-run", null)
        MissingYo.attempts.set(0)
        open { name -> EngineAssets.load(app34, name).await().getOrThrow() }
        repeat(2) {
            if (it == 1) runOnIdle { visit++ }
            await34("bloom-unavailable")
            assertEquals(bytes, prefs.getString("ru:bloom-run", null))
            assertEquals(1, MissingYo.attempts.get())
        }
        repeat(2) { prefs.cold(if (drained) 999999 else 124) }
        assertNull(runBlocking { store.bloom() })
        assertEquals(if (drained) listOf(35) else emptyList(), store.bloomScores().map { it.score })
    }

    @Test fun failedRestartFadesAndResumesOld() = window {
        val old = start(false)
        save(old)
        val bytes = prefs.getString("ru:bloom-run", null)
        val gate = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        open { entered.complete(Unit); gate.await(); throw IOException() }
        await34("game")
        try {
            store.choose(true)
            restart()
            waitUntil("restart load", 5000) { entered.isCompleted }
            mainClock.autoAdvance = false
            gate.complete(Unit)
            var overlap = 0
            waitUntil("unavailable after board fade", 5000) {
                mainClock.advanceTimeByFrame()
                val board = motionTagExists("game")
                val error = motionTagExists("bloom-unavailable")
                assertTrue("blank frame", board || error)
                if (error && board) {
                    if (overlap++ == 0) runOnUiThread { rejected() }
                }
                error && !board
            }
            assertTrue("old board disappeared early: $overlap", overlap >= 9)
            mainClock.autoAdvance = true
            assertEquals(bytes, prefs.getString("ru:bloom-run", null))
            assertTrue(store.bloomScores().isEmpty())
            runOnIdle { visit++ }
            await34("game")
            assertEquals(old, read().run)
        } finally { gate.complete(Unit) }
    }

    @Test fun freshWaitsWithBoot() = slow(false, 1)
    @Test fun freshWaitsWithoutBoot() = slow(false, null)
    @Test fun restartRejectsOldTicksWithBoot() = slow(true, 1)
    @Test fun restartRejectsOldTicksWithoutBoot() = slow(true, null)
    private fun slow(restart: Boolean, boot: Int?) = window {
        val gate = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        if (restart) save(start(false))
        prefs.edit().putBoolean("yo", true).apply()
        open(boot) { check(it == "ru-yo"); entered.complete(Unit); gate.await(); yoRu }
        try {
            if (restart) { await34("game"); this.restart() }
            waitUntil("load started", 5000) { entered.isCompleted }
            for (n in 1..3) runOnIdle { time.longValue += 1000 }
            if (restart) runOnIdle {
                rejected()
                val lifecycle = requireNotNull(activity).lifecycle as LifecycleRegistry
                lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
                lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
            }
            runOnIdle { time.longValue += 2000 }
            waitForIdle()
            gate.complete(Unit)
            await34("game")
            waitUntil("fresh board", 5000) { mountedSave()?.run?.seed == 5123L }
            waitForIdle()
            val fresh = BloomSave(BloomRun.start(yoRu, 5123, 5123), Stamp(5123, 5123, boot))
            assertEquals(fresh, read())
            runOnIdle { assertEquals(fresh, mounted.save()); time.longValue += 500 }
            waitUntil("next tick", 5000) { mounted.save().run.at > 5123 }
            assertEquals(fresh.run.advance(5623), mounted.save().run)
        } finally { gate.complete(Unit) }
    }

    @Test fun foldedSurvivesThenAgainUsesYo() = window {
        val old = start(false)
        save(old)
        open()
        await34("game")
        val before = prefs.all
        store.choose(true)
        assertEquals(before - "yo", prefs.all - "yo")
        runOnIdle { visit++ }
        await34("game")
        assertEquals(old, mounted.save().run)
        runOnIdle { time.longValue = 999999 }
        await34("bloom-result")
        assertEquals(listOf(35), store.bloomScores().map { it.score })
        store.choose(false)
        store.choose(true)
        assertEquals(old.seed, read().run.seed)
        f101Tap("bloom-again")
        await34("game")
        assertEquals(BloomRun.start(yoRu, 999999, 999999), read().run)
        assertEquals(listOf(35), store.bloomScores().map { it.score })
    }

    @Test @Config(sdk = [35], shadows = [F110DefinitionAssetShadow::class])
    fun foldedToYoKeepsCard() = fade(false)
    @Test @Config(sdk = [35], shadows = [F110DefinitionAssetShadow::class])
    fun yoToFoldedKeepsCard() = fade(true)

    private fun fade(on: Boolean) = window {
        val old = start(on)
        val next = BloomRun.start(if (on) ru else yoRu, 123, 123)
        save(old)
        prefs.edit().putBoolean("yo", on).apply()
        open()
        await34("game")
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val history = F110DefinitionAssetShadow.opens
        history.clear()
        F110DefinitionAssetShadow.override = {
            entered.countDown()
            check(release.await(15, TimeUnit.SECONDS))
            null
        }
        try {
            runOnIdle { mounted.definitions().show(listOf("небо")) }
            waitUntil("held card", 5000) { entered.count == 0L }
            store.choose(!on)
            mainClock.autoAdvance = false
            f101Tap("game-menu")
            mainClock.advanceTimeBy(500)
            motionTag("menu-restart").performClick()
            var fading = false
            waitUntil("old then new engine", 5000) {
                mainClock.advanceTimeByFrame()
                runOnUiThread {
                    val current = mountedSave()?.run ?: return@runOnUiThread false
                    assertEquals(if (current.seed == old.seed) old else next, current)
                    assertEquals(current.yo, mounted.engine().yo)
                    if (current.seed == old.seed && read().run.seed == next.seed) {
                        fading = true
                        release.countDown()
                    }
                    current.seed == next.seed
                }
            }
            assertTrue(fading)
            mainClock.autoAdvance = true
            waitUntil("old dictionary read", 5000) {
                history.any { it.path == "ru/definitions.bin" && it.wasRead.get() } &&
                    (!on || history.any { it.path == "ru/yo-definitions.bin" && it.wasRead.get() })
            }
            assertEquals(on, history.any { it.path == "ru/yo-definitions.bin" })
            assertTrue(history.any { it.path == "ru/definitions.bin" })
            assertEquals(next, read().run)
        } finally {
            release.countDown()
            F110DefinitionAssetShadow.override = null
        }
    }
}

@Implements(AssetManager::class)
class MissingYo : ShadowArscAssetManager14() {
    @RealObject private lateinit var assets: AssetManager
    @Implementation fun open(name: String, mode: Int): java.io.InputStream {
        if (name == "ru/yo.bin") {
            attempts.incrementAndGet()
            throw IOException(name)
        }
        return Shadow.directlyOn(assets, AssetManager::class.java, "open",
            ClassParameter.from(String::class.java, name), ClassParameter.from(Int::class.javaPrimitiveType, mode))
    }
    companion object { val attempts = java.util.concurrent.atomic.AtomicInteger() }
}
