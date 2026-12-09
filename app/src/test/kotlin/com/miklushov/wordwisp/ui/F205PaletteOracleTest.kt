package com.miklushov.wordwisp.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class F205PaletteOracleTest {
    private data class Sound(val name: String, val ticks: Int, val maxMs: Int, val variants: Int = 1)

    private val palette = listOf(
        Sound("Select", 1, 20, 8),
        Sound("Back", 1, 20, 8),
        Sound("Tap", 1, 20),
        Sound("Close", 1, 20),
        Sound("On", 2, 60),
        Sound("Off", 2, 60),
        Sound("Dead", 1, 12),
        Sound("Grid", 1, 120),
        Sound("Bonus", 2, 160),
        Sound("Found", 2, 80),
        Sound("Miss", 3, 60),
        Sound("Shuffle", 1, 20, 8),
        Sound("Hint", 1, 20),
        Sound("Win", 6, 700),
        Sound("Stage", 3, 220),
        Sound("Best", 7, 900),
        Sound("End", 3, 300),
        Sound("Warn", 2, 160),
    )

    private val rate = 48_000
    private val synthesize = Class.forName("com.miklushov.wordwisp.ui.FeedbackKt")
        .getDeclaredMethod("synthesize", Beat::class.java, Int::class.javaPrimitiveType)
        .apply { isAccessible = true }

    private fun pcm(beat: Beat, index: Int) = synthesize.invoke(null, beat, index) as ShortArray
    private fun normalized(pcm: ShortArray) = pcm.map { it / 32768.0 }

    /** Milliseconds from the first sample to the last sample within 40 dB of the peak. */
    private fun audibleMs(x: List<Double>): Double {
        val peak = x.maxOf(::abs)
        val first = x.indexOfFirst { abs(it) >= peak * .01 }
        val last = x.indexOfLast { abs(it) >= peak * .01 }
        return (last - first + 1) * 1000.0 / rate
    }

    /** Energy-weighted mean frequency and share below 400 Hz (DFT at 50 Hz steps).
     * Sum bin powers over 50 ms windows so later ticks and rings also count.
     */
    private fun spectrum(x: List<Double>): Pair<Double, Double> {
        val windows = x.chunked(rate / 20)
        val bins = (50..12_000 step 50).map { f ->
            val power = windows.sumOf { window ->
                var re = 0.0
                var im = 0.0
                window.forEachIndexed { i, v ->
                    val a = 2 * PI * f * i / rate
                    re += v * cos(a)
                    im -= v * sin(a)
                }
                re * re + im * im
            }
            f to power
        }
        val total = bins.sumOf { it.second }
        return bins.sumOf { it.first * it.second } / total to
            bins.filter { it.first < 400 }.sumOf { it.second } / total
    }

    /**
     * Sample a 2 ms RMS envelope every 0.5 ms. Start above 4% of the loudest
     * window, then re-trigger on a 6 dB dip and rebound above that floor.
     * Ignore rebounds within 10 ms of the last onset to avoid double-counting a tick.
     */
    private fun onsets(x: List<Double>): List<Int> {
        val hop = rate / 2000
        val window = rate / 500
        val envelope = x.indices.step(hop).map { start ->
            val end = minOf(start + window, x.size)
            sqrt((start until end).sumOf { x[it] * x[it] } / window)
        }
        val peak = envelope.maxOrNull() ?: return emptyList()
        if (peak == 0.0) return emptyList()
        val floor = peak * .04
        val first = envelope.indexOfFirst { it >= floor }
        val hits = mutableListOf(first * hop)
        var crest = envelope[first]
        var trough = crest
        for (i in first + 1 until envelope.size) {
            val level = envelope[i]
            val sample = i * hop
            trough = minOf(trough, level)
            if (sample - hits.last() >= rate / 100 && trough * 2 <= crest &&
                level >= maxOf(floor, 2 * trough)
            ) {
                hits += sample
                crest = level
                trough = level
            } else if (level > crest) {
                crest = level
                trough = level
            }
        }
        return hits
    }

    /**
     * Estimate the sine body by the strongest Hann-windowed DFT peak from 600 to
     * 4,500 Hz at 25 Hz steps. The first tick's two halves use up to 15 ms total,
     * stopping at the next onset or the end of PCM. A move of one bin counts.
     */
    private fun bodyHz(x: List<Double>, start: Int, end: Int): Int {
        val size = end - start
        if (size < 3) return 0
        val window = (0 until size).map { i ->
            x[start + i] * (.5 - .5 * cos(2 * PI * i / (size - 1)))
        }
        if (window.all { it == 0.0 }) return 0
        return (600..4_500 step 25).maxBy { f ->
            var re = 0.0
            var im = 0.0
            window.forEachIndexed { i, v ->
                val a = 2 * PI * f * i / rate
                re += v * cos(a)
                im -= v * sin(a)
            }
            re * re + im * im
        }
    }

    private fun tickEnd(x: List<Double>, hits: List<Int>, tick: Int): Int =
        minOf(x.size, hits[tick] + 15 * rate / 1000, hits.getOrElse(tick + 1) { x.size })

    private fun firstDirection(x: List<Double>, hits: List<Int>): Int {
        val start = hits.firstOrNull() ?: return 0
        val end = tickEnd(x, hits, 0)
        val middle = (start + end) / 2
        val first = bodyHz(x, start, middle)
        val second = bodyHz(x, middle, end)
        return if (first == 0 || second == 0) 0 else second.compareTo(first)
    }

    private fun spacing(hits: List<Int>) =
        if (hits.size < 2) 0.0 else (hits.last() - hits.first()) * 1000.0 / rate / (hits.size - 1)

    private fun separated(a: Double, b: Double, ratio: Double) =
        minOf(a, b) > 0 && maxOf(a, b) >= minOf(a, b) * ratio

    private fun beat(sound: Sound, failures: MutableList<String>): Beat? =
        try {
            Beat.valueOf(sound.name)
        } catch (_: IllegalArgumentException) {
            failures += "missing Beat.${sound.name}"
            null
        }

    private fun verify(check: (MutableList<String>) -> Unit) {
        val failures = mutableListOf<String>()
        check(failures)
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    private fun eachVariant(check: (Sound, Beat, Int, ShortArray) -> String?) = verify { failures ->
        for (sound in palette) {
            val beat = beat(sound, failures) ?: continue
            repeat(sound.variants) { index ->
                val samples = pcm(beat, index)
                if (samples.isEmpty()) {
                    failures += "${sound.name}[$index]: empty PCM"
                } else {
                    check(sound, beat, index, samples)?.let { failures += "${sound.name}[$index]: $it" }
                }
            }
        }
    }

    @Test fun length() = eachVariant { sound, _, _, samples ->
        val ms = audibleMs(normalized(samples))
        "$ms ms exceeds ${sound.maxMs} ms".takeIf { ms > sound.maxMs }
    }

    @Test fun tickCount() = eachVariant { sound, _, _, samples ->
        val hits = onsets(normalized(samples)).map { it * 1000.0 / rate }
        "expected ${sound.ticks} onsets, got ${hits.size} at $hits ms".takeIf { hits.size != sound.ticks }
    }

    @Test fun crispness() = eachVariant { _, _, _, samples ->
        val (centroid, low) = spectrum(normalized(samples))
        "centroid $centroid Hz, energy below 400 Hz ${low * 100}% (expected 1200–4500 Hz and ≤15%)"
            .takeUnless { centroid in 1200.0..4500.0 && low <= .15 }
    }

    @Test fun level() = eachVariant { _, _, _, samples ->
        val peak = normalized(samples).maxOf(::abs)
        "peak $peak outside [0.05, 0.99)".takeUnless { peak >= .05 && peak < .99 }
    }

    @Test fun determinism() = eachVariant { _, beat, index, samples ->
        val first = samples.copyOf()
        "repeated synthesis changed PCM".takeUnless { first.contentEquals(pcm(beat, index)) }
    }

    private fun indexZero(failures: MutableList<String>) = palette.mapNotNull { sound ->
        val beat = beat(sound, failures) ?: return@mapNotNull null
        val x = normalized(pcm(beat, 0))
        if (x.isEmpty()) {
            failures += "${sound.name}[0]: empty PCM"
            null
        } else {
            sound.name to x
        }
    }.toMap()

    private data class Features(val ticks: Int, val spacing: Double, val centroid: Double, val ms: Double, val direction: Int)

    @Test fun pairwiseDistinctness() = verify { failures ->
        val sounds = indexZero(failures).mapValues { (_, x) ->
            val hits = onsets(x)
            Features(hits.size, spacing(hits), spectrum(x).first, audibleMs(x), firstDirection(x, hits))
        }.entries.toList()
        for ((i, a) in sounds.withIndex()) {
            for (b in sounds.drop(i + 1)) {
                val x = a.value
                val y = b.value
                if (x.ticks == y.ticks && !separated(x.spacing, y.spacing, 1.30) &&
                    !separated(x.centroid, y.centroid, 1.15) && !separated(x.ms, y.ms, 1.40) &&
                    x.direction == y.direction
                ) {
                    failures += "${a.key} / ${b.key} lack a clear margin: $x / $y"
                }
            }
        }
    }

    @Test fun opposites() = verify { failures ->
        val sounds = indexZero(failures)
        val hits = sounds.mapValues { (_, x) -> onsets(x) }
        val tap = sounds["Tap"]?.let { firstDirection(it, hits.getValue("Tap")) }
        val close = sounds["Close"]?.let { firstDirection(it, hits.getValue("Close")) }
        if (tap != null && close != null && (tap == 0 || tap != -close)) {
            failures += "Tap and Close must have opposite glides, got $tap and $close"
        }

        for ((name, direction) in listOf("On" to 1, "Off" to -1)) {
            val x = sounds[name] ?: continue
            val starts = hits.getValue(name)
            if (starts.size != 2) {
                failures += "$name must have two onsets to compare tick pitches, got ${starts.size}"
                continue
            }
            val first = bodyHz(x, starts[0], tickEnd(x, starts, 0))
            val second = bodyHz(x, starts[1], tickEnd(x, starts, 1))
            if (first == 0 || second == 0 || second.compareTo(first) != direction) {
                failures += "$name tick frequencies $first → $second Hz do not ${if (direction > 0) "rise" else "fall"}"
            }
        }

        val words = listOf("Grid", "Found", "Win")
        if (words.all { it in sounds }) {
            val counts = words.map { hits.getValue(it).size }
            // Measures the tail after the final onset so a late second tick cannot count as a ring.
            fun rings(name: String): Boolean {
                val x = sounds.getValue(name)
                val last = hits.getValue(name).lastOrNull() ?: return false
                val threshold = x.maxOf(::abs) * .01
                return x.drop(last + rate * 40 / 1000 + 1).any { abs(it) >= threshold }
            }
            if (counts.distinct().size != words.size && !(rings("Grid") && !rings("Found"))) {
                failures += "Grid / Found / Win tick counts $counts must differ or Grid alone must ring past 40 ms"
            }
        }

        if ("Miss" in hits && "End" in hits) {
            val miss = spacing(hits.getValue("Miss"))
            val end = spacing(hits.getValue("End"))
            if (!separated(miss, end, 2.0)) failures += "Miss / End onset spacing $miss / $end ms must differ by at least 2×"
        }
    }

    @Test fun variants() = verify { failures ->
        for (sound in palette.filter { it.variants > 1 }) {
            val beat = beat(sound, failures) ?: continue
            val features = (0 until sound.variants).map { index ->
                val x = normalized(pcm(beat, index))
                if (x.isEmpty()) {
                    failures += "${sound.name}[$index]: empty PCM"
                    null
                } else {
                    spectrum(x).first to audibleMs(x)
                }
            }
            for ((i, a) in features.withIndex()) {
                if (a == null) continue
                for (j in i + 1 until features.size) {
                    val b = features[j] ?: continue
                    // Centroids must differ by at least 1 Hz, or audible lengths by at least one sample.
                    if (abs(a.first - b.first) < 1.0 && a.second == b.second) {
                        failures += "${sound.name}[$i] / [$j] have matching centroid and length: $a / $b"
                    }
                }
            }
            if (sound.name == "Select" && features.all { it != null }) {
                val centroids = features.filterNotNull().map { it.first }
                if (centroids.zipWithNext().any { (a, b) -> b <= a } ||
                    centroids.last() <= centroids.first() * 1.08
                ) {
                    failures += "Select centroid must rise at each index and by more than 8% overall: $centroids"
                }
            }
        }
    }
}
