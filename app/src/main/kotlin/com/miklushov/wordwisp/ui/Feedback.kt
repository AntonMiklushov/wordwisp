package com.miklushov.wordwisp.ui

import android.media.*
import android.os.Build
import android.os.SystemClock
import android.view.HapticFeedbackConstants as Haptic
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import kotlinx.coroutines.*
import kotlin.math.*
import kotlin.random.Random

private const val RATE = 48000
private const val TICK_FRAMES = RATE * 15 / 1000

internal enum class Beat { Select, Back, Grid, Bonus, Found, Miss, Shuffle, Hint, Win }

// Counts requests, not playbacks, so a gesture can tell whether anything has answered it.
internal var feedbackRequests = 0

internal val LocalFeedback = staticCompositionLocalOf<((Beat, Int) -> Unit)?> { null }

internal val softTick
    get() = if (Build.VERSION.SDK_INT >= 34) Haptic.SEGMENT_FREQUENT_TICK else Haptic.CLOCK_TICK

@Composable
internal fun rememberFeedback(settings: GameSettings = LocalGameSettings.current): (Beat, Int) -> Unit {
    LocalFeedback.current?.let { return it }
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val lifecycle = activityLifecycle()
    var sound by remember { mutableStateOf<ClickPlayer?>(null) }
    DisposableEffect(lifecycle, settings.sound) {
        fun close() {
            sound?.close()
            sound = null
        }
        if (lifecycle == null && settings.sound) sound = ClickPlayer()
        observe(lifecycle, dispose = ::close) { event ->
            if (event == Lifecycle.Event.ON_START && settings.sound) sound = ClickPlayer()
            if (event == Lifecycle.Event.ON_STOP) {
                scope.coroutineContext.cancelChildren()
                close()
            }
        }
    }
    sound?.let { player ->
        LaunchedEffect(player) { withContext(Dispatchers.Default) { player.prepare() } }
    }
    return remember(view, lifecycle, scope, settings.haptics) {
        feedback@{ beat, index ->
            feedbackRequests++
            if (lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) == false) return@feedback
            sound?.play(beat, index)
            if (!settings.haptics) return@feedback
            val tick = if (Build.VERSION.SDK_INT >= 34) Haptic.SEGMENT_TICK else Haptic.CLOCK_TICK
            val click = if (Build.VERSION.SDK_INT >= 30) Haptic.CONFIRM else Haptic.VIRTUAL_KEY
            val thud = if (Build.VERSION.SDK_INT >= 30) Haptic.REJECT else Haptic.LONG_PRESS
            view.performHapticFeedback(when (beat) {
                Beat.Select, Beat.Bonus, Beat.Win -> tick
                Beat.Back, Beat.Found, Beat.Shuffle -> softTick
                Beat.Grid, Beat.Hint -> click
                Beat.Miss -> thud
            })
            val repeats = when (beat) {
                Beat.Win -> 5
                Beat.Grid, Beat.Bonus -> 1
                Beat.Shuffle -> index - 1
                else -> 0
            }
            if (repeats > 0) scope.launch {
                repeat(repeats) {
                    delay(when (beat) { Beat.Shuffle -> 35; Beat.Bonus -> 60; else -> 70 })
                    view.performHapticFeedback(if (beat == Beat.Shuffle) softTick else tick)
                }
            }
        }
    }
}

// One shared daemon thread keeps clicks in order for every player; prepare stays off it so a first tap never waits for the bank.
private val audio by lazy { Executors.newSingleThreadExecutor { Thread(it, "wordwisp-audio").apply { isDaemon = true } } }

// Select and Back step in pitch with the index; Shuffle's index is its tick count, one per wheel letter.
private fun variants(beat: Beat) = when (beat) { Beat.Select, Beat.Back -> 8; Beat.Shuffle -> 9; else -> 1 }

private class ClickPlayer {
    private var bank = emptyMap<Beat, List<AudioTrack?>>()
    private var fallback: AudioTrack? = null
    private val allocated = mutableSetOf<AudioTrack>()
    @Volatile private var closed = false

    fun prepare() {
        val tracks = Beat.entries.associateWith { beat ->
            List(variants(beat)) { index ->
                if (closed) null else loadClip(synthesize(beat, index))
            }
        }
        synchronized(this) {
            if (!closed) bank = tracks
        }
    }

    fun play(beat: Beat, index: Int) {
        val asked = SystemClock.uptimeMillis()
        audio.execute { start(beat, index, asked) }
    }

    @Synchronized
    private fun start(beat: Beat, index: Int, asked: Long) {
        if (closed) return
        if (beat == Beat.Select && SystemClock.uptimeMillis() - asked >= 100) return
        val clips = bank[beat]
        val track = if (clips != null) clips[index.coerceIn(0, clips.lastIndex)] else {
            fallback?.let(::release)
            // Release may take a Select tick past 100 ms; recheck before synthesis. The first tap can arrive before the asynchronous bank is ready.
            if (beat == Beat.Select && SystemClock.uptimeMillis() - asked >= 100) return
            loadClip(synthesize(beat, index.coerceIn(0, if (beat == Beat.Shuffle) 8 else 7)), immediate = true).also { fallback = it }
        } ?: return
        // A late select tick would be noticed, whether the queue or the fallback build delayed it.
        if (beat == Beat.Select && SystemClock.uptimeMillis() - asked >= 100) return
        runCatching {
            track.stop()
            track.reloadStaticData()
            track.play()
        }
    }

    // Releases before returning: nothing may still play or stay allocated after ON_STOP.
    @Synchronized
    fun close() {
        closed = true
        allocated.forEach(AudioTrack::stopAndRelease)
        allocated.clear()
        fallback = null
        bank = emptyMap()
    }

    @Synchronized
    private fun release(track: AudioTrack) {
        if (allocated.remove(track)) track.stopAndRelease()
    }

    private fun loadClip(pcm: ShortArray, immediate: Boolean = false): AudioTrack? {
        val bytes = pcm.size * 2
        // Register the track before writing PCM so ON_STOP can release it during the write.
        val track = synchronized(this) {
            if (closed) return null
            runCatching {
                AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(bytes)
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .build()
            }.getOrNull()?.also(allocated::add)
        } ?: return null
        val loaded = runCatching {
            if (immediate) {
                val buffer = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())
                buffer.asShortBuffer().put(pcm)
                track.write(buffer, bytes, AudioTrack.WRITE_NON_BLOCKING) == bytes
            } else track.write(pcm, 0, pcm.size) == pcm.size
        }.getOrDefault(false)
        if (loaded) return track
        release(track)
        return null
    }
}

private fun AudioTrack.stopAndRelease() {
    runCatching { stop() }
    release()
}

private class Biquad(frequency: Double, twiceQ: Double, private val bandPass: Boolean) {
    private val w = 2 * PI * frequency / RATE
    private val a = sin(w) / twiceQ
    private val b = if (bandPass) a / (1 + a) else (1 - cos(w)) / (2 * (1 + a))
    private val c = 2 * cos(w) / (1 + a)
    private val d = (1 - a) / (1 + a)
    private var x1 = 0.0
    private var x2 = 0.0
    private var y1 = 0.0
    private var y2 = 0.0

    fun next(x: Double): Double {
        val y = b * (if (bandPass) x - x2 else x + 2 * x1 + x2) + c * y1 - d * y2
        x2 = x1
        x1 = x
        y2 = y1
        y1 = y
        return y
    }
}

private fun synthesize(beat: Beat, index: Int): ShortArray {
    var pcm = ShortArray(0)
    fun tick(pitch: Double, gain: Double, delayMs: Int = 0, snap: Double = .30) {
        val start = delayMs * RATE / 1000
        pcm = pcm.copyOf(start + TICK_FRAMES)
        val noise = Random(29)
        val band = Biquad(3000 * pitch, 3.0, bandPass = true)
        val lowPass = Biquad(10_000.0, sqrt(2.0), bandPass = false)
        val highPass = 1 - exp(-2 * PI * 350 / RATE)
        var low = 0.0
        repeat(TICK_FRAMES) { i ->
            val t = i.toDouble() / RATE
            val attackAndFade = minOf(1.0, t / .0003, (.015 - t) / .002)
            val transient = snap * band.next(noise.nextDouble() * 2 - 1) * exp(-t / .0018)
            val body = .11 * sin(2 * PI * 1450 * pitch * t) * exp(-t / .003)
            val sample = (transient + body) * attackAndFade * gain
            low += highPass * (sample - low)
            pcm[start + i] = (lowPass.next(sample - low) * Short.MAX_VALUE).roundToInt().toShort()
        }
    }
    val step = 1.04.pow(index)
    when (beat) {
        Beat.Select -> tick(step, 1.0)
        Beat.Back -> tick(.92 * step, .70)
        Beat.Grid -> {
            tick(.94, 1.0)
            tick(1.12, .95, 70)
        }
        Beat.Bonus -> {
            tick(1.0, .71)
            tick(1.08, .64, 60)
        }
        Beat.Found -> tick(.96, .72)
        Beat.Miss -> tick(.85, .78, snap = .19)
        Beat.Shuffle -> repeat(maxOf(1, index)) { tick(1.05, .63, it * 35) }
        Beat.Hint -> tick(1.08, .92)
        Beat.Win -> repeat(6) { tick(.91 * 1.08.pow(it), .91, it * 70) }
    }
    return pcm
}
