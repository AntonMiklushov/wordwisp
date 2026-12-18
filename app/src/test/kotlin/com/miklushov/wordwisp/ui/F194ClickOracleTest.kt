package com.miklushov.wordwisp.ui

import android.media.AudioTrack
import android.os.Looper
import android.os.Parcel
import android.view.HapticFeedbackConstants as Haptic
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.time.Duration
import kotlin.concurrent.thread
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadows.ShadowAudioTrack
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.util.reflector.Direct
import org.robolectric.util.reflector.ForType
import org.robolectric.util.reflector.Reflector.reflector
import org.robolectric.util.reflector.Static

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [34],
    instrumentedPackages = ["com.miklushov.wordwisp.ui"],
    shadows = [F194Track::class, F194Builder::class, F194Synthesis::class],
)
class F194ClickOracleTest {
    @Test fun heldCrossingsKeepAudioAndSynthesisOffMain() = homeDrag { trace ->
        assertOffMain(trace)
    }

    @Test fun heldCrossingsPlayTheRightClipAndHapticOnceInOrder() = homeDrag { trace ->
        assertSelectFeedback(trace)
    }

    @Test fun firstHeldCrossingAfterRestartWorksBeforeTheBankIsReady() =
        homeDrag(restart = true) { trace ->
            assertSelectFeedback(trace)
            assertOffMain(trace)
        }

    @Test fun preparedShufflePlaysEightDistinctClipsWithoutRebuilding() = f101Window {
        val player = UnpreparedPlayer()
        try {
            player.prepare()
            F194Trace.clear()
            repeat(8) { player.play(Beat.Shuffle, it) }
            waitUntil(timeoutMillis = 5_000) { F194Trace.clips.size >= 8 }
            assertEquals("Distinct Shuffle pitches", 8, F194Trace.clips.toSet().size)
            assertFalse("Shuffle missed the bank", F194Trace.work.any { it.first == "AudioTrack.Builder.build" })
        } finally {
            player.close()
        }
    }

    @Test fun allBeatsKeepTheirSoundAndHaptics() = f101Window {
        val beats = listOf(
            Triple(Beat.Select, 2, listOf(Haptic.SEGMENT_TICK)),
            Triple(Beat.Back, 2, listOf(Haptic.SEGMENT_FREQUENT_TICK)),
            Triple(Beat.Grid, 0, listOf(Haptic.CONFIRM, Haptic.SEGMENT_TICK)),
            Triple(Beat.Bonus, 0, listOf(Haptic.SEGMENT_TICK, Haptic.SEGMENT_TICK)),
            Triple(Beat.Found, 0, listOf(Haptic.SEGMENT_FREQUENT_TICK)),
            Triple(Beat.Miss, 0, listOf(Haptic.REJECT)),
            Triple(Beat.Shuffle, 0, listOf(Haptic.SEGMENT_FREQUENT_TICK)),
            Triple(Beat.Hint, 0, listOf(Haptic.CONFIRM)),
            Triple(Beat.Win, 0, List(6) { Haptic.SEGMENT_TICK }),
        )
        lateinit var feedback: (Beat, Int) -> Unit
        setContent {
            recordHaptics {
                val callback = rememberFeedback(GameSettings(sound = true, haptics = true))
                SideEffect { feedback = callback }
            }
        }
        waitForIdle()
        val actual = beats.map { (beat, index, haptics) ->
            F194Trace.clear()
            mainClock.autoAdvance = false
            try {
                runOnUiThread { feedback(beat, index) }
                waitUntil(timeoutMillis = 5_000) { F194Trace.clips.isNotEmpty() }
            } finally {
                mainClock.autoAdvance = true
            }
            mainClock.advanceTimeBy(500)
            assertEquals("$beat haptics", haptics, F194Trace.haptics.toList())
            F194Trace.clips.toList().single()
        }
        assertEquals("Beat clip fingerprints in ${beats.map { it.first }} order", beatClips, actual)
    }

    @Test fun expiredQueuedSelectDoesNotSynthesizeOrBuild() = f101Window {
        mainClock.autoAdvance = false
        val gate = F194WarmupGate()
        val blocker = UnpreparedPlayer()
        val queued = UnpreparedPlayer()
        F194Trace.gate = gate
        val sender = thread { blocker.play(Beat.Grid) }
        try {
            assertTrue("Blocker reached its PCM write", gate.entered.await(5, TimeUnit.SECONDS))
            F194Trace.work.clear()
            runOnUiThread { queued.play(Beat.Select, 1) }
            ShadowSystemClock.advanceBy(Duration.ofMillis(100))
            runOnUiThread { queued.play(Beat.Back, 2) }
        } finally {
            gate.release.countDown()
            sender.join(5_000)
            F194Trace.gate = null
        }
        try {
            waitUntil(timeoutMillis = 5_000) { -2042576925 in F194Trace.clips }
            val work = F194Trace.work.map { it.first }
            assertFalse("Expired Select synthesized PCM: $work", "synthesize(Select, 1)" in work)
            assertEquals("Only the fresh Back should build: $work", 1, work.count { it == "AudioTrack.Builder.build" })
        } finally {
            blocker.close()
            queued.close()
        }
    }

    @Test fun oneDaemonHandlesAnOrderedBurstAcrossManyPlayers() = f101Window {
        mainClock.autoAdvance = false
        val players = List(24) { UnpreparedPlayer() }
        try {
            F194Trace.clear()
            runOnUiThread { players.forEachIndexed { i, player -> player.play(Beat.Select, 1 + i % 2) } }
            waitUntil(timeoutMillis = 5_000) { F194Trace.clips.size == players.size }
            assertEquals("Every crossing plays in request order", List(players.size) { selectClips[it % 2] },
                F194Trace.clips.toList())
            val threads = F194Trace.work.map { it.second }.toSet()
            assertEquals("One audio thread for 24 players: $threads", 1, threads.size)
            val worker = threads.single()
            assertTrue("Expected an off-main daemon, saw $worker",
                worker !== Looper.getMainLooper().thread && worker.isDaemon && worker.name == "wordwisp-audio")
        } finally {
            players.forEach { it.close() }
        }
    }

    @Test fun stoppingCleansUpDuringWarmupDespiteTheQueuedClicks() = cleanupDuringWarmup(stop = true)

    @Test fun disablingSoundCleansUpDuringWarmupDespiteTheQueuedClicks() = cleanupDuringWarmup(stop = false)

    private fun cleanupDuringWarmup(stop: Boolean) = f101Window {
        val gate = F194WarmupGate()
        val blockerGate = F194WarmupGate()
        val blocker = UnpreparedPlayer()
        val marker = UnpreparedPlayer()
        val enabled = mutableStateOf(true)
        lateinit var feedback: (Beat, Int) -> Unit
        F194Trace.clear()
        F194Trace.gate = gate
        setContent {
            val callback = rememberFeedback(GameSettings(sound = enabled.value, haptics = false))
            SideEffect { feedback = callback }
        }
        try {
            assertTrue("Bank reached its first PCM write", gate.entered.await(5, TimeUnit.SECONDS))
            runOnUiThread { feedback(Beat.Back, 2) }
            waitUntil(timeoutMillis = 5_000) { -2042576925 in F194Trace.clips }
            F194Trace.gate = blockerGate
            val sender = thread { blocker.play(Beat.Grid) }
            try {
                assertTrue("Other player reached its PCM write", blockerGate.entered.await(5, TimeUnit.SECONDS))
                runOnUiThread {
                    repeat(3) { feedback(Beat.Back, 2) }
                    if (stop) {
                        val lifecycle = requireNotNull(activity).lifecycle as LifecycleRegistry
                        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
                        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
                    } else enabled.value = false
                }
                waitForIdle()
                assertTrue("Cleanup must stop the playing track before the worker resumes", F194Trace.playing.isEmpty())
                assertEquals("Queued actions must still be pending at cleanup", 1, F194Trace.clips.size)
            } finally {
                blockerGate.release.countDown()
                sender.join(5_000)
            }
            runOnUiThread { marker.play(Beat.Hint) }
            waitUntil(timeoutMillis = 5_000) { -1773385402 in F194Trace.clips }
            assertEquals("Canceled clicks never play after cleanup", listOf(-2042576925, -1329129598, -1773385402),
                F194Trace.clips.toList())
        } finally {
            gate.release.countDown()
            F194Trace.gate = null
            blocker.close()
            marker.close()
        }
    }

    @Test fun selectThatExpiresDuringFallbackReleaseDoesNotSynthesizeOrBuild() = f101Window {
        mainClock.autoAdvance = false
        val player = UnpreparedPlayer()
        val marker = UnpreparedPlayer()
        try {
            F194Trace.clear()
            runOnUiThread { player.play(Beat.Grid) }
            waitUntil(timeoutMillis = 5_000) { -1329129598 in F194Trace.clips }
            F194Trace.work.clear()
            val delayOnce = AtomicBoolean()
            F194Trace.onStop = {
                if (delayOnce.compareAndSet(false, true)) ShadowSystemClock.advanceBy(Duration.ofMillis(100))
            }
            runOnUiThread {
                player.play(Beat.Select, 1)
                marker.play(Beat.Hint)
            }
            waitUntil(timeoutMillis = 5_000) { -1773385402 in F194Trace.clips }
            val work = F194Trace.work.map { it.first }
            assertFalse("Select expired during old-track release, then still synthesized PCM: $work",
                "synthesize(Select, 1)" in work)
            assertEquals("Only Hint should build: $work", 1, work.count { it == "AudioTrack.Builder.build" })
        } finally {
            F194Trace.onStop = null
            player.close()
            marker.close()
        }
    }

    private class UnpreparedPlayer {
        private val type = Class.forName("com.miklushov.wordwisp.ui.ClickPlayer")
        private val player = type.getDeclaredConstructor().apply { isAccessible = true }.newInstance()

        fun prepare() {
            java.util.concurrent.CompletableFuture.runAsync {
                type.getDeclaredMethod("prepare").apply { isAccessible = true }.invoke(player)
            }.get(5, TimeUnit.SECONDS)
        }

        fun play(beat: Beat, index: Int = 0) {
            type.getDeclaredMethod("play", Beat::class.java, Int::class.javaPrimitiveType)
                .apply { isAccessible = true }.invoke(player, beat, index)
        }

        fun close() {
            type.getDeclaredMethod("close").apply { isAccessible = true }.invoke(player)
        }
    }

    private fun homeDrag(restart: Boolean = false, verify: (DragTrace) -> Unit) = f101Window { prefs ->
        check(prefs.edit().putString("difficulty", "EASY")
            .putBoolean("sound", true).putBoolean("haptics", true).commit())
        val host = requireNotNull(activity)
        val engine = host.assets.readEngine("en")
        setContent {
            recordHaptics { App(engine, prefs, today = { launchDate.plusDays(5) }) }
        }
        val slider = onNodeWithTag("difficulty").assertIsDisplayed()
        val gate = if (restart) F194WarmupGate() else null
        try {
            if (gate != null) {
                runOnUiThread {
                    val lifecycle = host.lifecycle as LifecycleRegistry
                    lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
                    lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
                    F194Trace.gate = gate
                    lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_START)
                    lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
                }
                waitForIdle()
                // Hold the restarted bank at its first write until the finger crosses.
                assertTrue("Restarted bank reached its first off-main write",
                    gate.entered.await(5, TimeUnit.SECONDS))
            }
            // Waiting for the worker must not age fresh crossings on the simulated clock.
            mainClock.autoAdvance = false
            F194Trace.clear()
            slider.performTouchInput { down(Offset(24f, bottom - 16f)) }
            slider.performTouchInput { moveTo(Offset(width / 3f, bottom - 16f)) }
            if (!restart) slider.performTouchInput { moveTo(Offset(width * 2 / 3f, bottom - 16f)) }
            waitForIdle()
            val expectedCrossings = if (restart) 1 else 2
            waitUntil(timeoutMillis = 5_000) { F194Trace.clips.size >= expectedCrossings }
            val trace = DragTrace(F194Trace.mainWork.toList(), F194Trace.clips.toList(),
                F194Trace.haptics.toList(), expectedCrossings)
            slider.performTouchInput { up() }
            waitForIdle()
            verify(trace)
            assertEquals("Releasing after the final crossing adds no click", trace.clips, F194Trace.clips.toList())
            assertEquals("Releasing after the final crossing adds no haptic", trace.haptics, F194Trace.haptics.toList())
        } finally {
            mainClock.autoAdvance = true
            gate?.release?.countDown()
            F194Trace.gate = null
        }
    }

    private fun assertSelectFeedback(trace: DragTrace) {
        assertEquals("Select clips while held", selectClips.take(trace.crossings), trace.clips)
        assertEquals("Select haptics while held", List(trace.crossings) { Haptic.SEGMENT_TICK }, trace.haptics)
    }

    private fun assertOffMain(trace: DragTrace) {
        assertEquals("Audio work on main during held crossings", emptyList<String>(), trace.mainWork)
    }

    private data class DragTrace(
        val mainWork: List<String>, val clips: List<Int>, val haptics: List<Int>, val crossings: Int,
    )

    // PCM content hashes from the 0.7.1 clips. Keep expectations independent of live synthesis.
    private val selectClips = listOf(-1519166913, -1232494529)
    private val beatClips = listOf(
        selectClips[1], -2042576925, -1329129598, -2104425738, -1753146966,
        -1912407970, 1071139007, -1773385402, 665652531,
    )
}

internal class F194WarmupGate {
    val claimed = AtomicBoolean()
    val entered = CountDownLatch(1)
    val release = CountDownLatch(1)
}

internal object F194Trace {
    val work = ConcurrentLinkedQueue<Pair<String, Thread>>()
    val playing = java.util.concurrent.ConcurrentHashMap.newKeySet<F194Track>()
    @Volatile var onStop: (() -> Unit)? = null
    val clips = ConcurrentLinkedQueue<Int>()
    val mainWork = ConcurrentLinkedQueue<String>()
    val haptics = ConcurrentLinkedQueue<Int>()
    @Volatile var gate: F194WarmupGate? = null

    fun clear() {
        work.clear()
        playing.clear()
        clips.clear()
        mainWork.clear()
        haptics.clear()
    }

    fun onMain() = Thread.currentThread() === Looper.getMainLooper().thread

    fun audio(operation: String) {
        work += operation to Thread.currentThread()
        if (onMain()) mainWork += operation
    }
}

@ForType(AudioTrack.Builder::class)
internal interface F194DirectBuilder {
    @Direct fun build(): AudioTrack
}

@Implements(AudioTrack.Builder::class)
internal class F194Builder {
    @RealObject private lateinit var real: AudioTrack.Builder

    @Implementation fun build(): AudioTrack {
        F194Trace.audio("AudioTrack.Builder.build")
        return reflector(F194DirectBuilder::class.java, real).build()
    }
}

@Implements(AudioTrack::class)
internal class F194Track : ShadowAudioTrack() {
    private var fingerprint: Int? = null

    @Implementation override fun native_setup(
        reference: Any?, attributes: Any?, rate: IntArray, mask: Int, indexMask: Int, format: Int,
        bufferSize: Int, mode: Int, session: IntArray, parcel: Parcel, pointer: Long,
        offload: Boolean, encapsulation: Int, tuner: Any?, attribution: String,
    ): Int {
        F194Trace.audio("AudioTrack constructor")
        return super.native_setup(reference, attributes, rate, mask, indexMask, format, bufferSize,
            mode, session, parcel, pointer, offload, encapsulation, tuner, attribution)
    }

    @Implementation override fun play() {
        F194Trace.audio("AudioTrack.play")
        F194Trace.playing += this
        F194Trace.clips += checkNotNull(fingerprint) { "Playback without PCM" }
    }

    @Implementation fun stop() {
        F194Trace.audio("AudioTrack.stop")
        F194Trace.playing -= this
        F194Trace.onStop?.invoke()
    }

    @Implementation fun reloadStaticData(): Int {
        F194Trace.audio("AudioTrack.reloadStaticData")
        return AudioTrack.SUCCESS
    }

    @Implementation fun write(data: ShortArray, offset: Int, size: Int): Int =
        write(data, offset, size, AudioTrack.WRITE_BLOCKING)

    @Implementation fun write(data: ShortArray, offset: Int, size: Int, mode: Int): Int {
        recordWrite(data.copyOfRange(offset, offset + size))
        return size
    }

    @Implementation fun write(data: ByteArray, offset: Int, size: Int): Int =
        write(data, offset, size, AudioTrack.WRITE_BLOCKING)

    @Implementation fun write(data: ByteArray, offset: Int, size: Int, mode: Int): Int =
        write(ByteBuffer.wrap(data, offset, size), size, mode)

    @Implementation fun write(data: FloatArray, offset: Int, size: Int, mode: Int): Int {
        val pcm = ShortArray(size) { (data[offset + it] * 32768f).toInt().coerceIn(-32768, 32767).toShort() }
        recordWrite(pcm)
        return size
    }

    @Implementation fun write(data: ByteBuffer, size: Int, mode: Int, timestamp: Long): Int =
        write(data, size, mode)

    @Implementation fun write(data: ByteBuffer, size: Int, mode: Int): Int {
        val pcm = ShortArray(size / 2)
        data.duplicate().order(ByteOrder.nativeOrder()).asShortBuffer().get(pcm)
        recordWrite(pcm)
        data.position(data.position() + size)
        return size
    }

    private fun recordWrite(samples: ShortArray) {
        F194Trace.audio("AudioTrack.write")
        val gate = F194Trace.gate
        if (gate != null && !F194Trace.onMain() && gate.claimed.compareAndSet(false, true)) {
            gate.entered.countDown()
            check(gate.release.await(15, TimeUnit.SECONDS)) { "Test did not release bank preparation" }
        }
        fingerprint = samples.contentHashCode()
    }
}

@ForType(className = "com.miklushov.wordwisp.ui.FeedbackKt")
internal interface F194DirectSynthesis {
    @Direct @Static fun synthesize(beat: Beat, index: Int): ShortArray
}

@Implements(className = "com.miklushov.wordwisp.ui.FeedbackKt", isInAndroidSdk = false)
internal class F194Synthesis {
    companion object {
        @JvmStatic @Implementation fun synthesize(beat: Beat, index: Int): ShortArray {
            F194Trace.audio("synthesize($beat, $index)")
            return reflector(F194DirectSynthesis::class.java).synthesize(beat, index)
        }
    }
}

@Composable
private fun recordHaptics(content: @Composable () -> Unit) {
    val host = LocalView.current
    val recorder = remember(host) {
        object : View(host.context) {
            override fun performHapticFeedback(effect: Int): Boolean {
                F194Trace.haptics += effect
                return host.performHapticFeedback(effect)
            }
        }
    }
    CompositionLocalProvider(LocalView provides recorder, content = content)
}
