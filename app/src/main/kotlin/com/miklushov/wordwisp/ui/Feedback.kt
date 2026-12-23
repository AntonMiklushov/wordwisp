package com.miklushov.wordwisp.ui

import android.media.*
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.HapticFeedbackConstants as Haptic
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.SoundEffect
import androidx.lifecycle.Lifecycle
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import kotlin.math.*
import kotlin.random.Random

private const val RATE = 48000

internal enum class Beat { Select, Back, Tap, Close, On, Off, Dead, Grid, Bonus, Found, Miss, Shuffle, Hint, Win, Stage, Best, End, Warn }

// Counts requests the lifecycle gate lets through, with sound and haptics on or off.
internal var feedbackRequests = 0

// Counts a request and opens it on the touch being dispatched, which the caller then settles.
internal fun request(): Gesture? {
    feedbackRequests++
    return gesture?.also { it.register() }
}

/** The overall volume in percent. The clips are made for the full one; the usual one plays them as set by ear. */
internal val VOLUMES = 0..100
internal const val USUAL_VOLUME = 60
// Squared, so that equal turns of the knob sound like equal steps.
internal fun gain(volume: Int) = (volume / 100f).pow(2)

private val mainThread by lazy { Handler(Looper.getMainLooper()) }

internal val LocalFeedback = staticCompositionLocalOf<((Beat, Int) -> Unit)?> { null }

// Every press has its own beat; the phone's touch sound, which clickable plays when it is on, would double it.
internal object NoTouchSound : SoundEffect {
    override fun playClickSound() = Unit
}

internal val softTick
    get() = if (Build.VERSION.SDK_INT >= 34) Haptic.SEGMENT_FREQUENT_TICK else Haptic.CLOCK_TICK

@Composable
internal fun rememberFeedback(settings: GameSettings = LocalGameSettings.current): (Beat, Int) -> Unit {
    LocalFeedback.current?.let { return it }
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val lifecycle = activityLifecycle()
    var sound by remember { mutableStateOf<ClickPlayer?>(null) }
    val wanted by rememberUpdatedState(settings.sound)
    val volume by rememberUpdatedState(settings.volume)
    // The player outlives the sound switch, so the Off that turns it is not cut short.
    DisposableEffect(lifecycle) {
        fun close() {
            sound?.close()
            sound = null
        }
        if (lifecycle == null) sound = ClickPlayer()
        observe(lifecycle, dispose = ::close) { event ->
            if (event == Lifecycle.Event.ON_START) sound = ClickPlayer()
            if (event == Lifecycle.Event.ON_STOP) {
                scope.coroutineContext.cancelChildren()
                close()
            }
        }
    }
    sound?.takeIf { settings.sound }?.let { player ->
        LaunchedEffect(player) { withContext(Dispatchers.Default) { player.prepare() } }
    }
    return remember(view, lifecycle, scope, settings.haptics) {
        feedback@{ beat, index ->
            if (lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) == false) return@feedback
            val touch = request()
            // With no sound to wait for, the cue counts as given.
            sound.takeIf { wanted }?.run { gain = gain(volume); play(beat, index) } ?: touch?.settle(true)
            if (!settings.haptics) return@feedback
            val tick = if (Build.VERSION.SDK_INT >= 34) Haptic.SEGMENT_TICK else Haptic.CLOCK_TICK
            val click = if (Build.VERSION.SDK_INT >= 30) Haptic.CONFIRM else Haptic.VIRTUAL_KEY
            val thud = if (Build.VERSION.SDK_INT >= 30) Haptic.REJECT else Haptic.LONG_PRESS
            view.performHapticFeedback(when (beat) {
                Beat.Select, Beat.Bonus, Beat.Win, Beat.Stage, Beat.Best -> tick
                Beat.Back, Beat.Found, Beat.Shuffle, Beat.Tap, Beat.Close, Beat.On, Beat.Off, Beat.Dead, Beat.End, Beat.Warn -> softTick
                Beat.Grid, Beat.Hint -> click
                Beat.Miss -> thud
            })
            if (beat == Beat.Grid || beat == Beat.Bonus || beat == Beat.Win) scope.launch {
                repeat(if (beat == Beat.Win) 5 else 1) {
                    delay(if (beat == Beat.Bonus) 60 else 70)
                    view.performHapticFeedback(tick)
                }
            }
        }
    }
}

// One shared daemon thread keeps clicks in order for every player; prepare stays off it so a first tap never waits for the bank.
private val audio by lazy { Executors.newSingleThreadExecutor { Thread(it, "wordwisp-audio").apply { isDaemon = true } } }

private class ClickPlayer {
    private var bank = emptyMap<Beat, List<AudioTrack?>>()
    private var fallback: AudioTrack? = null
    private val allocated = mutableSetOf<AudioTrack>()
    @Volatile var gain = 1f
    @Volatile private var closed = false
    private val warmed = AtomicBoolean()

    fun prepare() {
        // Once: the sound switch asks again each time it turns on.
        if (!warmed.compareAndSet(false, true)) return
        val tracks = Beat.entries.associateWith { beat ->
            List(if (beat == Beat.Select || beat == Beat.Back || beat == Beat.Shuffle) 8 else 1) { index ->
                if (closed) null else loadClip(synthesize(beat, index))
            }
        }
        synchronized(this) {
            if (!closed) bank = tracks
        }
    }

    fun play(beat: Beat, index: Int) {
        val asked = SystemClock.uptimeMillis()
        val touch = gesture
        audio.execute {
            val sounded = start(beat, index, asked)
            if (touch != null) mainThread.post { touch.settle(sounded) }
        }
    }

    @Synchronized
    // False: a Select dropped as late.
    private fun start(beat: Beat, index: Int, asked: Long): Boolean {
        if (closed) return true
        if (beat == Beat.Select && SystemClock.uptimeMillis() - asked >= 100) return false
        val clips = bank[beat]
        val track = if (clips != null) clips[index.coerceIn(0, clips.lastIndex)] else {
            fallback?.let(::release)
            // Release may take a Select tick past 100 ms; recheck before synthesis. The first tap can arrive before the asynchronous bank is ready.
            if (beat == Beat.Select && SystemClock.uptimeMillis() - asked >= 100) return false
            loadClip(synthesize(beat, index.coerceIn(0, 7)), immediate = true).also { fallback = it }
        } ?: return true
        // A late select tick would be noticed, whether the queue or the fallback build delayed it.
        if (beat == Beat.Select && SystemClock.uptimeMillis() - asked >= 100) return false
        runCatching {
            track.stop()
            track.reloadStaticData()
            track.setVolume(gain)
            track.play()
        }
        return true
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

// Palette: tick (noise transient plus sine body, optional glide), ring (decaying sine), plink = tick + ring.
private fun synthesize(beat: Beat, index: Int): ShortArray {
    var mix = DoubleArray(0)
    fun grow(frames: Int) {
        if (frames > mix.size) mix = mix.copyOf(frames)
    }
    fun tick(pitch: Double, gain: Double, delayMs: Int = 0, snap: Double = .30, band: Double = 3000.0,
        body: Double = 1450.0, glide: Double = 1.0, twiceQ: Double = 3.0, ms: Int = 15) {
        val start = delayMs * RATE / 1000
        val frames = ms * RATE / 1000
        grow(start + frames)
        val noise = Random(29)
        val bandPass = Biquad(band * pitch, twiceQ, bandPass = true)
        val lowPass = Biquad(10_000.0, sqrt(2.0), bandPass = false)
        val highPass = 1 - exp(-2 * PI * 350 / RATE)
        var low = 0.0
        var phase = 0.0
        repeat(frames) { i ->
            val t = i.toDouble() / RATE
            val attackAndFade = minOf(1.0, t / .0003, (ms / 1000.0 - t) / .002)
            val transient = snap * bandPass.next(noise.nextDouble() * 2 - 1) * exp(-t / .0018)
            val sine = .11 * sin(phase) * exp(-t / .003)
            phase += 2 * PI * body * pitch * glide.pow(t / .015) / RATE
            val sample = (transient + sine) * attackAndFade * gain
            low += highPass * (sample - low)
            mix[start + i] += lowPass.next(sample - low)
        }
    }
    fun ring(hz: Double, gain: Double, delayMs: Int, tauMs: Double) {
        val start = delayMs * RATE / 1000
        val frames = (6 * tauMs * RATE / 1000).toInt()
        grow(start + frames)
        repeat(frames) { i ->
            val t = i.toDouble() / RATE
            mix[start + i] += gain * sin(2 * PI * hz * t) * minOf(1.0, t / .002) * exp(-t / (tauMs / 1000))
        }
    }
    fun plink(pitch: Double, gain: Double, delayMs: Int, hz: Double, tauMs: Double = 22.0) {
        tick(pitch, gain, delayMs)
        ring(hz, gain * .2, delayMs, tauMs)
    }
    val step = 1.04.pow(index)
    val scale = doubleArrayOf(1.0, 1.125, 1.25, 1.5, 1.667, 2.0)
    when (beat) {
        Beat.Select -> tick(step, 1.0)
        Beat.Back -> tick(step, .70, body = 1334.0, glide = .6)
        Beat.Tap -> tick(.92, .85, band = 1800.0, body = 1100.0, glide = 1.4, twiceQ = 1.2)
        Beat.Close -> tick(1.0, .60, band = 1500.0, body = 900.0, glide = .7, twiceQ = 1.2)
        Beat.On -> repeat(2) { tick(1.0 + .25 * it, .80, it * 28, glide = 1.3) }
        Beat.Off -> repeat(2) { tick(1.15 - .25 * it, .55, it * 28, glide = .75) }
        Beat.Dead -> tick(.9, .60, snap = .20, band = 2000.0, body = 1300.0, ms = 9)
        Beat.Grid -> plink(1.0, .9, 0, 2200.0)
        Beat.Bonus -> {
            plink(1.0, .75, 0, 2200.0, 20.0)
            plink(1.2, .70, 50, 3300.0, 20.0)
        }
        Beat.Found -> repeat(2) { tick(.8, .5 - .05 * it, it * 40, snap = .15) }
        Beat.Miss -> repeat(3) { tick(.85, .78, it * 16, snap = .19) }
        Beat.Shuffle -> tick(.8 * 1.07.pow(index * 3 % 8), .63, band = 2600.0 + 150 * (index * 5 % 8))
        Beat.Hint -> tick(.95, .92, band = 4000.0, body = 2600.0, twiceQ = 6.0)
        Beat.Win -> repeat(6) { plink(.9 * sqrt(scale[it]), .85, it * 70, 1500 * scale[it], if (it == 5) 60.0 else 20.0) }
        Beat.Stage -> repeat(3) { plink(1.0 + .12 * it, .85, it * 45, 2000 * scale[it * 2], 18.0) }
        Beat.Best -> {
            repeat(6) { plink(.9 * sqrt(scale[it]), .85, it * 70, 1500 * scale[it], 20.0) }
            plink(1.4, .85, 420, 3900.0, 90.0)
        }
        Beat.End -> repeat(3) { tick(1.0 - .14 * it, .60, it * 90, glide = .8) }
        Beat.Warn -> repeat(2) { tick(.8 - .1 * it, .55, it * 110) }
    }
    val loud = 1 / gain(USUAL_VOLUME)
    return ShortArray(mix.size) { ((mix[it] * loud).coerceIn(-1.0, 1.0) * Short.MAX_VALUE).roundToInt().toShort() }
}
