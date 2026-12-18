package com.miklushov.wordwisp.ui

import android.content.SharedPreferences
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.R
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import java.time.Duration
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class F143PageHandoffOracleTest {
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun settingsSnapshotKeepsTheEnglishPixelsDuringTheLanguageSwitch() = f101Window { prefs ->
        prefs.edit().putBoolean("yo", false).apply()
        f101App(prefs)
        f101Tap("settings")
        motionTag("setting:language").performScrollTo()
        waitForIdle()
        val originalPage = motionTag("settings-screen").fetchSemanticsNode()
        val outgoingIds = originalPage.pageNodeIds()
        val liveOutgoing = onAllNodes(SemanticsMatcher("node from outgoing Settings") { it.id in outgoingIds },
            useUnmergedTree = true)
        val root = onRoot().fetchSemanticsNode().boundsInRoot.topLeft
        val title = onNodeWithText("Settings", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val crop = IntRect(
            (title.left - root.x).roundToInt(), (title.top - root.y).roundToInt(),
            (title.right - root.x).roundToInt(), (title.bottom - root.y).roundToInt(),
        )
        val english = headingPixels(onRoot().captureToImage(), crop)
        val oldPageFrames = mutableListOf<Long>()
        val samples = mutableListOf<Pair<Float, FloatArray>>()
        withManualFrames {
            motionTag("setting:language").performTouchInput { click() }
            val start = mainClock.currentTime
            repeat(25) {
                mainClock.advanceTimeByFrame()
                val pages = onAllNodes(hasTestTag("settings-screen"), useUnmergedTree = true).fetchSemanticsNodes()
                if (liveOutgoing.fetchSemanticsNodes().isNotEmpty() || pages.size > 1 ||
                    onAllNodes(hasText("Settings"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                ) {
                    oldPageFrames += mainClock.currentTime - start
                }
                val snapshot = onAllNodes(hasTestTag("page-snapshot"), useUnmergedTree = true)
                    .fetchSemanticsNodes().singleOrNull()
                val alpha = runOnUiThread { snapshot?.computeEffectiveAlpha() ?: 0f }
                val incomingAlpha = runOnUiThread {
                    pages.singleOrNull { it.id != originalPage.id }?.computeEffectiveAlpha() ?: 0f
                }
                // Sample the composite while the outgoing layer still dominates the heading.
                if (alpha in .6f..0.99f && incomingAlpha <= .4f && samples.size < 2) {
                    samples += alpha to headingPixels(onRoot().captureToImage(), crop)
                }
            }
        }
        onNodeWithText("Настройки", useUnmergedTree = true).assertExists()
        val russian = headingPixels(onRoot().captureToImage(), crop)
        val changedHeading = pixelDistance(english, russian)
        val blankHeading = pixelDistance(english, FloatArray(english.size) { english.first() })
        assertTrue("The English title crop must differ from a blank crop and a Russian title",
            blankHeading > 0f && changedHeading > 0f)
        val problems = mutableListOf<String>()
        if (oldPageFrames.isNotEmpty()) problems += "Outgoing Settings still has live semantics at $oldPageFrames ms"
        if (samples.isEmpty()) problems += "No outgoing page-snapshot pixels were visible during the language switch"
        for ((alpha, pixels) in samples) {
            val distance = pixelDistance(english, pixels)
            if (distance >= minOf(changedHeading, blankHeading) * .85f) {
                problems += "Snapshot heading at alpha $alpha differs from its English capture " +
                    "(distance=$distance, blank=$blankHeading, Russian=$changedHeading)"
            }
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    private fun headingPixels(image: ImageBitmap, crop: IntRect): FloatArray {
        val pixels = image.toPixelMap(crop.left, crop.top, crop.width, crop.height)
        return FloatArray(crop.width * crop.height) { index ->
            val pixel = pixels[index % crop.width, index / crop.width]
            (pixel.red + pixel.green + pixel.blue) / 3f
        }
    }

    private fun pixelDistance(a: FloatArray, b: FloatArray): Float =
        (a.indices.sumOf { abs(a[it] - b[it]).toDouble() } / a.size).toFloat()

    @Test fun puzzleTimerStopsWhenBackLeavesThePuzzle() = f101Window { prefs ->
        val host = requireNotNull(activity)
        val engine = host.assets.readEngine("en")
        val store = ProgressStore(prefs)
        val route = "endless:EASY:0"
        store.rememberLevel(route, engine.endless(Tier.EASY, 0, 1L), route)
        setContent { App(engine, prefs, today = { launchDate.plusDays(5) }) }
        waitUntil("settled puzzle", 5_000) { motionTagExists("game") }
        waitForIdle()
        ShadowSystemClock.advanceBy(Duration.ofSeconds(4))
        withManualFrames {
            back()
            awaitIncomingHome()
            val elapsedDuringFade = store.elapsed(route)
            ShadowSystemClock.advanceBy(Duration.ofMillis(200))
            mainClock.advanceTimeBy(400)
            val saved = store.elapsed(route)
            assertTrue("The fixture played for at least 4000 ms, saved=$saved", saved >= 4_000L)
            assertEquals("Saved timer must freeze when Back leaves play", elapsedDuringFade, saved)
        }
    }

    @Test fun aSecondBackAtHomeReachesTheActivityDuringTheFade() = f101Window { prefs ->
        var activityBacks = 0
        runOnUiThread {
            requireNotNull(activity).onBackPressedDispatcher.addCallback(object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() { activityBacks++ }
            })
        }
        f101App(prefs)
        f101Tap("settings")
        withManualFrames {
            back()
            awaitIncomingHome()
            back()
            val duringFade = activityBacks
            mainClock.advanceTimeBy(400)
            back()
            assertEquals("The activity callback handles Back on settled Home", duringFade + 1, activityBacks)
            assertEquals("The activity callback should handle Back on Home during the fade", 1, duringFade)
        }
    }

    @Test fun releasingAnExistingPressCannotChangeSettingsAfterBack() = f101Window { prefs ->
        f101App(prefs)
        f101Tap("settings")
        motionTag("setting:tapMode").performScrollTo()
        val store = ProgressStore(prefs)
        val initial = store.settings().tapMode
        withManualFrames {
            motionTag("setting:tapMode").performTouchInput { down(center) }
            back()
            awaitIncomingHome()
            onRoot().performTouchInput { up() }
            mainClock.advanceTimeBy(400)
            assertEquals("Lifting a finger over outgoing Settings must not toggle tap mode", initial, store.settings().tapMode)
        }
    }

    @Test fun aBoardThatFinishesLoadingAfterBackDoesNotRestoreTheRoute() =
        f101Window(effectContext = F111ReadGate.ReadJob) { prefs ->
            val gate = LateContentMotionOracleTest.WorkerGate()
            val store = ProgressStore(prefs)
            val engine = requireNotNull(activity).assets.readEngine("en")
            val tier = Tier.MEDIUM
            val index = store.endlessIndex(tier)
            val route = "endless:${tier.name}:$index"
            store.rememberLevel(route, engine.endless(tier, index, 1L))
            val delayed = object : SharedPreferences by prefs {
                override fun getString(key: String?, defValue: String?): String? {
                    if (key == "level:$route" && !gate.isReleased) {
                        if (Looper.myLooper() == Looper.getMainLooper()) return defValue
                        gate.hold()
                    }
                    return prefs.getString(key, defValue)
                }
            }
            try {
                f101App(delayed)
                f101Tap("mode:endless")
                waitUntil("The loading puzzle replaced Home", 5_000) {
                    motionTagExists("loading") && !motionTagExists("home-screen")
                }
                withManualFrames {
                    back()
                    awaitIncomingHome()
                    assertNull("Back closes the active board", store.activeRoute())
                    gate.release()
                    repeat(25) {
                        mainClock.advanceTimeByFrame()
                        assertNull("Completing the outgoing board load must not restore its route", store.activeRoute())
                    }
                    assertTrue("Home remains visible", motionTagExists("home-screen"))
                }
            } finally {
                gate.unblock()
            }
        }

    @Test fun malformedActiveRouteFallsBackToHome() = assertActiveRouteFallsBackToHome("endless:invalid")

    @Test fun negativeDailyActiveRouteFallsBackToHome() = assertActiveRouteFallsBackToHome("daily:-1")

    @Test fun negativeArchiveActiveRouteFallsBackToHome() = assertActiveRouteFallsBackToHome("archive:-1")

    @Test fun negativeDailyActiveRouteWithTierFallsBackToHome() = assertActiveRouteFallsBackToHome("daily:-1:HARD")

    @Test fun negativeArchiveActiveRouteWithTierFallsBackToHome() = assertActiveRouteFallsBackToHome("archive:-1:HARD")

    @Test fun negativePreviewActiveRouteFallsBackToHome() = assertActiveRouteFallsBackToHome("preview:-1")

    @Test fun negativePreviewActiveRouteWithTierFallsBackToHome() = assertActiveRouteFallsBackToHome("preview:-1:HARD")

    private fun assertActiveRouteFallsBackToHome(route: String) = f101Window { prefs ->
        check(prefs.edit().putString("active-board", route).commit())
        assertEquals("The startup fixture must expose the persisted route", route, ProgressStore(prefs).activeRoute())
        val host = requireNotNull(activity)
        val engine = host.assets.readEngine("en")
        val date = if (route.startsWith("preview:")) launchDate.minusDays(1) else launchDate.plusDays(5)
        setContent { App(engine, prefs, today = { date }) }
        val unavailable = onAllNodes(hasText(host.getString(R.string.puzzle_unavailable)), useUnmergedTree = true)
        waitUntil("Startup reaches Home or a puzzle for $route", 5_000) {
            motionTagExists("home-screen") || motionTagExists("game") || unavailable.fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue("$route should open Home, but 'Puzzle unavailable' was shown",
            unavailable.fetchSemanticsNodes().isEmpty())
        motionTag("home-screen").assertExists("$route should open Home")
    }

    @Test fun beforeLaunchOpensTheWeekdayTierPreviewOfDayZero() = assertDayZeroPreview(Tier.EASY, "preview:0")

    @Test fun beforeLaunchOpensTheSelectedTierPreviewOfDayZero() = assertDayZeroPreview(Tier.HARD, "preview:0:HARD")

    private fun assertDayZeroPreview(tier: Tier, route: String) = f101Window { prefs ->
        val engine = requireNotNull(activity).assets.readEngine("en")
        val beforeLaunch = launchDate.minusDays(1)
        val store = ProgressStore(prefs)
        setContent { App(engine, prefs, today = { beforeLaunch }) }
        waitUntil("Home is ready before launch", 5_000) { motionTagExists("home-screen") }
        f101SelectTier(tier)
        f101Tap("daily")
        waitUntil("The preview board is playable", 5_000) { motionTagExists("game") }
        assertEquals("A date before launch opens the preview of day zero", route, store.activeRoute())
        assertEquals(engine.daily(tier, 0), store.level(route))
        assertNull("Preview uses a separate board slot", store.level(route.replace("preview:", "daily:")))
        assertEquals("Preview does not open a Daily in the archive", 0, store.history().first.played)
    }

    private fun ComposeUiTest.awaitIncomingHome() {
        repeat(24) {
            mainClock.advanceTimeByFrame()
            if (motionTagExists("home-screen")) return
        }
        throw AssertionError("Back did not bring Home into the live tree within 400 ms")
    }

    private fun AndroidComposeUiTest<ComponentActivity>.back() = runOnUiThread {
        requireNotNull(activity).onBackPressedDispatcher.onBackPressed()
    }

    private fun ComposeUiTest.withManualFrames(test: () -> Unit) {
        mainClock.autoAdvance = false
        try {
            test()
        } finally {
            mainClock.autoAdvance = true
        }
    }
}
