package com.miklushov.wordwisp.ui

import android.view.Display
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDisplayManager

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], shadows = [F111DefinitionReadShadow::class])
class F111PendingDefinitionTest {
    private val stone = Placed("stone", 0, 0, 0)
    private val tone = Placed("tone", 0, 1, 1)
    private val net = Placed("net", 0, 3, 1)
    private val level = Level(Tier.MEDIUM, "stone", "stone", listOf(stone, tone, net),
        emptyList(), emptyList(), 0.0, 0, 0)

    @Test fun secondTapCancelsPendingCard() = withPendingCard { _, _ -> firstCell().performTouchInput { click() } }

    @Test fun backCancelsPendingCard() = withPendingCard { _, _ ->
        val host = requireNotNull(activity)
        runOnUiThread { host.onBackPressedDispatcher.onBackPressed() }
        firstCell().assertIsDisplayed()
    }

    @Test fun traceDownCancelsPendingCardAndKeepsAllItsLetters() = withPendingCard { board, gate ->
        val points = motionTracePoints("net")
        val wheel = motionTag("wheel")
        wheel.performTouchInput { down(points.first()) }
        releaseAndCheckAbsent(gate)
        wheel.performTouchInput {
            points.drop(1).forEach { moveTo(it) }
            up()
        }
        assertEquals(listOf("NET"), runOnUiThread { board.submitted.toList() })
    }

    @Test fun resizingTheWindowCancelsPendingCard() = withPendingCard(finalWidth = 342) { board, _ ->
        val host = requireNotNull(activity)
        val game = motionTag("pending-board")
        val before = game.fetchSemanticsNode().size
        runOnUiThread {
            ShadowDisplayManager.changeDisplay(Display.DEFAULT_DISPLAY, "w342dp-h844dp-port-mdpi")
            host.window.setLayout(342, 844)
        }
        repeat(2) { mainClock.advanceTimeByFrame() }
        assertEquals("The board's window width must actually change",
            before.width - 48, game.fetchSemanticsNode().size.width)
        assertEquals("Resize closes the card silently", emptyList<Beat>(), board.beats)
    }

    @Test fun completingTheLevelCancelsPendingCard() = withPendingCard { board, _ ->
        // Deliver the solved progress separately from wheel input so the trace cannot dismiss the card first.
        runOnUiThread { board.progress.value = GameProgress((stone.cells() + tone.cells() + net.cells()).toSet()) }
        repeat(2) { mainClock.advanceTimeByFrame() }
        assertTrue("The level completed while the read was held", runOnUiThread { board.solved })
        assertEquals("Completion alone sounds", listOf(Beat.Win), board.beats)
    }

    @Test fun anotherTapWhileReadingShowsOnlyTheNewWord() = withPendingCard { _, first ->
        val second = F111ReadGate()
        F111DefinitionReadShadow.gate = second
        try {
            motionTag("cell:3:1").assertHasClickAction().performTouchInput { click() }
            releaseAndCheckAbsent(first)
            awaitPendingRead(second)
            releaseRead(second)
            repeat(24) {
                mainClock.advanceTimeByFrame()
                onNode(hasTestTag("definition-word") and hasText("stone"), useUnmergedTree = true).assertDoesNotExist()
            }
            motionTag("definition-word").assertTextEquals("tone")
            motionTag("definition-text").assertTextEquals("A specific pitch")
        } finally {
            second.release.countDown()
        }
    }

    private class Board(initial: GameProgress) {
        val progress = mutableStateOf(initial)
        val submitted = mutableListOf<String>()
        val beats = mutableListOf<Beat>()
        var solved = false
    }

    private fun withPendingCard(
        finalWidth: Int = 390,
        action: AndroidComposeUiTest<ComponentActivity>.(Board, F111ReadGate) -> Unit,
    ) = f101Window(effectContext = F111ReadGate.ReadJob, finalWidth = finalWidth) {
        val board = Board(GameProgress((stone.cells() + tone.cells()).toSet()))
        setContent {
            CompositionLocalProvider(LocalFeedback provides { beat, _ -> board.beats.add(beat) }) {
                PlayGame(level, Modifier.fillMaxSize().testTag("pending-board"), board.progress,
                    onSolved = { board.solved = true }) { word, _, respond ->
                    board.submitted += word.uppercase()
                    respond(Trace.None)
                }
            }
        }
        waitForIdle()
        waitUntilExactlyOneExists(hasTestTag("cell:0:0") and hasClickAction(), 5_000, useUnmergedTree = true)
        val gate = F111ReadGate()
        F111DefinitionReadShadow.gate = gate
        mainClock.autoAdvance = false
        try {
            firstCell().performTouchInput { click() }
            awaitPendingRead(gate)
            motionTag("definition").assertDoesNotExist()
            board.beats.clear()
            action(board, gate)
            if (gate.release.count != 0L) releaseAndCheckAbsent(gate)
        } finally {
            gate.release.countDown()
            F111DefinitionReadShadow.gate = null
            mainClock.autoAdvance = true
        }
    }

    private fun ComposeUiTest.firstCell() = motionTag("cell:0:0").assertHasClickAction()

    private fun ComposeUiTest.awaitPendingRead(gate: F111ReadGate) {
        // Publish the tap's snapshot change before we start stepping the paused recomposer.
        runOnUiThread { Snapshot.sendApplyNotifications() }
        waitUntil("The requested read is held", 5_000) {
            mainClock.advanceTimeByFrame()
            gate.entered.count == 0L
        }
    }

    private fun ComposeUiTest.releaseAndCheckAbsent(gate: F111ReadGate) {
        repeat(2) { mainClock.advanceTimeByFrame() }
        releaseRead(gate)
        repeat(24) {
            mainClock.advanceTimeByFrame()
            motionTag("definition").assertDoesNotExist()
        }
    }
}
