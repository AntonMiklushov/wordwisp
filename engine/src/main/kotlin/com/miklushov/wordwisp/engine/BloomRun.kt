package com.miklushov.wordwisp.engine

// Bloom run rules (CONCEPT "Bloom (timed)" and "Bloom scoring"). Times are wall-clock epoch ms
// supplied by the app; the engine never reads a clock. HP and flow constants are starting values
// for playtesting.

object BloomRules {
    /** HP lost per second at [stage]: a full bar lasts 45 s at stage 1, 8% faster per stage. */
    fun drainPerSecond(stage: Int): Double = TODO()

    /** HP restored by a word: 0.03 per letter for a grid word, half for a bonus word; HP caps at 1. */
    fun restore(length: Int, bonus: Boolean): Double = TODO()

    /** round5(base(length) × rarity × (1 + flow) × (1 + 0.1 × (stage − 1)) × (bonus ? 0.5 : 1)). */
    fun points(length: Int, rank: Int, flow: Double, stage: Int, bonus: Boolean): Int = TODO()

    /** round5(20 × stage × hp). */
    fun stageClear(stage: Int, hp: Double): Int = TODO()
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
    fun advance(now: Long): BloomRun = TODO()

    /**
     * Advances to [now], then classifies [word] (any case) against the stage with the run-wide
     * found set. Grid words and bonus/hidden words score and restore HP; when the last grid word of
     * the stage is solved, adds the stage-clear points and moves to `engine.bloomNext`.
     * Submissions after [ended] change nothing.
     */
    fun submit(engine: Engine, word: String, now: Long): Pair<BloomRun, BloomEvent> = TODO()

    companion object {
        fun start(engine: Engine, seed: Long, now: Long): BloomRun = TODO()
    }
}
