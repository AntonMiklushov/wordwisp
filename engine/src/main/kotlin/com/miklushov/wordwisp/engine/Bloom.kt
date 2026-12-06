package com.miklushov.wordwisp.engine

import com.miklushov.wordwisp.engine.BloomKind.*

private const val TABU = 6
private const val NEXT_MAX = 30
// Favor common answers when a swap adds more words to the denser English bonus pool.
private const val ENGLISH_SWAP_RANK_WEIGHT = 0.23
private val growthChain = listOf(GROW to GROW, BRIDGE to BRIDGE, SWAP to SWAP,
    DISSOLVE to GROW, DISSOLVE to BRIDGE, DISSOLVE to SWAP)
private val swapChain = listOf(SWAP8 to SWAP)

private val englishRules = Rules(
    4..8, 0..99, 8_000, 2_000, 99, 0, 20_000,
    width = 10, height = 8, full = 99, scowl = 50, family = 2, beam = 1, moves = 1,
    restarts = 1, rankWeight = 0.1, fixed = true, elbow = 1.0, lengthWeight = 1.0, growthPenalty = 2.0, classic = true,
)

// Four distinct letters can spell at most 24 three-letter and 24 four-letter
// words, each with at most 4 × 4 candidate crossings on the initial word.
private const val START_MOVES = 48 * 16

// Easy scales the rank schedule by 3/5; Hard allows RARE words and Expert also prefers them.
internal class Bloom(
    private val lex: Lexicon, private val tier: Tier = Tier.MEDIUM, gated: Boolean = true, private val chaotic: Boolean = false,
) {
    private val russian = lex.alphabet == Alphabet.RUSSIAN
    private val easy = if (tier == Tier.EASY) 3 else 5
    private fun scaled(rank: Int) = rank * easy / 5
    private val ranks = (if (russian) intArrayOf(17_000, 25_000, 32_000, 40_000, 40_000)
        else intArrayOf(8_000, 10_000, 15_000, 25_000, 40_000)).map(::scaled).toIntArray()
    private val bloomRules = (if (russian) englishRules.copy(rank = ranks[0], rootRank = 12_000) else englishRules).let {
        it.copy(rootRank = scaled(it.rootRank))
    }.copy(chaotic = chaotic).let {
        when (tier) {
            Tier.HARD -> it.copy(classic = false, rareBonus = 0.01)
            Tier.EXPERT -> it.copy(classic = false, open = true, rare = if (gated) 1 else 0, rareBonus = 10.0)
            else -> it
        }
    }
    private val alphabet = lex.alphabet.letters
    private val pairs = alphabet.flatMap { a -> (a..alphabet.last).map { b -> "$a$b" } }
    // Not byKey: a wheel may be growable through a form, which no grid holds.
    private val growable = lex.words.indices.filter { lex.has(it, GROWABLE) }.mapTo(HashSet()) { letterKey(lex.words[it]) }
    private val startKeys = growable.filter { it.length == 4 }.sorted()

    // Expert prefers a rare word but never requires one: where the gated search fails, the same step runs again ungated.
    private val loose by lazy { if (tier == Tier.EXPERT && gated) Bloom(lex, tier, false, chaotic) else null }

    fun start(seed: Long): BloomStage {
        val ops = Ops()
        val (wheel, words) = checkNotNull(fresh(rng(seed, 1), ops, emptySet()) ?: loose?.fresh(rng(seed, 1), ops, emptySet()))
        val added = words.map { it.word }
        return BloomStage(1, START, wheel, words, added, emptyList(), listOf(wheel), added, ops.count, 1)
    }

    fun next(seed: Long, prev: BloomStage): BloomStage {
        val stage = checkNotNull(next(seed, prev, Ops(), intactGrowth = false))
        return if (stage.kind == RESET) loose?.next(seed, prev)?.let { it.copy(ops = it.ops + stage.ops, tried = it.tried + stage.tried) } ?: stage else stage
    }

    private fun next(seed: Long, prev: BloomStage, ops: Ops, intactGrowth: Boolean): BloomStage? {
        val stage = prev.stage + 1
        val rng = rng(seed, stage)
        // The corpus ranks the rare noun reading of втора at 927.
        val ban = prev.used.toHashSet().apply { if (russian) add("втора") }
        var tried = 0
        fun result(kind: BloomKind, wheel: String, words: List<Placed>, added: List<String>, gone: List<String>) =
            BloomStage(stage, kind, wheel, words, added, gone, (prev.tabu + wheel).takeLast(TABU),
                prev.used + added, ops.count, tried)

        val swapping = prev.wheel.length == 8
        val chain = when {
            swapping -> swapChain
            intactGrowth -> growthChain.take(2)
            else -> growthChain
        }
        val minimums = if (intactGrowth) listOf(2) else listOf(if (swapping && stage >= 16) 3 else 2, 1)
        var firstFit: BloomStage? = null
        val maxNew = if (swapping) 4 else 3
        val rules = if (swapping && !russian)
            bloomRules.copy(rankWeight = ENGLISH_SWAP_RANK_WEIGHT) else bloomRules
        for (minNew in minimums) {
            for ((mode, wheels) in chain) {
                if (mode == DISSOLVE) firstFit?.let { return it.copy(ops = ops.count, tried = tried) }
                // English: wheels that a placeable answer spells first, as only there can a grid word use the whole wheel.
                fun spelled(key: String) = russian || lex.keyed(chaotic)[key]?.any { id ->
                    rules.allows(lex, id, ranks[key.length - 4]) && lex.words[id] !in ban
                } == true
                for ((wheel, must) in nextWheels(prev.wheel, prev.tabu, wheels).map { it to rng.unit() }
                    .sortedWith(compareBy({ !spelled(it.first.first) }, { it.second }))
                    .take(NEXT_MAX).map { it.first }) {
                    tried++
                    var board = prev.words
                    val gone = ArrayList<String>()
                    fun shrink(): Boolean {
                        val (kept, removed) = dissolve(board) ?: return false
                        board = kept
                        gone.addAll(removed)
                        return true
                    }
                    if (mode == SWAP8) shrink()
                    do {
                        val words = attach(board, wheel, must, rng, ops, ban, minNew, maxNew, rules)
                        if (words != null) {
                            val kind = if (mode == BRIDGE && canSpell(prev.wheel, wheel)) GROW else mode
                            fun placed(newBoard: List<Placed>) =
                                result(kind, wheel, newBoard, newBoard.drop(board.size).map { it.word }, gone)

                            val candidate = placed(words)
                            // Prefer a Russian board with room to add two words at the next wheel length.
                            val keepGrowing = russian && !intactGrowth && mode != DISSOLVE &&
                                wheel.length < 8 && minNew == 2
                            if (!keepGrowing) return candidate
                            if (next(seed, candidate, ops, intactGrowth = true) != null)
                                return candidate.copy(ops = ops.count)
                            if (firstFit == null) firstFit = candidate
                            if (candidate.added.size > 2) {
                                val smallerBoard = attach(board, wheel, must, rng, ops, ban, 2, 2, rules)
                                if (smallerBoard != null) {
                                    val smaller = placed(smallerBoard)
                                    if (next(seed, smaller, ops, intactGrowth = true) != null)
                                        return smaller.copy(ops = ops.count)
                                }
                            }
                            break
                        }
                    } while ((mode == SWAP8 || mode == DISSOLVE) && shrink())
                }
            }
        }
        if (intactGrowth) return null
        val (wheel, words) = fresh(rng, ops, ban) ?: unusedBoard(prev.wheel, ban)
        return result(RESET, wheel, words, words.map { it.word }, prev.words.map { it.word })
    }

    // A single unused root still fits when the remaining words cannot cross.
    private fun unusedBoard(previous: String, ban: Set<String>): Pair<String, List<Placed>> {
        val roots = lex.words.indices.asSequence().filter { id ->
            val word = lex.words[id]
            word.length in 4..8 && word !in ban && lex.answer(id, chaotic) &&
                bloomRules.allows(lex, id, ranks[word.length - 4])
        }.map { lex.words[it] }
        val root = roots.firstOrNull { !canSpell(it, previous) }
            ?: checkNotNull(roots.firstOrNull()) { "Bloom vocabulary exhausted" }
        return letterKey(root) to listOf(Placed(root, 0, 0, 0))
    }

    private fun nextWheels(wheel: String, tabu: List<String>, kind: BloomKind): List<Pair<String, Char>> {
        val drops = if (kind == GROW) listOf(wheel) else wheel.indices.map { wheel.removeRange(it, it + 1) }
        val keys = sortedSetOf<String>()
        for (base in drops) {
            if (kind == BRIDGE) for (pair in pairs) keys.add(letterKey(base + pair))
            else for (letter in alphabet) keys.add(letterKey(base + letter))
        }
        val candidates = keys.filter { it != wheel && it in growable }
        val unvisited = candidates.filterNot(tabu::contains)
        return unvisited.ifEmpty { candidates }.map { key ->
            key to key.last { ch -> key.count { it == ch } > wheel.count { it == ch } }
        }
    }

    private fun fresh(rng: Rng, ops: Ops, ban: Set<String>): Pair<String, List<Placed>>? {
        val available = startKeys.map { key -> key to lex.keyed(chaotic)[key]?.filter {
            lex.classic(it) && lex.answerRank(it) in 1..ranks[0] && lex.words[it] !in ban
        }.orEmpty().sortedBy { lex.rank[it] } }
        val starts = available.mapNotNull { (key, ids) ->
            ids.firstOrNull()?.takeIf { lex.rank[it] <= bloomRules.rootRank }?.let { key to lex.words[it] }
        }
        if (starts.isNotEmpty()) repeat(64) {
            val (wheel, root) = starts[rng.below(starts.size)]
            val words = attach(listOf(Placed(root, 0, 0, 0)), wheel, root.first(), rng, ops, ban, maxNew = 2)
            if (words != null) return wheel to words
        }

        // Sampling can miss a viable reset as the unused pool shrinks. This fallback is bounded by the stage word cap, not the root cap, on every tier.
        val exhaustive = bloomRules.copy(effective = 2..99, beam = START_MOVES, moves = Int.MAX_VALUE, budget = Int.MAX_VALUE)
        for ((wheel, ids) in available) for (id in ids) {
            val root = listOf(Placed(lex.words[id], 0, 0, 0))
            val words = attach(root, wheel, null, rng, ops, ban, maxNew = 2, rules = exhaustive)
            if (words != null) return wheel to words
        }
        return null
    }

    private fun attach(
        board: List<Placed>, wheel: String, must: Char?, rng: Rng, ops: Ops, ban: Set<String>,
        minNew: Int = 1, maxNew: Int, rules: Rules = bloomRules,
    ): List<Placed>? {
        val top = board.minOf { it.r }
        val left = board.minOf { it.c }
        val frozen = board.map { it.copy(r = it.r - top, c = it.c - left) }
        val work = Ops()
        val best = search(lex, rules.copy(rank = ranks[wheel.length - 4]), wheel, frozen, rng, work,
            must, ban, maxWords = board.size + maxNew, minNew = minNew)
        ops.count += work.count
        return best?.first?.words?.map { w ->
            Placed(w.word.text, row(w.start) - row(ORIGIN) + top, col(w.start) - col(ORIGIN) + left, w.dir)
        }
    }

    private fun rng(seed: Long, stage: Int) = Rng(mix(GEN_VERSION.toLong(), 9, seed, stage.toLong()))
}

private fun dissolve(words: List<Placed>): Pair<List<Placed>, List<String>>? {
    for (i in words.indices) {
        val rest = words.toMutableList()
        val gone = arrayListOf(rest.removeAt(i).word)
        while (rest.size >= 2) {
            val slots = rest.map { Slot(it.dir, it.cells()) }
            val counts = slots.flatMap { it.cells }.groupingBy { it }.eachCount()
            val hanging = slots.indexOfFirst { slot -> hangs(slot.cells.size) { counts[slot.cells[it]] == 2 } }
            if (hanging >= 0) {
                gone.add(rest.removeAt(hanging).word)
                continue
            }
            val cells = counts.keys
            if (connectedCells(cells, cells.first()).size == cells.size && runs(cells).toSet() == slots.toSet()) {
                return rest to gone
            }
            break
        }
    }
    return null
}
