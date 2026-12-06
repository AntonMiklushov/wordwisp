package com.miklushov.wordwisp.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
class F142OracleTest {
    @Test fun navigationFadesBothPagesAndSettlesWithin400ms() = f101Window { prefs ->
        f101App(prefs)
        val failures = mutableListOf<String>()

        fun pose(tag: String): Pose? {
            val node = onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()
            return node?.let { runOnUiThread { Pose(it.positionInRoot, it.computeEffectiveAlpha()) } }
        }

        fun transition(from: String, action: String, to: String) {
            waitForIdle()
            val route = "$from → $to"
            val before = checkNotNull(pose(from))
            assertTrue("$route must start with an opaque outgoing page", before.alpha >= .99f)
            mainClock.autoAdvance = false
            try {
                motionTag(action).performTouchInput { click() }
                val start = mainClock.currentTime
                fun sample(): Frame = Frame(mainClock.currentTime - start, pose(from), pose(to))
                val frames = buildList {
                    add(Frame(0, before, null))
                    while (mainClock.currentTime < start + 400) {
                        mainClock.advanceTimeByFrame()
                        add(sample())
                    }
                }
                val cut = frames.zipWithNext().firstOrNull { (earlier, later) ->
                    earlier.outgoingAlpha >= .99f && later.outgoingAlpha <= .01f
                }
                if (cut != null) {
                    val (earlier, later) = cut
                    failures += "$route: outgoing opacity cut ${earlier.outgoingAlpha} → ${later.outgoingAlpha} at ${later.ms} ms"
                }
                val fadingOut = frames.map(Frame::outgoingAlpha).filter { it in .01f..0.99f }.distinct()
                val fadingIn = frames.map(Frame::incomingAlpha).filter { it in .01f..0.99f }.distinct()
                if (fadingOut.size < 2 || fadingIn.size < 2 || frames.none {
                        it.outgoingAlpha in .01f..0.99f && it.incomingAlpha in .01f..0.99f
                    }) {
                    failures += "$route: expected overlapping fades with multiple intermediate opacities (outgoing=$fadingOut, incoming=$fadingIn)"
                }
                val end = frames.last()
                val afterDeadline = List(3) {
                    mainClock.advanceTimeByFrame()
                    sample()
                }
                if (end.outgoing != null || end.incomingAlpha < .99f ||
                    afterDeadline.any { it.outgoing != end.outgoing || it.incoming != end.incoming }
                ) {
                    failures += "$route: transition had not finished at 400 ms"
                }
            } finally {
                mainClock.autoAdvance = true
            }
        }

        transition("home-screen", "settings", "settings-screen")
        transition("settings-screen", "home", "home-screen")
        transition("home-screen", "stats", "stats-screen")
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    private data class Pose(val position: Offset, val alpha: Float)
    private data class Frame(val ms: Long, val outgoing: Pose?, val incoming: Pose?) {
        val outgoingAlpha get() = outgoing?.alpha ?: 0f
        val incomingAlpha get() = incoming?.alpha ?: 0f
    }
}
