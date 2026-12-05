package com.miklushov.wordwisp.ui

import androidx.compose.ui.test.*
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(shadows = [BloomSubmitShadow::class], instrumentedPackages = ["com.miklushov.wordwisp.engine"])
class F111BloomTraceTest {
    @Test fun bloomHasReceivedTheTraceWhileTheFirstCellIsStillEmpty() = f101Window { prefs ->
        val engine = requireNotNull(activity).assets.readEngine("en")
        val start = 1_800_000_000_000L
        setContent { App(engine, prefs, { launchDate }, now = { start }, monotonic = { start }) }
        f101Tap("mode:bloom")
        waitUntilAtLeastOneExists(hasTestTag("wheel"), 5_000, useUnmergedTree = true)
        waitForIdle()

        val words = BloomRun.start(engine, start, start).stage.words
        val first = words.first { word -> word.cells().any { cell -> words.count { cell in it.cells() } == 1 } }
        val firstCell = first.cells().first()
        val tag = "cell:${firstCell.r}:${firstCell.c}"
        val letter = first.word.first().uppercase()
        val gate = BloomSubmitShadow.Gate(first.word)
        BloomSubmitShadow.gate = gate
        try {
            motionTrace(first.word)
            waitUntil("The wheel trace reached BloomRun.submit", 5_000) { gate.entered.count == 0L }
            val cell = motionTag(tag)
            println(assertThrows(AssertionError::class.java) { cell.assertTextEquals(letter) }.message)
            cell.assertTextEquals("")
            motionTag("definition").assertDoesNotExist()
            gate.release.countDown()
            waitUntilAtLeastOneExists(hasTestTag(tag) and hasText(letter), 5_000, useUnmergedTree = true)
            for ((at, expected) in first.cells().zip(first.word.uppercase().toList())) {
                motionTag("cell:${at.r}:${at.c}").assertTextEquals(expected.toString())
            }
            println("The original trace filled ${first.word} after the gate opened")
        } finally {
            gate.release.countDown()
            BloomSubmitShadow.gate = null
        }
    }
}
