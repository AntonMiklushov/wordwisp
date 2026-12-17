package com.miklushov.wordwisp.ui

import android.content.Intent
import android.content.SharedPreferences
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], instrumentedPackages = ["com.miklushov.wordwisp.ui"], shadows = [F200ClickPlayer::class])
class F200OneTapOracleTest {
    private val stone = Placed("stone", 0, 0, 0)
    private val note = Placed("note", 0, 3, 1)
    private val level = Level(Tier.MEDIUM, "stone", "stone", listOf(stone, note),
        emptyList(), emptyList(), 0.0, 0, 0)
    private val endless = "endless:MEDIUM:0"
    private val daily = dailyKey(0, Tier.MEDIUM)
    private val wall = 1796256000000L

    @Test fun gameMenuWithCard() = game("game menu with card") {
        tap("game-menu")
        await("menu-restart")
    }

    @Test fun hintWithCard() = game("hint with card") {
        val (r, c) = note.cells().last()
        val cell = motionTag("cell:$r:$c")
        cell.assert(!hasClickAction())
        tap("hint")
        cell.assertHasClickAction()
    }

    @Test fun shuffleWithCard() = board {
        fun letters() = level.wheel.indices.map { slot ->
            motionTag("letter:$slot").fetchSemanticsNode().config[SemanticsProperties.Text].single().text
        }
        fun shuffle(): List<Pair<Beat, Int>> {
            val before = letters()
            val requests = recordRequests { tap("shuffle") }
            assertNotEquals("Shuffle changes the displayed letter order", before, letters())
            return requests
        }

        motionTag("definition").assertDoesNotExist()
        val withoutCard = shuffle()
        assertTrue("Shuffle without a card emits its rattle: $withoutCard",
            withoutCard.any { it.first == Beat.Shuffle })
        openBoardCard()
        val withCard = shuffle()
        awaitClosedCard()
        assertEquals("A definition card adds no request to Shuffle", withoutCard, withCard)
    }

    @Test fun gameBackWithCard() = game("system Back with card", beat = Beat.Back) {
        back()
        motionTag("wheel").assertIsDisplayed()
    }

    @Test fun gameBackWithoutCard() = game("system Back without card", openCard = false, beat = Beat.Back) {
        back()
        await("home-screen")
    }

    @Test fun emptySpaceWithCard() = game("empty space with card", beat = Beat.Back) {
        val board = motionTag("game")
        val point = Offset(8f, 8f)
        val origin = board.fetchSemanticsNode().boundsInRoot.topLeft
        assertFalse("The empty-space tap must be outside the card",
            motionTag("definition").fetchSemanticsNode().boundsInRoot.contains(origin + point))
        board.performTouchInput { click(point) }
        motionTag("wheel").assertIsDisplayed()
        motionTag("menu-restart").assertDoesNotExist()
    }

    @Test fun dailyHomeWithCard() = puzzleResult(daily, "home") { await("home-screen") }

    @Test fun dailyShareWithCard() = puzzleResult(daily, "share") { assertChooser() }

    @Test fun endlessNextWithCard() = puzzleResult(endless, "next") { await("wheel") }

    @Test fun bloomHomeWithCard() = bloomResult("home") { await("home-screen") }

    @Test fun bloomShareWithCard() = bloomResult("share") { assertChooser() }

    @Test fun bloomPlayAgainWithCard() = bloomResult("bloom-again") { await("wheel") }

    @Test fun firstTapOnOpen() = firstTap(restart = false)

    @Test fun firstTapAfterStopStart() = firstTap(restart = true)

    private fun game(
        label: String, openCard: Boolean = true, beat: Beat? = null,
        gesture: AndroidComposeUiTest<ComponentActivity>.() -> Unit,
    ) = board {
        if (openCard) openBoardCard() else motionTag("definition").assertDoesNotExist()
        oneRequest(label, beat) {
            gesture()
            awaitClosedCard()
        }
    }

    private fun board(verify: AndroidComposeUiTest<ComponentActivity>.() -> Unit) = f101Window { prefs ->
        val store = ProgressStore(prefs)
        store.rememberLevel(endless, level)
        store.saveProgress(endless, GameProgress(stone.cells().toSet()), endless, 0)
        launch(prefs)
        await("wheel")
        verify()
    }

    private fun ComposeUiTest.openBoardCard() {
        tap("cell:0:0")
        awaitCard()
    }

    private fun puzzleResult(
        route: String, action: String, activated: AndroidComposeUiTest<ComponentActivity>.() -> Unit,
    ) = f101Window { prefs ->
        val store = ProgressStore(prefs)
        val isDaily = route == daily
        store.rememberLevel(route, level, route)
        store.finish(route, 0.takeIf { isDaily }, launchDate,
            GameProgress((stone.cells() + note.cells()).toSet(), bonus = listOf("TONE")), 1_000)
        launch(prefs)
        await("result")
        tap("result-bonus-word")
        awaitCard()
        resultAction(if (isDaily) "Daily" else "Endless", action, activated)
    }

    private fun bloomResult(
        action: String, activated: AndroidComposeUiTest<ComponentActivity>.() -> Unit,
    ) = f101Window { prefs ->
        val host = requireNotNull(activity)
        val engine = host.assets.readEngine("en")
        val defined = host.assets.open("definitions.bin").let(::GZIPInputStream).bufferedReader().useLines { rows ->
            rows.map { it.split('\t', limit = 3) }
                .filter { it.size == 3 && it[1] != "=" }.map { it[0] }.toSet()
        }
        val start = (0L..100L).asSequence().map { BloomRun.start(engine, it, wall) }
            .first { run -> run.stage.words.any { it.word in defined } }
        val word = start.stage.words.first { it.word in defined }.word
        val finished = start.advance(wall + 300_000)
        assertNotNull("Bloom fixture is expired", finished.ended)
        val store = ProgressStore(prefs)
        store.openBoard("bloom")
        assertNotNull(runBlocking { store.saveBloom(BloomSave(finished, Stamp(wall, 0, null)), false, null) })
        launch(prefs)
        await("bloom-result")
        onNode(hasTestTag("unfound-word") and hasText(word, ignoreCase = true), useUnmergedTree = true)
            .performScrollTo().assertIsDisplayed().performTouchInput { click() }
        awaitCard()
        resultAction("Bloom", action, activated)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.resultAction(
        page: String, action: String, activated: AndroidComposeUiTest<ComponentActivity>.() -> Unit,
    ) = oneRequest("$page $action with card") {
        tap(action)
        activated()
        awaitClosedCard()
    }

    private fun firstTap(restart: Boolean) = f101Window { prefs ->
        launch(prefs)
        await("home-screen")
        if (restart) runOnUiThread {
            val lifecycle = requireNotNull(activity).lifecycle as LifecycleRegistry
            lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_START)
            lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        oneRequest(if (restart) "first tap after stop/start" else "first tap on open") {
            tap("settings")
            await("settings-screen")
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.launch(prefs: SharedPreferences) {
        check(prefs.edit().putBoolean("sound", true).commit())
        val engine = requireNotNull(activity).assets.readEngine("en")
        setContent { App(engine, prefs, { launchDate }, { wall }, { 0L }, { null }) }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.back() =
        runOnUiThread { requireNotNull(activity).onBackPressedDispatcher.onBackPressed() }

    private fun AndroidComposeUiTest<ComponentActivity>.assertChooser() {
        assertEquals(Intent.ACTION_CHOOSER, shadowOf(requireNotNull(activity)).nextStartedActivity?.action)
    }

    private fun ComposeUiTest.tap(tag: String) =
        motionTag(tag).assertIsDisplayed().assertHasClickAction().performTouchInput { click() }

    private fun ComposeUiTest.await(tag: String) = waitUntil("visible $tag", 10_000) { motionTagExists(tag) }

    private fun ComposeUiTest.awaitCard() {
        await("definition-text")
        waitForIdle()
        motionTag("definition").assertIsDisplayed()
    }

    private fun ComposeUiTest.awaitClosedCard() =
        waitUntil("definition card closes", 5_000) { !motionTagExists("definition") }

    private fun ComposeUiTest.oneRequest(label: String, beat: Beat? = null, gesture: () -> Unit) {
        val requests = recordRequests(gesture)
        assertEquals("$label feedback requests $requests", 1, requests.size)
        if (beat != null) assertEquals("$label feedback beat", beat, requests.single().first)
    }

    private fun ComposeUiTest.recordRequests(gesture: () -> Unit): List<Pair<Beat, Int>> {
        F200ClickPlayer.requests.clear()
        gesture()
        mainClock.advanceTimeBy(500)
        waitForIdle()
        return F200ClickPlayer.requests.toList()
    }
}

// A single trace sees every player before queuing or synthesizing any audio.
@Implements(className = "com.miklushov.wordwisp.ui.ClickPlayer", isInAndroidSdk = false)
internal class F200ClickPlayer {
    @Implementation fun play(beat: Beat, index: Int) {
        requests += beat to index
    }

    companion object {
        val requests = ConcurrentLinkedQueue<Pair<Beat, Int>>()
    }
}
