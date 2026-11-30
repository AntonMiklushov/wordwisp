package com.miklushov.wordwisp.engine
import kotlin.math.*
import kotlin.random.Random
import org.junit.Test
private const val RATE = 48000
private const val TICK_FRAMES = RATE * 15 / 1000
enum class Beat { Select, Back, Grid, Bonus, Found, Hidden, Miss, Shuffle, Hint, Win }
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
        Beat.Hidden -> tick(.93, .64)
        Beat.Miss -> tick(.85, .78, snap = .19)
        Beat.Shuffle -> tick(1.05, .63)
        Beat.Hint -> tick(1.08, .92)
        Beat.Win -> repeat(6) { tick(.91 * 1.08.pow(it), .91, it * 70) }
    }
    return pcm
}
class S5Synth { @Test fun synth() {
    fun once(): Int { var n = 0; for (b in Beat.entries) repeat(if (b == Beat.Select || b == Beat.Back) 8 else 1) { n += synthesize(b, it).size }; return n }
    val t0 = System.nanoTime(); val n = once(); val first = (System.nanoTime() - t0) / 1e6
    repeat(20) { once() }; val t1 = System.nanoTime(); repeat(20) { once() }; val warm = (System.nanoTime() - t1) / 20e6
    java.io.File("/home/admin/toolchain/tmp/s5/synth.txt").writeText("[synth] samples=$n first=%.2f ms warm=%.2f ms\n".format(first, warm))
} }
