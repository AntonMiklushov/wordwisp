package com.miklushov.wordwisp.ui

import android.content.SharedPreferences
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class StatsSlowNavigationOracleTest {
    @Test fun statsStillHasAVisibleEntranceAfterHistoryTakesMoreThanOneTransition() = f101Window { prefs ->
        val historyStarted = CountDownLatch(1)
        val releaseHistory = CountDownLatch(1)
        val slowHistory = object : SharedPreferences by prefs {
            override fun getAll(): MutableMap<String, *> {
                if (Thread.currentThread().stackTrace.any { it.methodName == "history" && it.className.endsWith(".ProgressStore") }) {
                    historyStarted.countDown()
                    check(releaseHistory.await(10, TimeUnit.SECONDS)) { "Stats history gate was not released" }
                }
                return prefs.all
            }
        }
        f101App(slowHistory)
        val stats = onNodeWithTag("stats", useUnmergedTree = true)
        val tile = stats.fetchSemanticsNode()
        if (tile.boundsInRoot.height < tile.size.height) stats.performScrollTo()

        fun find(tag: String) = onAllNodes(hasTestTag(tag), useUnmergedTree = true)
            .fetchSemanticsNodes().singleOrNull()
        fun pose(node: SemanticsNode?) = runOnUiThread {
            node?.let { Pose(it.positionInRoot, it.computeEffectiveAlpha()) }
        }

        mainClock.autoAdvance = false
        try {
            stats.performTouchInput { click() }
            val held = List(20) {
                mainClock.advanceTimeByFrame()
                Frame(pose(find("home-screen")), pose(find("loading")), pose(find("stats-screen")))
            }
            assertTrue("Stats did not request history", historyStarted.await(5, TimeUnit.SECONDS))
            assertTrue("Stats content appeared with history held", held.none { it.stats != null })
            releaseHistory.countDown()
            waitUntil("Stats content appears after history is released", 5_000) {
                mainClock.advanceTimeByFrame()
                find("stats-screen") != null
            }
            val incoming = List(18) {
                val frame = pose(find("stats-screen"))
                mainClock.advanceTimeByFrame()
                frame
            }.filterNotNull().filter { it.alpha > 0f }.distinct()
            val blank = held.count { (it.home?.alpha ?: 0f) == 0f && (it.loading?.alpha ?: 0f) == 0f }
            val firstLoading = held.indexOfFirst { (it.loading?.alpha ?: 0f) > 0f }
            val hiddenLoadingOffsets = held.mapNotNull { it.loading?.takeIf { pose -> pose.alpha == 0f }?.offset }.distinct()
            println("Stats history held for 320 virtual ms: $blank blank frames, ${hiddenLoadingOffsets.size} hidden loading offsets, first visible loading frame ${firstLoading + 1}, incoming Stats poses $incoming")
            assertTrue("Stats should visibly enter in at least 3 poses after slow history, saw ${incoming.size}: $incoming", incoming.size >= 3)
        } finally {
            releaseHistory.countDown()
            mainClock.autoAdvance = true
        }
    }

    private data class Pose(val offset: Offset, val alpha: Float)
    private data class Frame(val home: Pose?, val loading: Pose?, val stats: Pose?)
}
