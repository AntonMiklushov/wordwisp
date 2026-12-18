package com.miklushov.wordwisp.engine

// Public engine API. Spec: design/generator/FINAL.md §1 and §10.

enum class Tier { EASY, MEDIUM, HARD, EXPERT }

const val GEN_VERSION = 2

data class Cell(val r: Int, val c: Int)

/** A grid word starting at row [r], column [c]; [dir] 0 = across, 1 = down. */
data class Placed(val word: String, val r: Int, val c: Int, val dir: Int) {
    fun cells(): List<Cell> = word.indices.map { if (dir == 0) Cell(r, c + it) else Cell(r + it, c) }
}

/**
 * [reveal]: always empty, no letters are open at the start. [autoFound]: indices into [words] of fully crossed words;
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
    data object Found : Trace
    data object None : Trace
}

data class ShapeError(val message: String, val cells: List<Cell>)

sealed interface CustomResult {
    data class Filled(val level: Level) : CustomResult
    data class Invalid(val errors: List<ShapeError>) : CustomResult
    data class NoFill(val region: List<Cell>) : CustomResult
}

data class Decoded(val cells: Set<Cell>, val seed: Int, val genVersion: Int, val dictVersion: Int, val language: String = "en",
    val chaotic: Boolean = false) {
    /** A Russian board with ё as a letter of its own. */
    val yo: Boolean get() = language == "ru" && dictVersion == RUSSIAN_YO_DICTIONARY_VERSION
}

enum class BloomKind { START, GROW, BRIDGE, SWAP, DISSOLVE, SWAP8, RESET }

/** Save the run seed and this value to resume from this stage. */
data class BloomStage(
    val stage: Int, val kind: BloomKind, val wheel: String, val words: List<Placed>,
    val added: List<String>, val dissolved: List<String>, val tabu: List<String>, val used: List<String>,
    val ops: Int, val tried: Int,
)

// Every phone makes the same Dailies: one salt, never the install's.
private const val DAILY_SALT = 0x4441494c5bL

class Engine(lexicon: ByteArray, certified: ByteArray, yo: ByteArray? = null) {
    private val lex = Lexicon(lexicon, yo)
    /** Ё is a letter of its own. */
    val yo: Boolean get() = lex.alphabet == Alphabet.RUSSIAN_YO
    val language: String get() = if (lex.alphabet.russian) "ru" else "en"
    private val pools = readCertified(certified, lex)
    private val blooms = listOf(false, true).map { chaotic -> Tier.entries.map { tier -> lazy { Bloom(lex, tier, chaotic = chaotic) } } }
    private var nextBloom: Pair<List<Any>, Lazy<BloomStage>>? = null

    fun endless(tier: Tier, index: Int): Level = endless(tier, index, 0L)

    /** [chaotic]: the chaos words are grid words too, and some levels are rooted in one. */
    fun endless(tier: Tier, index: Int, salt: Long, chaotic: Boolean = false): Level =
        generate(lex, tier, pools[tier.ordinal], index, salt, chaotic)

    /** The Daily of zero-based [day] (day 0 is a Monday), the same wherever generator and dictionary versions are. */
    fun daily(tier: Tier, day: Int): Level {
        require(day >= 0) { "Daily day out of range: $day" }
        // No gentle openings: their shuffled first cycle would also bring a wheel back within 60 days.
        return generate(lex, tier, pools[tier.ordinal].copy(openingCount = 0), day, DAILY_SALT)
    }
    fun classify(level: Level, traced: String, found: Set<String>): Trace = lex.classify(level.words, level.wheel, traced, found)
    /** Whether the dictionary alone takes [word] as a bonus word, whatever the board. */
    fun accepts(word: String): Boolean = normalize(word).let { lex.classify(emptyList(), it, it, emptySet()) == Trace.Bonus }
    internal fun classify(stage: BloomStage, traced: String, found: Set<String>): Trace =
        lex.classify(stage.words, stage.wheel, traced, found)
    internal fun normalize(word: String): String = lex.alphabet.normalize(word)
    /** Whether 0.6.5 had the word on grids: Bloom restores more for these. */
    internal fun isMain(normalized: String): Boolean = lex.has(lex.id(normalized), MAIN)
    fun spelling(folded: String): String = lex.spelling(folded)
    fun wordRank(word: String): Int = lex.rank.getOrElse(
        lex.id(if (lex.alphabet.russian) normalize(word) else word),
    ) { 0 }
    fun shapeErrors(shape: Set<Cell>): List<ShapeError> = findShapeErrors(shape)
    fun custom(shape: Set<Cell>, seed: Int): CustomResult = custom(shape, seed, false)
    fun custom(shape: Set<Cell>, seed: Int, chaotic: Boolean): CustomResult = customFill(lex, shape, seed, chaotic)
    fun bloomStart(seed: Long, tier: Tier = Tier.MEDIUM, chaotic: Boolean = false): BloomStage =
        blooms[if (chaotic) 1 else 0][tier.ordinal].value.start(seed)
    fun bloomNext(seed: Long, prev: BloomStage, tier: Tier = Tier.MEDIUM, chaotic: Boolean = false): BloomStage {
        val key = listOf(seed, prev, tier, chaotic)
        val next = synchronized(this) {
            nextBloom?.takeIf { it.first == key }?.second
                ?: lazy { blooms[if (chaotic) 1 else 0][tier.ordinal].value.next(seed, prev) }.also { nextBloom = key to it }
        }
        return next.value
    }
}
