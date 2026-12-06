package com.miklushov.wordwisp.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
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
    @Test fun navigationFadesTheSnapshotAndIncomingPageWithin400ms() = f101Window { prefs ->
        f101App(prefs)
        val failures = mutableListOf<String>()

        fun nodes(tag: String) = onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes()

        fun pose(tag: String): Pose? {
            val node = nodes(tag).singleOrNull()
            return node?.let { runOnUiThread { Pose(it.positionInRoot, it.computeEffectiveAlpha()) } }
        }

        fun transition(from: String, action: String, to: String) {
            waitForIdle()
            val route = "$from → $to"
            val outgoingPage = nodes(from).single()
            val outgoingIds = outgoingPage.pageNodeIds()
            val liveOutgoing = onAllNodes(SemanticsMatcher("node from outgoing $from") { it.id in outgoingIds },
                useUnmergedTree = true)
            val before = runOnUiThread { Pose(outgoingPage.positionInRoot, outgoingPage.computeEffectiveAlpha()) }
            assertTrue("$route must start with an opaque outgoing page", before.alpha >= .99f)
            mainClock.autoAdvance = false
            try {
                motionTag(action).performTouchInput { click() }
                val start = mainClock.currentTime
                fun sample(): Frame {
                    val snapshots = nodes("page-snapshot")
                    val elapsed = mainClock.currentTime - start
                    if (snapshots.size > 1 || snapshots.any {
                            it.children.isNotEmpty() || it.config.any { property ->
                                property.key != SemanticsProperties.TestTag && property.key != SemanticsProperties.HideFromAccessibility
                            }
                        }) {
                        failures += "$route: expected a single childless snapshot with no interactive or content semantics at $elapsed ms"
                    }
                    val alpha = snapshots.singleOrNull()?.let { runOnUiThread { it.computeEffectiveAlpha() } }
                    return Frame(elapsed, nodes(from).isNotEmpty() || liveOutgoing.fetchSemanticsNodes().isNotEmpty(), alpha, pose(to))
                }
                val frames = buildList {
                    add(Frame(0, true, before.alpha, null))
                    while (mainClock.currentTime < start + 400) {
                        mainClock.advanceTimeByFrame()
                        add(sample())
                    }
                }
                val liveFrames = frames.drop(1).filter(Frame::liveOutgoing).map(Frame::ms)
                if (liveFrames.isNotEmpty()) failures += "$route: outgoing page remains live at $liveFrames ms"
                val cut = frames.zipWithNext().firstOrNull { (earlier, later) ->
                    earlier.outgoingAlpha >= .99f && later.outgoingAlpha <= .01f
                }
                if (liveFrames.isEmpty() && cut != null) {
                    val (earlier, later) = cut
                    failures += "$route: outgoing opacity cut ${earlier.outgoingAlpha} → ${later.outgoingAlpha} at ${later.ms} ms"
                }
                val fadingOut = frames.map(Frame::outgoingAlpha).filter { it in .01f..0.99f }.distinct()
                val fadingIn = frames.map(Frame::incomingAlpha).filter { it in .01f..0.99f }.distinct()
                if (fadingOut.size < 2 || fadingIn.size < 2 || frames.none {
                        it.outgoingAlpha in .01f..0.99f && it.incomingAlpha in .01f..0.99f
                    }) {
                    failures += "$route: expected overlapping snapshot and incoming fades (snapshot=$fadingOut, incoming=$fadingIn)"
                }
                val end = frames.last()
                val afterDeadline = List(3) {
                    mainClock.advanceTimeByFrame()
                    sample()
                }
                if (end.snapshotAlpha != null || end.liveOutgoing || end.incomingAlpha < .99f ||
                    afterDeadline.any { it.copy(ms = end.ms) != end }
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
    private data class Frame(val ms: Long, val liveOutgoing: Boolean, val snapshotAlpha: Float?, val incoming: Pose?) {
        val outgoingAlpha get() = snapshotAlpha ?: 0f
        val incomingAlpha get() = incoming?.alpha ?: 0f
    }
}

internal fun SemanticsNode.pageNodeIds(): Set<Int> = buildSet {
    fun collect(node: SemanticsNode) {
        add(node.id)
        node.children.forEach(::collect)
    }
    collect(this@pageNodeIds)
}
