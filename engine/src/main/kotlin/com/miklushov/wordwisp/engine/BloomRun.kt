package com.miklushov.wordwisp.engine

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.roundToLong

// Whole-millisecond advances subtract exact ticks even when HP is saved as a Double.
private const val PICOSECONDS_PER_MS = 1_000_000_000L

// Bloom run rules (CONCEPT "Bloom (timed)" and "Bloom scoring"). Times are wall-clock epoch ms
// supplied by the app; the engine never reads a clock. HP and flow constants are starting values
// for playtesting.

object BloomRules {
    private val base = intArrayOf(10, 25, 40, 55, 75, 95)

    /** HP lost per second at [stage]. A full bar lasts 300 s at stage 1. */
    fun drainPerSecond(stage: Int, tier: Tier = Tier.MEDIUM): Double =
        (1 + 2.5 * ln(stage.toDouble())) / 300.0 * doubleArrayOf(0.7, 1.0, 1.25, 1.5)[tier.ordinal]

    /** HP gain of a grid word, or with [bonus] of an off-grid answer-list word. */
    fun restore(length: Int, bonus: Boolean, stage: Int): Double =
        restore(length, if (bonus) 0.5 else 1.0, stage)

    /** Grid gains start at 75% or more and fall logarithmically with stage; [factor] is 1.0, 0.5 or 0.3. */
    internal fun restore(length: Int, factor: Double, stage: Int): Double =
        (0.75 + 0.1 * (length - 3)).coerceAtMost(1.0) / (1 + 0.6 * ln(stage.toDouble())) * factor

    /** round5(base(length) × rarity × (1 + flow) × (1 + 0.1 × (stage − 1)) × (bonus ? 0.5 : 1)). */
    fun points(length: Int, rank: Int, flow: Double, stage: Int, bonus: Boolean): Int {
        val rarity = if (bonus || rank == 0) 1.0 else 1.0 + 0.6 * ((log10(rank.toDouble()) - 3) / 2).coerceIn(0.0, 1.0)
        return round5(base[length - 3] * rarity * (1 + flow) * (1 + 0.1 * (stage - 1)) * if (bonus) 0.5 else 1.0)
    }

    /** round5(20 × stage × hp). */
    fun stageClear(stage: Int, hp: Double): Int = round5(20.0 * stage * hp)

    private fun round5(value: Double): Int = (value / 5).roundToInt() * 5
}

/** What a submitted word did. [points] includes a stage-clear bonus when [cleared]. */
data class BloomEvent(val trace: Trace, val points: Int, val cleared: Boolean)

/**
 * One Bloom run. Immutable; every call returns the next state. [found] is run-wide, so a word
 * scores at most once per run. [ended] is the exact epoch ms at which HP reached 0, or null.
 */
data class BloomRun(
    val seed: Long, val stage: BloomStage, val startedAt: Long,
    val hp: Double, val flow: Double, val at: Long,
    val score: Int, val found: Set<String>, val solved: Set<Int>,
    val words: Int, val longest: String, val bestFlow: Double, val ended: Long?,
    val tier: Tier = Tier.MEDIUM, val chaotic: Boolean = false,
) {
    /** State at [now]: drains HP and decays flow (time constant 10 s); ends the run when HP hits 0. */
    fun advance(now: Long): BloomRun {
        if (ended != null || now < at || (now == at && hp > 0.0)) return this
        val rate = BloomRules.drainPerSecond(stage.stage, tier)
        val ticksPerSecond = 1_000.0 * PICOSECONDS_PER_MS
        val untilEmpty = (hp / rate * ticksPerSecond).roundToLong()
        val deadline = (untilEmpty + PICOSECONDS_PER_MS - 1) / PICOSECONDS_PER_MS
        val elapsed = now - at
        val death = if (elapsed < 0 || elapsed >= deadline) at + deadline else null
        val spent = if (death != null) untilEmpty else elapsed * PICOSECONDS_PER_MS
        return copy(hp = (untilEmpty - spent) / ticksPerSecond * rate,
            flow = flow * exp(-spent / (10 * ticksPerSecond)), at = death ?: now, ended = death)
    }

    /**
     * Advances to [now], then classifies [word] (any case) against the stage with the run-wide
     * found set. A word scores once and restores HP when it solves a slot, even after a bonus trace.
     * Solving the last slot adds the stage-clear points and moves to `engine.bloomNext`.
     * Submissions after [ended] change nothing.
     */
    fun submit(engine: Engine, word: String, now: Long): Pair<BloomRun, BloomEvent> {
        val run = advance(now)
        if (run.ended != null) return run to BloomEvent(Trace.None, 0, false)
        val text = engine.normalize(word)
        val trace = engine.classify(stage, text, found)
        val grid = trace as? Trace.Grid
        if (grid != null && grid.index in solved) return run to BloomEvent(Trace.Found, 0, false)
        val bonus = trace == Trace.Bonus
        if (grid == null && !bonus) return run to BloomEvent(trace, 0, false)

        val scored = text !in found
        var points = if (scored) BloomRules.points(text.length, engine.wordRank(text), run.flow, stage.stage, bonus) else 0
        val restoreFactor = when {
            grid != null -> 1.0
            engine.isMain(text) -> 0.5
            else -> 0.3
        }
        val hp = if (scored || grid != null) (run.hp + BloomRules.restore(text.length, restoreFactor, stage.stage)).coerceAtMost(1.0) else run.hp
        val increment = 0.035 * (text.length - 1) * if (bonus) 0.5 else 1.0
        val flow = if (scored) (run.flow + increment).coerceAtMost(1.0) else run.flow
        val solvedHere = if (grid == null) solved else {
            val filled = (solved + grid.index).flatMapTo(HashSet()) { stage.words[it].cells() }
            stage.words.indices.filterTo(mutableSetOf()) { filled.containsAll(stage.words[it].cells()) }
        }
        val foundHere = if (grid == null) found + text else found + (solvedHere - solved).map { stage.words[it].word }
        val cleared = grid != null && solvedHere.size == stage.words.size
        val next = if (cleared) engine.bloomNext(seed, stage, tier, chaotic) else stage
        if (cleared) points += BloomRules.stageClear(stage.stage, hp)
        return run.copy(stage = next, hp = hp, flow = flow, score = score + points, found = foundHere,
            solved = if (cleared) next.words.indices.filterTo(HashSet()) { next.words[it].word !in next.added } else solvedHere,
            words = words + if (scored) 1 else 0, longest = if (scored && text.length > longest.length) text else longest,
            bestFlow = maxOf(bestFlow, flow)) to BloomEvent(trace, points, cleared)
    }

    companion object {
        fun start(engine: Engine, seed: Long, now: Long, tier: Tier = Tier.MEDIUM): BloomRun = start(engine, seed, now, tier, false)

        fun start(engine: Engine, seed: Long, now: Long, tier: Tier, chaotic: Boolean): BloomRun =
            BloomRun(seed, engine.bloomStart(seed, tier, chaotic), now, 0.5, 0.0, now, 0, emptySet(), emptySet(), 0, "", 0.0, null, tier, chaotic)
    }
}
