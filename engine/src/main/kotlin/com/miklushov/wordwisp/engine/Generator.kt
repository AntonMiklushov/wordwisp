package com.miklushov.wordwisp.engine

internal const val DICT_VERSION = 1
internal const val PROBE_SEED = 0L

internal data class Rules(
    val wheel: IntRange, val effective: IntRange, val rank: Int, val rootRank: Int,
    val short: Int, val duplicates: Int, val reveal: Int, val budget: Int, val dense: Boolean = false,
    val width: Int = 9, val height: Int = 7, val minLen: Int = 3, val full: Int = 0,
    val scowl: Int = if (dense) 50 else 35, val family: Int = if (dense) 2 else 1,
    val beam: Int = 8, val moves: Int = 6,
    val restarts: Int = 192, val rankWeight: Double = 0.015,
    val fixed: Boolean = false, val elbow: Double = if (dense) 1.0 else 0.5,
    val lengthWeight: Double = 1.5, val growthPenalty: Double = 0.6,
) {
    val maxWords = effective.last + full

    fun isObvious(lex: Lexicon, id: Int): Boolean {
        val length = lex.words[id].length
        return length >= minLen && allows(lex, id, if (length >= 5) 12_000 else 5_000)
    }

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
    val rng = levelRng(tier, root, PROBE_SEED)
    val (state) = search(lex, rules, rootId, rng, Ops()) ?: return null
    val total = lex.spell(root, rules.minLen).count { rules.isObvious(lex, it) }
    val placed = state.words.count { rules.isObvious(lex, it.word.id) }
    val effort = assemble(lex, tier, root, state, rng, 0, 0).difficulty.toInt()
    return AssetBuilder.RootFit(rootId, effort, if (total == 0) 1.0 else placed.toDouble() / total)
}

internal fun generate(lex: Lexicon, tier: Tier, certified: IntArray, index: Int, salt: Long = 0): Level {
    require(index >= 0)
    val onboarding = salt == 0L && index < minOf(10, certified.size)
    val phase = if (onboarding) minOf(index / 2, 2) else index % 5
    val rootId = when {
        onboarding -> certified[index]
        salt == 0L -> {
            val phaseSize = certified.size / 5
            val cycle = index / certified.size
            fun rootIndex(i: Int): Int {
                val p = i % 5
                val slot = (i / 5 % phaseSize + cycle) % phaseSize
                return p * phaseSize + permIndex(phaseSize, slot, mix(tier.id, p.toLong()))
            }
            var j = rootIndex(index)
            // Reassign the early slots' displaced roots to keep the first cycle a permutation.
            while (cycle == 0 && j < 10) j = rootIndex(j)
            certified[j]
        }
        else -> {
            val permutation = mix(tier.id, (index / certified.size).toLong(), salt)
            certified[permIndex(certified.size, index % certified.size, permutation)]
        }
    }
    val rules = tier.rules
    val progress = phase / 4.0
    val range = rules.effective
    val target = if (salt == 0L) range.first + (range.last - range.first) * progress else null
    val root = lex.words[rootId]
    var total = 0
    fun deliver(seed: Long, goal: Double?, step: Int): Level? {
        val ops = Ops()
        val rng = levelRng(tier, root, seed)
        val best = search(lex, rules, rootId, rng, ops, goal)
        total += ops.count
        return best?.let { assemble(lex, tier, root, it.first, rng, step, total) }
    }
    if (onboarding) {
        val probe = checkNotNull(deliver(PROBE_SEED, null, 0))
        if (index == 0) return probe
        val ramped = deliver(PROBE_SEED, target, 0)
        return ramped?.takeIf { it.difficulty <= probe.difficulty } ?: probe.copy(ops = total)
    }
    val seedIndex = if (salt == 0L) index.toLong() else mix(salt, index.toLong()) and 0x7fffffff
    val seeds = longArrayOf(seedIndex + 1, mix(seedIndex, 1) and 0x7fffffff, mix(seedIndex, 2) and 0x7fffffff, PROBE_SEED)
    for ((step, seed) in seeds.withIndex()) {
        deliver(seed, target, step)?.let { return it }
    }
    error("Certified root $root failed its probe for $tier")
}

private fun assemble(lex: Lexicon, tier: Tier, root: String, state: State, rng: Rng, step: Int, ops: Int): Level {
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
    val d = lex.effort(wheel, words, autoFound).toDouble()
    return Level(tier, wheel, root, words, reveal, autoFound, d, step, ops)
}

internal fun difficulty(t: Rules, length: Int, effective: Int, meanLen: Double, lrank: Double, cpw: Double): Double =
    (length - 4) + 0.3 * effective + 0.8 * (meanLen - 3) + (lrank - 3) +
        (if (t.dense) 1 else 0) + (if (t.minLen >= 4) 1 else 0) - 0.8 * (cpw / 2) - 0.03 * t.reveal
