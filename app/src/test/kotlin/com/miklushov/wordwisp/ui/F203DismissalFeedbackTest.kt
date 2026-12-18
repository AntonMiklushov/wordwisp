package com.miklushov.wordwisp.ui

import android.content.SharedPreferences
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit.SECONDS
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], instrumentedPackages = ["com.miklushov.wordwisp.ui"])
class F203DismissalFeedbackTest {
    @Test
    @Config(shadows = [F200ClickPlayer::class])
    fun earlierShuffleDoesNotSilenceEmptySpaceDismissal() = f101Window { prefs ->
        openEndless(prefs)
        tap("definition")
        waitUntil("initial card fully closed", 5_000) { !motionTagExists("definition") }
        val empty = Offset(8f, 8f)
        mainClock.autoAdvance = false
        try {
            F200ClickPlayer.requests.clear()
            motionTag("shuffle").performTouchInput { click() }
            mainClock.advanceTimeBy(32)
            motionTag("cell:0:0").assertHasClickAction().performTouchInput { click() }
            assertTrue("The solved-word tap opened a card: ${beats()}", Beat.Tap in beats())
            waitUntil("a new card appears after Shuffle", 5_000) {
                mainClock.advanceTimeByFrame()
                motionTagExists("definition-text")
            }
            assertTrue("Shuffle started and a solved-word tap opened a new card: ${beats()}",
                Beat.Shuffle in beats() && Beat.Tap in beats())
            outsideCard(empty)
            F200ClickPlayer.requests.clear()
            onRoot().performTouchInput { down(empty) }
            val before = beats().size
            mainClock.advanceTimeBy(100)
            assertTrue("A rattle from the earlier Shuffle landed while the empty-space tap was held",
                beats().size > before && beats().all { it == Beat.Shuffle })
            onRoot().performTouchInput { up() }
        } finally {
            mainClock.autoAdvance = true
        }
        waitUntil("new card dismissed", 5_000) { !motionTagExists("definition") }
        assertEquals("Empty space still gives its own Close", listOf(Beat.Close), beats().filter { it != Beat.Shuffle })
    }

    @Test
    @Config(shadows = [F194Track::class, F194Builder::class])
    fun enablingSoundPlaysOnOnce() = soundToggle(enable = true)

    @Test
    @Config(shadows = [F194Track::class, F194Builder::class])
    fun disablingSoundPlaysOffOnceEvenWhenQueued() = soundToggle(enable = false)

    private fun audioQueue() = Class.forName("com.miklushov.wordwisp.ui.FeedbackKt")
        .getDeclaredMethod("getAudio").apply { isAccessible = true }.invoke(null) as ExecutorService

    private fun soundToggle(enable: Boolean) = f101Window { prefs ->
        check(prefs.edit().putBoolean("sound", true).putBoolean("tapMode", !enable).commit())
        val engine = requireNotNull(activity).assets.readEngine("en")
        setContent { App(engine, prefs, { launchDate }) }
        tap("settings")
        waitUntil("Settings", 5_000) { motionTagExists("setting:sound") }
        val audio = audioQueue()
        fun drain() { audio.submit {}.get(5, SECONDS) }
        drain()
        F194Trace.clips.clear()
        tap("setting:tapMode")
        drain()
        val reference = F194Trace.clips.toList()
        assertEquals("One reference toggle clip", 1, reference.size)
        if (enable) tap("setting:sound")
        drain()
        F194Trace.clips.clear()
        val release = CountDownLatch(if (enable) 0 else 1)
        val blocker = audio.submit { check(release.await(5, SECONDS)) }
        try { tap("setting:sound") } finally { release.countDown() }
        blocker.get(5, SECONDS)
        mainClock.advanceTimeBy(500)
        waitForIdle()
        drain()
        assertEquals(if (enable) "One On" else "One queued Off", reference, F194Trace.clips.toList())
    }

    @Test
    @Config(shadows = [F194Track::class, F194Builder::class])
    fun expiredWheelSelectPlaysOnlyDismissalClose() = expired(leave = false)

    @Test
    @Config(shadows = [F194Track::class, F194Builder::class])
    fun expiredWheelSelectAfterNavigationLeavesOnlyBackClose() = expired(leave = true)

    private fun expired(leave: Boolean) = f101Window { prefs ->
        openEndless(prefs)
        val audio = audioQueue()
        fun settledClips(): List<Int> {
            audio.submit {}.get(5, SECONDS)
            waitUntil("card dismissed", 5_000) { !motionTagExists("definition") }
            mainClock.advanceTimeBy(500)
            waitForIdle()
            audio.submit {}.get(5, SECONDS)
            return F194Trace.clips.toList()
        }
        audio.submit {}.get(5, SECONDS)
        F194Trace.clips.clear()
        val empty = Offset(8f, 8f)
        outsideCard(empty)
        onRoot().performTouchInput { click(empty) }
        waitUntil("fixture plays Close on an ordinary empty-space dismissal", 5_000) { F194Trace.clips.isNotEmpty() }
        val close = settledClips()
        assertEquals("Ordinary dismissal plays once", 1, close.size)
        openCard("cell:0:0")
        audio.submit {}.get(5, SECONDS)
        F194Trace.clips.clear()
        val letter = motionTag("letter:0").assertIsNotSelected()
        val point = letter.fetchSemanticsNode().boundsInRoot.center
        outsideCard(point)
        val release = CountDownLatch(1)
        val blocker = audio.submit { check(release.await(5, SECONDS)) }
        try {
            onRoot().performTouchInput { click(point) }
            letter.assertIsSelected()
            if (leave) {
                runOnUiThread { requireNotNull(activity).onBackPressedDispatcher.onBackPressed() }
                mainClock.advanceTimeBy(1000)
                motionTag("home-screen").assertIsDisplayed()
            }
            ShadowSystemClock.advanceBy(Duration.ofMillis(100))
        } finally {
            release.countDown()
        }
        blocker.get(5, SECONDS)
        assertEquals(if (leave) "Only navigation Close" else "Only dismissal Close", close, settledClips())
    }

    @Test
    @Config(shadows = [F200ClickPlayer::class])
    fun rejectedBloomSubmitRequestsOnlyDismissalClose() = f101Window { prefs ->
        val engine = requireNotNull(activity).assets.readEngine("en")
        val start = BloomRun.start(engine, 0, wall)
        val (run, _) = start.submit(engine, start.stage.words[0].word, wall)
        val failures = object : SharedPreferences by prefs {
            override fun edit(): SharedPreferences.Editor {
                val edit = prefs.edit()
                return object : SharedPreferences.Editor by edit {
                    var confirmation = false
                    override fun putString(key: String, value: String?): SharedPreferences.Editor {
                        if (key == "bloom-confirmed") confirmation = true
                        edit.putString(key, value)
                        return this
                    }
                    override fun commit() = !confirmation && edit.commit()
                }
            }
        }
        val store = ProgressStore(prefs)
        store.openBoard("bloom")
        assertNotNull(runBlocking { store.saveBloom(BloomSave(run, Stamp(wall, 0, null)), false, null) })
        launch(failures)
        val slots = run.stage.wheel.indices.toMutableSet()
        val letters = slots.associateWith {
            motionTag("letter:$it").fetchSemanticsNode().config[SemanticsProperties.Text].single().text
        }
        for (char in run.stage.words[1].word) {
            val slot = slots.first { letters.getValue(it).equals(char.toString(), ignoreCase = true) }
            slots.remove(slot)
            tap("letter:$slot")
        }
        val cell = run.stage.words[0].cells().first()
        openCard("cell:${cell.r}:${cell.c}")
        val submit = motionTag("submit").assertIsEnabled().fetchSemanticsNode().boundsInRoot.center
        outsideCard(submit)
        F200ClickPlayer.requests.clear()
        onRoot().performTouchInput { click(submit) }
        waitUntil("rejected confirmation makes Bloom unavailable", 5_000) { motionTagExists("bloom-unavailable") }
        mainClock.advanceTimeBy(500)
        waitForIdle()
        motionTag("definition").assertDoesNotExist()
        assertEquals("Rejected submit must leave exactly one dismissal", listOf(Beat.Close), beats())
    }

    @Test
    @Config(shadows = [F200ClickPlayer::class])
    fun delayedCueFromAnEarlierActionDoesNotSilenceEmptySpaceDismissal() = f101Window {
        val definitions = Definitions()
        lateinit var feedback: (Beat, Int) -> Unit
        val earlierAction = CompletableDeferred<Unit>()
        setContent {
            feedback = rememberFeedback(GameSettings(haptics = false))
            CompositionLocalProvider(LocalFeedback provides feedback) {
                DefinitionLayer(definitions, "en", rememberPalette(), Modifier.fillMaxSize()) {}
            }
            LaunchedEffect(Unit) {
                earlierAction.await()
                feedback(Beat.Shuffle, 0)
            }
        }
        runOnIdle { definitions.show(listOf("stone")) }
        waitUntil("card displayed", 5_000) { motionTagExists("definition-text") }
        waitForIdle()
        val empty = Offset(8f, 8f)
        outsideCard(empty)
        F200ClickPlayer.requests.clear()
        onRoot().performTouchInput { down(empty) }
        waitUntil("empty pointer dismisses the card", 5_000) { !motionTagExists("definition") }
        assertTrue("The tap has produced no feedback before release", beats().isEmpty())
        earlierAction.complete(Unit)
        waitUntil("earlier action emits its delayed cue", 5_000) { beats() == listOf(Beat.Shuffle) }
        onRoot().performTouchInput { up() }
        waitForIdle()
        assertEquals("The earlier cue and the empty-space dismissal each sound", listOf(Beat.Shuffle, Beat.Close), beats())
    }

    private fun AndroidComposeUiTest<ComponentActivity>.openEndless(prefs: SharedPreferences) {
        val stone = Placed("stone", 0, 0, 0)
        val note = Placed("note", 0, 3, 1)
        val level = Level(Tier.MEDIUM, "stone", "stone", listOf(stone, note), emptyList(), emptyList(), 0.0, 0, 0)
        val route = "endless:MEDIUM:0"
        val store = ProgressStore(prefs)
        store.rememberLevel(route, level)
        store.saveProgress(route, GameProgress(stone.cells().toSet()), route, 0)
        launch(prefs)
        openCard("cell:0:0")
    }

    private fun AndroidComposeUiTest<ComponentActivity>.launch(prefs: SharedPreferences) {
        check(prefs.edit().putBoolean("sound", true).putBoolean("tapMode", true).commit())
        val engine = requireNotNull(activity).assets.readEngine("en")
        setContent { App(engine, prefs, { launchDate }, { wall }, { 0L }, { null }) }
        waitUntil("board ready", 10_000) { motionTagExists("wheel") }
    }

    private fun ComposeUiTest.tap(tag: String) {
        motionTag(tag).assertIsDisplayed().performTouchInput { click() }
        waitForIdle()
    }

    private fun ComposeUiTest.openCard(tag: String) {
        tap(tag)
        waitUntil("card displayed", 5_000) { motionTagExists("definition-text") }
        waitForIdle()
    }

    private fun ComposeUiTest.outsideCard(point: Offset) {
        val card = motionTag("definition").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertFalse("Touch at $point must be outside $card", card.contains(point))
    }

    private fun beats() = F200ClickPlayer.requests.map { it.first }
    private val wall = 1796256000000L
}
