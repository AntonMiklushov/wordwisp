package com.miklushov.wordwisp.engine

internal const val DICT_VERSION = 1
internal const val PROBE_SEED = 0L

internal data class Rules(
    val wheel: IntRange, val effective: IntRange, val rank: Int, val rootRank: Int,
    val short: Int, val duplicates: Int, val reveal: Int, val budget: Int, val dense: Boolean = false,
    val width: Int = 9, val height: Int = 7, val minLen: Int = 3, val full: Int = 0,
    val scowl: Int = if (dense) 50 else 35, val family: Int = if (dense) 2 else 1,
    val beam: Int = 8, val moves: Int = 6,
    val restarts: Int = 192, val loops: Int = if (dense) 2 else 1,
    val fixed: Boolean = false, val elbow: Double = if (dense) 1.0 else 0.5,
    val lengthWeight: Double = 1.5, val growthPenalty: Double = 0.6,
) {
    val maxWords = effective.last + full

    fun isCommon(lex: Lexicon, id: Int): Boolean =
        lex.words[id].length >= minLen && lex.rank[id] <= rootRank

    fun allows(lex: Lexicon, id: Int, rankCap: Int = rank): Boolean =
        lex.rank[id] in 1..rankCap && lex.scowl[id] <= (if (lex.words[id].length == 3) 35 else scowl)
}

internal val Tier.rules: Rules get() = tiers[ordinal]
internal val Tier.id: Long get() = ordinal + 1L

private val tiers = listOf(
    Rules(5..5, 4..7, 12_000, 12_000, 4, 1, 15, 90_000),
    Rules(6..6, 6..9, 15_000, 8_000, 3, 1, 5, 120_000),
    Rules(6..7, 8..11, 25_000, 12_000, 3, 1, 0, 450_000, dense = true, full = 2),
    Rules(7..8, 10..14, 40_000, 20_000, 0, 0, 0, 600_000, dense = true, width = 10, height = 8, minLen = 4, full = 3),
)

internal fun roots(lex: Lexicon, tier: Tier): List<Int> {
    val t = tier.rules
    val seen = HashSet<String>()
    return lex.words.indices.filter { id ->
        val word = lex.words[id]
        val key = lex.keys[id]
        lex.has(id, ANSWER) && word.length in t.wheel && t.allows(lex, id, t.rootRank) && key !in seen &&
            lex.spell(word, t.minLen).filter { t.allows(lex, it) }.distinctBy { lex.keys[it] }.size >= t.effective.first &&
            seen.add(key)
    }
}

internal class Ops(var count: Int = 0)

private fun levelRng(tier: Tier, root: String, seed: Long): Rng {
    val packedRoot = root.withIndex().sumOf { (i, ch) -> ch.code.toLong() shl (5 * i) }
    return Rng(mix(GEN_VERSION.toLong(), tier.id, seed, packedRoot))
}

internal fun probe(lex: Lexicon, tier: Tier, rootId: Int): AssetBuilder.RootFit? {
    val rules = tier.rules
    val root = lex.words[rootId]
    val (state, metrics) = search(lex, rules, rootId, levelRng(tier, root, PROBE_SEED), Ops()) ?: return null
    val total = lex.spell(root, rules.minLen).count { rules.allows(lex, it, rules.rootRank) }
    val placed = state.words.count { rules.isCommon(lex, it.word.id) }
    return AssetBuilder.RootFit(rootId, metrics.effective, placed.toDouble() / total)
}

internal fun generate(lex: Lexicon, tier: Tier, certified: IntArray, index: Int, salt: Long = 0): Level {
    require(index >= 0)
    val phase = index % 5
    val rootId = if (salt == 0L) {
        // Each fifth of the certified list serves one phase, with the largest probe grids last.
        val phaseSize = certified.size / 5
        val slot = (index / 5 % phaseSize + index / certified.size) % phaseSize
        certified[phase * phaseSize + permIndex(phaseSize, slot, mix(tier.id, phase.toLong()))]
    } else {
        val permutation = mix(tier.id, (index / certified.size).toLong(), salt)
        certified[permIndex(certified.size, index % certified.size, permutation)]
    }
    val seedIndex = if (salt == 0L) index.toLong() else mix(salt, index.toLong()) and 0x7fffffff
    val seeds = longArrayOf(seedIndex + 1, mix(seedIndex, 1) and 0x7fffffff, mix(seedIndex, 2) and 0x7fffffff, PROBE_SEED)
    val rules = tier.rules
    val progress = if (phase == 4) 1.0 else (phase + 1) / 8.0
    val range = rules.effective
    val target = if (salt == 0L) range.first + (range.last - range.first) * progress else null
    var total = 0
    for ((step, seed) in seeds.withIndex()) {
        val ops = Ops()
        val root = lex.words[rootId]
        val rng = levelRng(tier, root, seed)
        val best = search(lex, rules, rootId, rng, ops, target)
        total += ops.count
        if (best != null) return assemble(tier, root, best.first, best.second, rng, step, total)
    }
    error("Certified root ${lex.words[rootId]} failed its probe for $tier")
}

private fun assemble(tier: Tier, root: String, state: State, metrics: Metrics, rng: Rng, step: Int, ops: Int): Level {
    val box = state.box
    val transposed = box.rows > box.cols
    fun cell(p: Int): Cell {
        val r = row(p) - box.top
        val c = col(p) - box.left
        return if (transposed) Cell(c, r) else Cell(r, c)
    }
    val words = state.words.map { word ->
        val (r, c) = cell(word.start)
        Placed(word.word.text, r, c, if (transposed) 1 - word.dir else word.dir)
    }
    val wheel = rng.shuffle(root)
    val cross = (0 until state.size).filter { state.crossed(state.positions[it]) }
        .map { cell(state.positions[it]) }.sortedWith(compareBy(Cell::r, Cell::c)).toMutableList()
    val t = tier.rules
    val reveal = List(minOf((t.reveal * state.size + 50) / 100, cross.size)) { cross.removeAt(rng.below(cross.size)) }
    val autoFound = words.indices.filter { i -> state.words[i].let { w -> (0 until w.word.text.length).all { state.crossed(w.cell(it)) } } }
    val d = difficulty(t, root.length, metrics.effective, metrics.meanLen, metrics.lrank, metrics.cpw)
    return Level(tier, wheel, root, words, reveal, autoFound, d, step, ops)
}

internal fun difficulty(t: Rules, length: Int, effective: Int, meanLen: Double, lrank: Double, cpw: Double): Double =
    (length - 4) + 0.3 * effective + 0.8 * (meanLen - 3) + (lrank - 3) +
        (if (t.dense) 1 else 0) + (if (t.minLen >= 4) 1 else 0) - 0.8 * (cpw / 2) - 0.03 * t.reveal
