package com.miklushov.wordwisp.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.BloomRun
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Bloom answers a submitted word after the release; that beat alone must answer a tap that also closes a card. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], instrumentedPackages = ["com.miklushov.wordwisp.ui"], shadows = [F200ClickPlayer::class])
class F202DeferredSubmitTest {
    @Test fun bloomSubmitWithCardGivesOnlyTheWordsBeat() = f101Window { prefs ->
        val wall = 1796256000000L
        val engine = requireNotNull(activity).assets.readEngine("en")
        val start = BloomRun.start(engine, 0, wall)
        val (run, _) = start.submit(engine, start.stage.words[0].word, wall)
        val next = run.stage.words[1].word
        val store = ProgressStore(prefs)
        store.openBoard("bloom")
        runBlocking { store.saveBloom(BloomSave(run, Stamp(wall, 0, null)), false, null) }
        check(prefs.edit().putBoolean("sound", true).putBoolean("tapMode", true).commit())
        setContent { App(engine, prefs, { launchDate }, { wall }, { 0L }, { null }) }
        waitUntil("board ready", 10_000) { motionTagExists("wheel") }
        fun tap(tag: String) {
            motionTag(tag).performTouchInput { click() }
            waitForIdle()
        }
        val letters = run.stage.wheel.indices.map { slot ->
            motionTag("letter:$slot").fetchSemanticsNode().config[SemanticsProperties.Text].single().text.lowercase()
        }
        val used = mutableSetOf<Int>()
        next.forEach { char ->
            val slot = letters.indices.first { it !in used && letters[it] == char.toString() }
            used += slot
            tap("letter:$slot")
        }
        val cell = run.stage.words[0].cells().first()
        tap("cell:${cell.r}:${cell.c}")
        waitUntil("definition displayed", 5_000) { motionTagExists("definition-text") }
        F200ClickPlayer.requests.clear()
        tap("submit")
        waitUntil("the word's beat", 5_000) { F200ClickPlayer.requests.isNotEmpty() }
        mainClock.advanceTimeBy(500)
        waitForIdle()
        motionTag("definition").assertDoesNotExist()
        // The word is the last of its stage, so the new stage chimes too.
        assertEquals(listOf(Beat.Grid to 0, Beat.Stage to 0), F200ClickPlayer.requests.toList())
    }
}
