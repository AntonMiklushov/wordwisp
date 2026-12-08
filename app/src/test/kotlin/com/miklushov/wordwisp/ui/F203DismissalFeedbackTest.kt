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
        val empty = Offset(8f, 8f)
        outsideCard(empty)
        mainClock.autoAdvance = false
        try {
            F200ClickPlayer.requests.clear()
            motionTag("shuffle").performClick()
            mainClock.advanceTimeBy(16)
            assertTrue("The earlier Shuffle is in progress: ${beats()}", Beat.Shuffle in beats())
            F200ClickPlayer.requests.clear()
            motionTag("definition").assertExists()
            onRoot().performTouchInput { down(empty) }
            val before = beats().size
            mainClock.advanceTimeBy(100)
            assertTrue("A rattle from the earlier Shuffle landed while the empty-space tap was held",
                beats().size > before && beats().all { it == Beat.Shuffle })
            onRoot().performTouchInput { up() }
        } finally {
            mainClock.autoAdvance = true
        }
        waitUntil("card dismissed", 5_000) { !motionTagExists("definition") }
        assertEquals("Empty space still gives its own Back", listOf(Beat.Back), beats().filter { it != Beat.Shuffle })
    }

    @Test
    @Config(shadows = [F194Track::class, F194Builder::class])
    fun expiredWheelSelectLeavesDismissalBackAudible() = f101Window { prefs ->
        openEndless(prefs)
        val audio = Class.forName("com.miklushov.wordwisp.ui.FeedbackKt")
            .getDeclaredMethod("getAudio").apply { isAccessible = true }.invoke(null) as ExecutorService
        audio.submit {}.get(5, SECONDS)
        F194Trace.clips.clear()
        val empty = Offset(8f, 8f)
        outsideCard(empty)
        onRoot().performTouchInput { click(empty) }
        waitUntil("fixture plays Back on an ordinary empty-space dismissal", 5_000) { F194Trace.clips.isNotEmpty() }
        val back = F194Trace.clips.toList().single()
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
            ShadowSystemClock.advanceBy(Duration.ofMillis(100))
        } finally {
            release.countDown()
        }
        blocker.get(5, SECONDS)
        audio.submit {}.get(5, SECONDS)
        waitUntil("card dismissed", 5_000) { !motionTagExists("definition") }
        assertEquals("Playback after the Select tick expired", listOf(back), F194Trace.clips.toList())
    }

    @Test
    @Config(shadows = [F200ClickPlayer::class])
    fun rejectedBloomSubmitStillGivesDismissalBack() = f101Window { prefs ->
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
        assertEquals("The rejected submit has no beat, so the dismissal gives its Back", listOf(Beat.Back), beats())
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
        assertEquals("The earlier cue and the empty-space dismissal each sound", listOf(Beat.Shuffle, Beat.Back), beats())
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
