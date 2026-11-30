package com.miklushov.wordwisp.engine

import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

// Bloom run rules (CONCEPT "Bloom (timed)" and "Bloom scoring"). Times are wall-clock epoch ms
// supplied by the app; the engine never reads a clock. HP and flow constants are starting values
// for playtesting.

object BloomRules {
    private val base = intArrayOf(10, 25, 40, 55, 75, 95)

    /** HP lost per second at [stage]: a full bar lasts 45 s at stage 1, 8% faster per stage. */
    fun drainPerSecond(stage: Int): Double = 1.08.pow(stage - 1) / 45.0

    /** HP restored by a word: 0.03 per letter for a grid word, half for a bonus word; HP caps at 1. */
    fun restore(length: Int, bonus: Boolean): Double = 0.03 * length * if (bonus) 0.5 else 1.0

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
) {
    /** State at [now]: drains HP and decays flow (time constant 10 s); ends the run when HP hits 0. */
    fun advance(now: Long): BloomRun {
        if (ended != null || now <= at) return this
        val rate = BloomRules.drainPerSecond(stage.stage)
        val untilEmpty = hp / rate * 1_000
        val elapsed = now.toDouble() - at
        val death = if (elapsed >= untilEmpty) at + ceil(untilEmpty).toLong() else null
        return copy(hp = if (death != null) 0.0 else hp - rate * (elapsed / 1_000),
            flow = flow * exp(-minOf(elapsed, untilEmpty) / 10_000), at = death ?: now, ended = death)
    }

    /**
     * Advances to [now], then classifies [word] (any case) against the stage with the run-wide
     * found set. Grid words and bonus/hidden words score and restore HP; when the last grid word of
     * the stage is solved, adds the stage-clear points and moves to `engine.bloomNext`.
     * Submissions after [ended] change nothing.
     */
    fun submit(engine: Engine, word: String, now: Long): Pair<BloomRun, BloomEvent> {
        val run = advance(now)
        if (run.ended != null) return run to BloomEvent(Trace.None, 0, false)
        val text = engine.normalize(word)
        val trace = engine.classify(stage, text, found)
        val grid = trace as? Trace.Grid
        if (grid != null && grid.index in solved) return run to BloomEvent(Trace.Found, 0, false)
        val bonus = trace == Trace.Bonus || trace == Trace.Hidden
        if (grid == null && !bonus) return run to BloomEvent(trace, 0, false)

        val scored = text !in found
        var points = if (scored) BloomRules.points(text.length, engine.wordRank(text), run.flow, stage.stage, bonus) else 0
        val hp = if (scored) (run.hp + BloomRules.restore(text.length, bonus)).coerceAtMost(1.0) else run.hp
        val increment = 0.035 * (text.length - 1) * if (bonus) 0.5 else 1.0
        val flow = if (scored) (run.flow + increment).coerceAtMost(1.0) else run.flow
        val solvedHere = if (grid == null) solved else {
            val filled = (solved + grid.index).flatMapTo(HashSet()) { stage.words[it].cells() }
            stage.words.indices.filterTo(mutableSetOf()) { filled.containsAll(stage.words[it].cells()) }
        }
        val foundHere = if (grid == null) found + text else found + (solvedHere - solved).map { stage.words[it].word }
        val cleared = grid != null && solvedHere.size == stage.words.size
        val next = if (cleared) engine.bloomNext(seed, stage) else stage
        if (cleared) points += BloomRules.stageClear(stage.stage, hp)
        return run.copy(stage = next, hp = hp, flow = flow, score = score + points, found = foundHere,
            solved = if (cleared) next.words.indices.filterTo(HashSet()) { next.words[it].word !in next.added } else solvedHere,
            words = words + if (scored) 1 else 0, longest = if (scored && text.length > longest.length) text else longest,
            bestFlow = maxOf(bestFlow, flow)) to BloomEvent(trace, points, cleared)
    }

    companion object {
        fun start(engine: Engine, seed: Long, now: Long): BloomRun =
            BloomRun(seed, engine.bloomStart(seed), now, 1.0, 0.0, now, 0, emptySet(), emptySet(), 0, "", 0.0, null)
    }
}
