package com.miklushov.wordwisp.ui

import android.content.SharedPreferences
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ThreadContextElement
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class StatsSlowNavigationOracleTest {
    @Test fun statsStillHasAVisibleEntranceAfterHistoryTakesMoreThanOneTransition() {
        val trace = historyTrace(heldFrames = 20)
        val blank = trace.held.count { it.snapshotAlpha == 0f && it.loaderAlpha == 0f }
        val firstLoading = trace.held.indexOfFirst { it.loaderAlpha > 0f } + 1
        val incoming = trace.handoff.visibleStatsPoses()
        println("320 ms hold: $blank blank frames, first visible loading frame $firstLoading, Stats poses $incoming")
        assertTrue("Stats should visibly enter in at least 3 poses after slow history, saw ${incoming.size}: $incoming",
            incoming.size >= 3)
        val snapshotAlphas = trace.held.map(Frame::snapshotAlpha)
        assertTrue("Home's snapshot must fade while Stats history is held: $snapshotAlphas",
            snapshotAlphas.any { it in .01f..0.99f })
    }

    @Test fun visibleLoaderHandsOffWithoutAnAlphaCutAndStatsAnimates() {
        val trace = historyTrace(heldFrames = 38)
        assertTrue("Loader must be fully visible before history is released: ${trace.held.last()}",
            trace.held.last().loaderAlpha >= .99f)
        val handoff = trace.held.takeLast(1) + trace.handoff
        val maxLoaderDrop = handoff.zipWithNext().maxOf { (a, b) -> a.loaderAlpha - b.loaderAlpha }
        val maxPageDrop = handoff.zipWithNext().maxOf { (a, b) -> a.pageAlpha - b.pageAlpha }
        val incoming = trace.handoff.visibleStatsPoses()
        println("608 ms hold: max loader/page alpha drops $maxLoaderDrop/$maxPageDrop, Stats poses $incoming")
        // A 150 ms fade averages about .11 per frame. .35 allows easing peaks but catches a hard cut.
        assertTrue("Visible handoff alpha drop exceeded .35 per frame: loader=$maxLoaderDrop, " +
            "page=$maxPageDrop, visible Stats poses=${incoming.size}",
            maxLoaderDrop <= .35f && maxPageDrop <= .35f && incoming.size >= 3)
        assertTrue("The handoff must leave only fully visible Stats: ${handoff.last()}",
            handoff.last().loaderAlpha == 0f && (handoff.last().stats?.alpha ?: 0f) >= .99f)
    }

    @Test fun historyDuringEntranceDoesNotRestartPage() {
        assertUninterruptedEntrance(historyTrace(heldFrames = 6, checkHome = true))
    }

    @Test fun theEarlyHistoryGuardRejectsAnEntranceRestart() {
        val trace = historyTrace(heldFrames = 6, restartOnLoad = true)
        val failure = assertThrows(AssertionError::class.java) { assertUninterruptedEntrance(trace) }
        assertTrue(failure.message, failure.message.orEmpty().contains("Page alpha went backwards"))
        println("Restart mutation rejected: ${failure.message}")
    }

    private fun assertUninterruptedEntrance(trace: Trace) {
        val frames = trace.held + trace.handoff
        val start = frames.first { it.loading != null || it.stats != null }
        val before = trace.held.last()
        val loaded = trace.handoff.first { it.stats != null }
        assertTrue("History must complete during the entrance: release=$before, first Stats=$loaded",
            before.pageAlpha in 0.01f..0.98f && loaded.time - start.time < 235)
        val alphas = frames.dropWhile { it.time < start.time }
        val backward = alphas.zipWithNext().firstOrNull { (a, b) -> a.pageAlpha - b.pageAlpha > .001f }
        assertTrue("Page alpha went backwards: $backward", backward == null)
        val firstMotion = alphas.first { it.pageAlpha > .001f }
        val end = alphas.firstOrNull { it.time >= loaded.time && it.pageAlpha >= .999f }
        val duration = end?.let { it.time - firstMotion.time + 16 }
        println("96 ms hold: Stats first visible at ${loaded.time} ms, entrance duration=$duration ms, " +
            "page alphas=${alphas.map { it.pageAlpha }}")
        assertTrue("Page entrance must finish within 235 ms plus one frame: $duration ms",
            duration != null && duration <= 251)
    }

    private fun historyTrace(heldFrames: Int, restartOnLoad: Boolean = false, checkHome: Boolean = false): Trace {
        val gate = HistoryGate()
        lateinit var trace: Trace
        f101Window(effectContext = gate) { prefs ->
            val slowHistory = object : SharedPreferences by prefs {
                override fun getAll(): MutableMap<String, *> {
                    if (Thread.currentThread().stackTrace.any {
                        it.methodName == "history" && it.className.endsWith(".ProgressStore")
                    }) gate.hold()
                    return prefs.all
                }
            }
            val restart = mutableStateOf(false)
            if (restartOnLoad) {
                val host = requireNotNull(activity)
                val engine = host.assets.readEngine("en")
                val entrance = Animatable(1f)
                setContent {
                    LaunchedEffect(restart.value) {
                        if (restart.value) {
                            entrance.snapTo(0f)
                            entrance.animateTo(1f, tween(235))
                        }
                    }
                    Box(Modifier.testTag("oracle-entrance").graphicsLayer { alpha = entrance.value }) {
                        App(engine, slowHistory, today = { launchDate.plusDays(5) })
                    }
                }
            } else f101App(slowHistory)

            val statsTile = onNodeWithTag("stats", useUnmergedTree = true)
            val tile = statsTile.fetchSemanticsNode()
            if (tile.boundsInRoot.height < tile.size.height) statsTile.performScrollTo()

            fun find(tag: String) = onAllNodes(hasTestTag(tag), useUnmergedTree = true)
                .fetchSemanticsNodes().singleOrNull()
            fun SemanticsNode.pose() = Pose(positionInRoot, computeEffectiveAlpha())

            mainClock.autoAdvance = false
            try {
                val start = mainClock.currentTime
                statsTile.performTouchInput { click() }
                fun nextFrame(): Frame {
                    mainClock.advanceTimeByFrame()
                    val snapshot = find("page-snapshot")
                    val loading = find("loading")
                    val stats = find("stats-screen")
                    val wrapper = if (restartOnLoad) find("oracle-entrance") else null
                    return runOnUiThread {
                        // The page hides its subtree from accessibility while entering.
                        val page = generateSequence((loading ?: stats)?.parent) { it.parent }
                            .lastOrNull { SemanticsProperties.HideFromAccessibility in it.config }
                        Frame(mainClock.currentTime - start, snapshot?.computeEffectiveAlpha() ?: 0f, loading?.pose(), stats?.pose(),
                            (page ?: wrapper)?.computeEffectiveAlpha() ?: 1f)
                    }
                }
                val held = List(heldFrames) { nextFrame() }
                assertTrue("Stats appeared with history held", held.none { it.stats != null })
                gate.release()
                val handoff = List(24) {
                    nextFrame().also { frame ->
                        if (restartOnLoad && frame.stats != null) runOnUiThread { restart.value = true }
                    }
                }
                assertTrue("Stats never appeared after the history result was queued", handoff.any { it.stats != null })
                trace = Trace(held, handoff)
                if (checkHome) {
                    onNodeWithTag("home", useUnmergedTree = true).performClick()
                    val preview = List(24) {
                        mainClock.advanceTimeByFrame()
                        val silhouette = find("daily-preview")
                        runOnUiThread { silhouette?.pose() }
                    }
                    val visible = preview.filterNotNull().filter { it.alpha > 0f }.distinct()
                    println("Home silhouette return: ${visible.size} visible poses, final=${preview.last()}")
                    assertTrue("The Home silhouette should animate and settle on return: $visible",
                        visible.size >= 3 && (preview.last()?.alpha ?: 0f) >= .99f)
                }
            } finally {
                gate.unblock()
                mainClock.autoAdvance = true
            }
        }
        return trace
    }

    private class HistoryGate : AbstractCoroutineContextElement(Key), ThreadContextElement<Boolean> {
        private companion object Key : CoroutineContext.Key<HistoryGate>
        private val readingHistory = ThreadLocal.withInitial { false }
        private val started = CountDownLatch(1)
        private val released = CountDownLatch(1)
        private val returnQueued = CountDownLatch(1)

        fun hold() {
            readingHistory.set(true)
            started.countDown()
            check(released.await(15, TimeUnit.SECONDS)) { "History test gate was not released" }
        }

        fun release() {
            check(started.await(10, TimeUnit.SECONDS)) { "Stats did not request history" }
            unblock()
            // Synchronize with the worker without advancing or sleeping on the Compose clock.
            check(returnQueued.await(10, TimeUnit.SECONDS)) { "Stats did not queue its history result" }
        }

        fun unblock() = released.countDown()

        override fun updateThreadContext(context: CoroutineContext): Boolean =
            readingHistory.get().also { readingHistory.set(false) }

        override fun restoreThreadContext(context: CoroutineContext, oldState: Boolean) {
            if (readingHistory.get()) returnQueued.countDown()
            readingHistory.set(oldState)
        }
    }

    private fun List<Frame>.visibleStatsPoses() = mapNotNull { it.stats }.filter { it.alpha > 0f }.distinct()

    private data class Pose(val offset: Offset, val alpha: Float)
    private data class Frame(val time: Long, val snapshotAlpha: Float, val loading: Pose?, val stats: Pose?, val pageAlpha: Float) {
        val loaderAlpha get() = loading?.alpha ?: 0f
    }
    private data class Trace(val held: List<Frame>, val handoff: List<Frame>)
}
