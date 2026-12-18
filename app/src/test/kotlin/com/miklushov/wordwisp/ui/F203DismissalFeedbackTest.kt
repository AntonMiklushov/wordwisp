package com.miklushov.wordwisp.ui

import android.content.SharedPreferences
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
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

    @Test
    @Config(shadows = [F194Track::class, F194Builder::class])
    fun eitherAudibleSelectPreventsExtraClose() {
        mixedSelects(expireFirst = true)
        mixedSelects(expireFirst = false)
    }

    @Test
    @Config(shadows = [F194Track::class, F194Builder::class])
    fun disposingPageCancelsCloseWithoutAnotherCue() = mixedSelects(expireFirst = true, leave = true)

    // A single pointer dispatch with two requests. The player survives page disposal, as in App.
    private fun mixedSelects(expireFirst: Boolean, leave: Boolean = false) = f101Window {
        val page = mutableStateOf(true)
        val definitions = Definitions()
        setContent {
            val feedback = rememberFeedback(GameSettings(haptics = false))
            if (page.value) CompositionLocalProvider(LocalFeedback provides feedback) {
                DefinitionLayer(definitions, "en", rememberPalette(), Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().menuClick("gesture", beat = null) {
                        feedback(Beat.Select, 1)
                        if (expireFirst) ShadowSystemClock.advanceBy(Duration.ofMillis(110))
                        if (!leave) feedback(Beat.Select, 2)
                    })
                }
            }
        }
        runOnIdle { definitions.show(listOf("stone")) }
        waitUntil("card displayed", 5_000) { motionTagExists("definition-text") }
        waitForIdle()
        val point = Offset(8f, 8f)
        outsideCard(point)
        val audio = audioQueue()
        fun drain() { audio.submit {}.get(5, SECONDS) }
        drain()
        F194Trace.clips.clear()
        val release = CountDownLatch(1)
        val blocker = audio.submit { check(release.await(5, SECONDS)) }
        mainClock.autoAdvance = false
        try {
            onRoot().performTouchInput { click(point) }
            if (leave) {
                runOnUiThread { page.value = false }
                mainClock.advanceTimeByFrame()
                motionTag("gesture").assertDoesNotExist()
            } else if (!expireFirst) {
                // Age the second Select only after the first has passed its final expiry check.
                F194Trace.onStop = {
                    F194Trace.onStop = null
                    ShadowSystemClock.advanceBy(Duration.ofMillis(110))
                }
            }
        } finally {
            release.countDown()
            mainClock.autoAdvance = true
        }
        try {
            blocker.get(5, SECONDS)
            drain()
            waitForIdle()
            drain()
            // F194 Select fingerprints distinguish which of the two requests actually played.
            val expected = when {
                leave -> emptyList()
                expireFirst -> listOf(-1232494529)
                else -> listOf(-1519166913)
            }
            assertEquals("leave=$leave expireFirst=$expireFirst", expected, F194Trace.clips.toList())
        } finally { F194Trace.onStop = null }
    }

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

    @Test
    @Config(shadows = [F194Track::class, F194Builder::class])
    fun bloomWarningCannotCancelExpiredWheelDismissal() = expired(leave = false, warn = true)

    private fun expired(leave: Boolean, warn: Boolean = false) = f101Window { prefs ->
        val elapsed = mutableLongStateOf(0L)
        val run = if (warn) openBloom(prefs, elapsed = { elapsed.longValue }) else null
        if (run == null) openEndless(prefs)
        val cell = run?.stage?.words?.first()?.cells()?.first()
        val tag = if (cell == null) "cell:0:0" else "cell:${cell.r}:${cell.c}"
        if (warn) openCard(tag)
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
        openCard(tag)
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
            if (run != null) {
                runOnIdle { elapsed.longValue = (run.msUntilEmpty() * .83).toLong() }
                mainClock.advanceTimeBy(650)
                waitForIdle()
            }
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
        // PCM hash of Warn from the trial palette.
        if (warn) assertEquals("Warn then dismissal Close", listOf(472363531) + close, settledClips())
        else assertEquals(if (leave) "Only navigation Close" else "Only dismissal Close", close, settledClips())
    }

    @Test
    @Config(shadows = [F200ClickPlayer::class])
    fun rejectedBloomSubmitRequestsOnlyDismissalClose() = rejected(drag = false)

    @Test
    @Config(shadows = [F200ClickPlayer::class])
    fun rejectedBloomDragAlreadyAnsweredByLetters() = rejected(drag = true)

    private fun AndroidComposeUiTest<ComponentActivity>.openBloom(
        prefs: SharedPreferences, tapMode: Boolean = true, elapsed: () -> Long = { 0L },
    ): BloomRun {
        val engine = requireNotNull(activity).assets.readEngine("en")
        val start = BloomRun.start(engine, 0, wall)
        val (run, _) = start.submit(engine, start.stage.words[0].word, wall)
        val store = ProgressStore(prefs)
        store.openBoard("bloom")
        assertNotNull(runBlocking { store.saveBloom(BloomSave(run, Stamp(wall, 0, null)), false, null) })
        launch(prefs, tapMode, elapsed)
        return run
    }

    private fun rejected(drag: Boolean) = f101Window { prefs ->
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
        val run = openBloom(failures, tapMode = !drag)
        val path = mutableListOf<Offset>()
        val slots = run.stage.wheel.indices.toMutableSet()
        val letters = slots.associateWith {
            motionTag("letter:$it").fetchSemanticsNode().config[SemanticsProperties.Text].single().text
        }
        for (char in run.stage.words[1].word) {
            val slot = slots.first { letters.getValue(it).equals(char.toString(), ignoreCase = true) }
            slots.remove(slot)
            if (drag) path += motionTag("letter:$slot").fetchSemanticsNode().boundsInRoot.center
            else tap("letter:$slot")
        }
        val cell = run.stage.words[0].cells().first()
        openCard("cell:${cell.r}:${cell.c}")
        val submit = if (drag) path.first() else motionTag("submit").assertIsEnabled().fetchSemanticsNode().boundsInRoot.center
        outsideCard(submit)
        F200ClickPlayer.requests.clear()
        onRoot().performTouchInput {
            if (drag) {
                down(submit)
                path.drop(1).forEach { moveTo(it, 32L) }
                up()
            } else click(submit)
        }
        waitUntil("rejected confirmation makes Bloom unavailable", 5_000) { motionTagExists("bloom-unavailable") }
        mainClock.advanceTimeBy(500)
        waitForIdle()
        motionTag("definition").assertDoesNotExist()
        if (drag) assertEquals("The drag already sounded", List(path.size) { Beat.Select }, beats())
        else assertEquals("Rejected submit must leave exactly one dismissal", listOf(Beat.Close), beats())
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

    private fun AndroidComposeUiTest<ComponentActivity>.launch(
        prefs: SharedPreferences, tapMode: Boolean = true, elapsed: () -> Long = { 0L },
    ) {
        check(prefs.edit().putBoolean("sound", true).putBoolean("tapMode", tapMode).commit())
        val engine = requireNotNull(activity).assets.readEngine("en")
        setContent { App(engine, prefs, { launchDate }, { wall + elapsed() }, elapsed, { null }) }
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
