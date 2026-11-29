package com.miklushov.wordwisp.engine

// Public engine API. Spec: design/generator/FINAL.md §1 and §10.

enum class Tier { EASY, MEDIUM, HARD, EXPERT }

data class Cell(val r: Int, val c: Int)

/** A grid word starting at row [r], column [c]; [dir] 0 = across, 1 = down. */
data class Placed(val word: String, val r: Int, val c: Int, val dir: Int) {
    fun cells(): List<Cell> = word.indices.map { if (dir == 0) Cell(r, c + it) else Cell(r + it, c) }
}

/**
 * [reveal]: cells shown at start. [autoFound]: indices into [words] of fully crossed words;
 * each counts as found when its last cell fills (FINAL §3.3).
 */
data class Level(
    val tier: Tier, val wheel: String, val root: String, val words: List<Placed>,
    val reveal: List<Cell>, val autoFound: List<Int>, val difficulty: Double,
    val step: Int, val ops: Int,
)

sealed interface Trace {
    data class Grid(val index: Int) : Trace
    data object Bonus : Trace
    data object Hidden : Trace
    data object Found : Trace
    data object None : Trace
}

class Engine(lexicon: ByteArray, certified: ByteArray, dailies: ByteArray) {
    private val lex = Lexicon(lexicon)
    private val roots = readCertified(certified, lex)
    private val calendar = DailyArchive(dailies, lex)

    fun endless(tier: Tier, index: Int): Level = generate(lex, tier, roots[tier.ordinal], index)
    fun daily(day: Int): Level = calendar[day]
    fun classify(level: Level, traced: String, found: Set<String>): Trace = lex.classify(level, traced, found)
}
