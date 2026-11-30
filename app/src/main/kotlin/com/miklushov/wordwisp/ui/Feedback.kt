package com.miklushov.wordwisp.ui

import android.media.*
import android.os.Build
import android.view.HapticFeedbackConstants as Haptic
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalView
import kotlinx.coroutines.*
import kotlin.math.*
import kotlin.random.Random

private const val RATE = 48000
private const val FRAMES = RATE * 3 / 2

internal enum class Beat { Select, Back, Grid, Bonus, Hidden, Found, Miss, Shuffle, Hint, Win }

internal val LocalFeedback = staticCompositionLocalOf<((Beat, Int) -> Unit)?> { null }

internal val softTick
    get() = if (Build.VERSION.SDK_INT >= 34) Haptic.SEGMENT_FREQUENT_TICK else Haptic.CLOCK_TICK

@Composable
internal fun rememberFeedback(settings: GameSettings = LocalGameSettings.current): (Beat, Int) -> Unit {
    LocalFeedback.current?.let { return it }
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val sound = remember { ClickPlayer() }
    var prepared by remember { mutableStateOf(false) }
    if (settings.sound && !prepared) {
        SideEffect { prepared = true }
    }
    if (prepared) LaunchedEffect(sound) { withContext(Dispatchers.Default) { sound.prepare() } }
    DisposableEffect(sound) { onDispose(sound::close) }
    return remember(view, sound, scope, settings.sound, settings.haptics) {
        feedback@{ beat, index ->
            if (settings.sound) sound.play(beat, index)
            if (!settings.haptics) return@feedback
            val tick = if (Build.VERSION.SDK_INT >= 34) Haptic.SEGMENT_TICK else Haptic.CLOCK_TICK
            val click = if (Build.VERSION.SDK_INT >= 30) Haptic.CONFIRM else Haptic.VIRTUAL_KEY
            val thud = if (Build.VERSION.SDK_INT >= 30) Haptic.REJECT else Haptic.LONG_PRESS
            view.performHapticFeedback(when (beat) {
                Beat.Select, Beat.Bonus, Beat.Win -> tick
                Beat.Back, Beat.Found, Beat.Hidden, Beat.Shuffle -> softTick
                Beat.Grid, Beat.Hint -> click
                Beat.Miss -> thud
            })
            if (beat == Beat.Grid || beat == Beat.Bonus || beat == Beat.Win) scope.launch {
                repeat(if (beat == Beat.Win) 5 else 1) {
                    delay(if (beat == Beat.Bonus) 60 else 70)
                    view.performHapticFeedback(tick)
                }
                if (beat == Beat.Win) {
                    delay(100)
                    view.performHapticFeedback(click)
                }
            }
        }
    }
}

private class ClickPlayer {
    private var bank = emptyMap<Beat, List<AudioTrack?>>()
    @Volatile private var closed = false

    fun prepare() {
        val tracks = Beat.entries.associateWith { beat ->
            List(if (beat == Beat.Select || beat == Beat.Back) 8 else 1) { index ->
                if (closed) null else loadClip(synthesize(beat, index))
            }
        }
        synchronized(this) {
            if (closed) tracks.values.flatten().forEach { it?.release() } else bank = tracks
        }
    }

    @Synchronized
    fun play(beat: Beat, index: Int) {
        val clips = bank[beat] ?: return
        val track = clips[index.coerceIn(0, clips.lastIndex)] ?: return
        runCatching {
            track.stop()
            track.reloadStaticData()
            track.play()
        }
    }

    @Synchronized
    fun close() {
        closed = true
        bank.values.flatten().forEach { it?.release() }
        bank = emptyMap()
    }
}

private fun loadClip(pcm: ShortArray): AudioTrack? {
    val track = runCatching {
        AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcm.size * 2)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()
    }.getOrNull() ?: return null
    if (runCatching { track.write(pcm, 0, pcm.size) }.getOrDefault(0) == pcm.size) return track
    track.release()
    return null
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

private fun interface Sample { fun at(seconds: Double): Double }

private fun synthesize(beat: Beat, index: Int): ShortArray {
    val mix = DoubleArray(FRAMES)
    var end = 0
    fun add(delay: Double, duration: Double, sample: Sample) {
        val start = (delay * RATE).toInt()
        val count = (duration * RATE).toInt()
        end = maxOf(end, start + count)
        repeat(count) { i -> mix[start + i] += sample.at(i.toDouble() / RATE) }
    }
    fun click(f0: Double, gain: Double = .30, decay: Double = .05, snap: Double = .05,
              delay: Double = 0.0, snapFreq: Double = 1900.0) {
        val noise = Random(29)
        val band = Biquad(snapFreq, 2.2, bandPass = true)
        var phase = 0.0
        add(delay, decay + .02) { t ->
            val envelope = when {
                t < .0015 -> gain * t / .0015
                t < decay -> gain * (.0001 / gain).pow((t - .0015) / (decay - .0015))
                else -> .0001 * (1 - (t - decay) / .02)
            }
            phase += 2 * PI * f0 / RATE * 2.2.pow(1 - minOf(1.0, t / .012))
            val x = if (t < .03) (noise.nextDouble() * 2 - 1) * (1 - t / .03).pow(3) else 0.0
            sin(phase) * envelope + snap * band.next(x)
        }
    }
    fun tail(f: Double, duration: Double, gain: Double, delay: Double) = add(delay, duration) { t ->
        val envelope = if (t < .006) gain * t / .006 else gain * (.0001 / gain).pow(t / duration)
        sin(2 * PI * f * t) * envelope
    }
    val step = 1.045.pow(index)
    when (beat) {
        Beat.Select -> click(150 * step)
        Beat.Back -> click(130 * step, .18, snap = .025)
        Beat.Grid -> {
            click(105.0, .36, .09)
            click(158.0, .26, .08, delay = .07)
            tail(210.0, .35, .025, .07)
        }
        Beat.Bonus -> {
            click(190.0, .22)
            click(240.0, .20, delay = .06)
        }
        Beat.Found -> click(140.0, .16, snap = .02)
        Beat.Hidden -> click(105.0, .13, snap = .014)
        Beat.Miss -> click(80.0, .30, .08, .012, snapFreq = 600.0)
        Beat.Shuffle -> click(210.0, .10, .03, .03)
        Beat.Hint -> click(175.0, .22, .06)
        Beat.Win -> {
            repeat(6) { click(120 * 1.12.pow(it), .24, delay = it * .07) }
            listOf(110.0, 165.0, 220.0).forEachIndexed { i, f -> tail(f, .9, .035, .45 + i * .02) }
        }
    }
    val lowPass = Biquad(3200.0, 1.4142, bandPass = false)
    return ShortArray(minOf(FRAMES, end + RATE / 100)) { i ->
        (lowPass.next(mix[i]).coerceIn(-1.0, 1.0) * Short.MAX_VALUE).toInt().toShort()
    }
}
