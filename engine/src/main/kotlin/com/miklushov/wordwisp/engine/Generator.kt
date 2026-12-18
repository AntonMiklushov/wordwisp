package com.miklushov.wordwisp.engine

internal const val DICT_VERSION = 2
internal const val PROBE_SEED = 0L

internal data class Rules(
    val wheel: IntRange, val effective: IntRange, val rank: Int, val rootRank: Int,
    val short: Int, val duplicates: Int, val budget: Int, val dense: Boolean = false,
    val width: Int = 9, val height: Int = 7, val minLen: Int = 3, val full: Int = 0,
    val scowl: Int = if (dense) 50 else 35, val family: Int = if (dense) 2 else 1,
    val beam: Int = 8, val moves: Int = 6,
    val restarts: Int = 192, val rankWeight: Double = 0.015,
    val fixed: Boolean = false, val elbow: Double = if (dense) 1.0 else 0.5,
    val lengthWeight: Double = 1.5, val growthPenalty: Double = 0.6,
    val russianPrimary: Boolean = false,
    /** Rare words every grid needs; 0 keeps them off the grid unless [classic] allows them. */
    val rare: Int = 0,
    val rareBonus: Double = 0.0,
    /** Custom and Bloom: a rare word that was a 0.6.5 answer counts like any other. */
    val classic: Boolean = false,
    /** Bloom Expert: rare words are admitted above the rank cap even when [rare] requires none. */
    val open: Boolean = false,
    /** Chaotic mode: chaos words are grid words too. */
    val chaotic: Boolean = false,
) {
    val maxWords = effective.last + full

    fun isObvious(lex: Lexicon, id: Int): Boolean {
        val length = lex.words[id].length
        return length >= minLen && !lex.has(id, RARE) && allows(lex, id, if (length >= 5) 12_000 else 5_000)
    }

    fun allows(lex: Lexicon, id: Int, rankCap: Int = rank): Boolean {
        val common = lex.answerRank(id, russianPrimary) in 1..rankCap &&
            (lex.alphabet.russian || lex.scowl[id] <= (if (lex.words[id].length == 3) 35 else scowl))
        // On the rare tiers they are grid words whatever their frequency rank or spelling-list size;
        // a bonus without [rare] (Bloom Hard) only lets them compete under the ordinary cap.
        return if (lex.has(id, RARE) && !(classic && lex.classic(id))) open || rare > 0 || (rareBonus > 0 && common) else common
    }
}

internal val Tier.rules: Rules get() = tiers[ordinal]
internal val Tier.id: Long get() = ordinal + 1L

private val tiers = listOf(
    Rules(5..5, 4..7, 12_000, 12_000, 4, 1, 90_000),
    Rules(6..6, 6..9, 15_000, 8_000, 3, 1, 120_000),
    Rules(6..7, 8..11, 25_000, 12_000, 3, 1, 450_000, dense = true, full = 2, rare = 1, rareBonus = 1.0),
    Rules(7..8, 10..14, 40_000, 20_000, 0, 0, 600_000, dense = true, width = 10, height = 8, minLen = 4, full = 3, rare = 2,
        // A wider beam certifies more roots that hold both the common words and two rare ones.
        beam = 32, rareBonus = 2.0),
)

private val russianTiers = listOf(
    tiers[0].copy(wheel = 5..6, rank = 17_000, rootRank = 17_000),
    tiers[1].copy(rank = 40_000, rootRank = 40_000),
    tiers[2].copy(wheel = 7..8, rank = 40_000, rootRank = 32_000),
    tiers[3].copy(wheel = 8..8, rank = 85_000, rootRank = 85_000, russianPrimary = true),
)

internal fun rulesFor(tier: Tier, alphabet: Alphabet): Rules =
    // Without the е forms of ё words fewer ё wheels certify; a longer search keeps the Expert pool at its floor.
    if (alphabet == Alphabet.RUSSIAN_YO && tier == Tier.EXPERT) russianTiers[3].copy(budget = 1_200_000)
    else if (alphabet.russian) russianTiers[tier.ordinal] else tier.rules

private fun wheelOk(word: String, alphabet: Alphabet): Boolean =
    !alphabet.russian || ('ъ' !in word && "ьый".all { ch -> word.count { it == ch } <= 1 })

internal fun roots(lex: Lexicon, tier: Tier, chaotic: Boolean = false): List<Int> {
    val t = lex.rules(tier, chaotic)
    val seen = HashSet<String>()
    // A rare word goes first, so that it stands for its anagrams as the root.
    return lex.words.indices.sortedBy { t.rare == 0 || !lex.has(it, RARE) }.filter { id ->
        val word = lex.words[id]
        val key = lex.keys[id]
        lex.answer(id, chaotic) && word.length in t.wheel && t.allows(lex, id, t.rootRank) && wheelOk(word, lex.alphabet) && key !in seen &&
            lex.spell(word, t.minLen, lex.keyed(chaotic)).filter { t.allows(lex, it) }.let { spelled ->
                spelled.distinctBy { lex.keys[it] }.size >= t.effective.first && spelled.count { lex.has(it, RARE) } >= t.rare
            } &&
            seen.add(key)
    }.sorted()
}

internal class Ops(var count: Int = 0)

private fun levelRng(tier: Tier, root: String, seed: Long): Rng {
    val packedRoot = root.withIndex().sumOf { (i, ch) -> ch.code.toLong() shl (5 * i) }
    return Rng(mix(GEN_VERSION.toLong(), tier.id, seed, packedRoot))
}

internal fun probe(lex: Lexicon, tier: Tier, rootId: Int, chaotic: Boolean = false): AssetBuilder.RootFit? {
    val rules = lex.rules(tier, chaotic)
    val root = lex.words[rootId]
    val rng = levelRng(tier, root, PROBE_SEED)
    val (state) = search(lex, rules, rootId, rng, Ops()) ?: return null
    val effort = assemble(lex, tier, root, state, rng, 0, 0).difficulty.toInt()
    return AssetBuilder.RootFit(rootId, effort, obviousCoverage(lex, rules, root, state))
}

private fun obviousCoverage(lex: Lexicon, rules: Rules, root: String, state: State): Double {
    val total = lex.spell(root, rules.minLen).count { rules.isObvious(lex, it) }
    return if (total == 0) 1.0 else state.words.count { rules.isObvious(lex, it.word.id) }.toDouble() / total
}

internal fun generate(lex: Lexicon, tier: Tier, pool: CertifiedTier, index: Int, salt: Long, chaotic: Boolean = false): Level {
    require(index >= 0)
    val (certified, openingCount, chaos) = pool
    val openingLevels = minOf(10, openingCount)
    val onboarding = index < openingLevels
    val phase = if (onboarding) minOf(index / 2, 2) else index % 5
    val phaseSize = certified.size / 5
    val cycle = index / certified.size
    fun rootIndex(i: Int): Int {
        val p = i % 5
        val slot = (i / 5 % phaseSize + cycle) % phaseSize
        val phaseSeed = mix(tier.id, p.toLong())
        return p * phaseSize + permIndex(phaseSize, slot, if (salt == 0L) phaseSeed else mix(phaseSeed, salt))
    }
    var j = if (onboarding) index else rootIndex(index)
    // Skip occupied opening slots in the regular order by following their displaced roots.
    while (!onboarding && cycle == 0 && j < openingLevels) j = rootIndex(j)
    if (cycle == 0 && salt != 0L && j < openingCount) {
        // Permute the whole opening pool so unused candidates still appear exactly once.
        val first = java.lang.Long.remainderUnsigned(salt, openingCount.toLong()).toInt()
        j = if (j == 0) first else {
            val slot = permIndex(openingCount - 1, j - 1, mix(tier.id, salt))
            if (slot < first) slot else slot + 1
        }
    }
    val range = lex.rules(tier).effective
    val target = range.first + (range.last - range.first) * (phase / 4.0)
    val seed = if (salt == 0L) index.toLong() else mix(salt, index.toLong())
    // Each chaos root takes one fixed slot per root cycle, the slots spread evenly after the opening: it returns
    // after exactly one cycle, like no normal root does sooner.
    val slot = (0 until chaos.size).firstOrNull { openingLevels + it * (certified.size - openingLevels) / chaos.size == index % certified.size }
    val rootId = if (chaotic && !onboarding && slot != null) chaos[permIndex(chaos.size, slot, mix(tier.id, 0xC4A05, salt))] else certified[j]
    return generate(lex, tier, rootId, seed, target, onboarding,
        onboardingSeed = if (salt == 0L) PROBE_SEED else seed, chaotic = chaotic,
        // A chaos word can crowd a root out, a chaos-root slot may not fit at all: the level is then the normal one.
        fallback = if (chaotic) { { generate(lex, tier, pool, index, salt) } } else null)
}

internal fun generate(
    lex: Lexicon, tier: Tier, rootId: Int, seedIndex: Long, target: Double? = null, onboarding: Boolean = false,
    onboardingSeed: Long = PROBE_SEED, chaotic: Boolean = false, fallback: (() -> Level)? = null,
): Level {
    val rules = lex.rules(tier, chaotic)
    val root = lex.words[rootId]
    var total = 0
    fun deliver(seed: Long, goal: Double?, step: Int): Level? {
        val ops = Ops()
        val rng = levelRng(tier, root, seed)
        val best = search(lex, rules, rootId, rng, ops, goal)
        total += ops.count
        val (state) = best ?: return null
        if (onboarding && goal != null && obviousCoverage(lex, rules, root, state) < 1.0) return null
        return assemble(lex, tier, root, state, rng, step, total)
    }
    if (onboarding) {
        val probe = deliver(PROBE_SEED, null, 0) ?: return if (fallback != null) fallback() else error("Certified root $root failed its probe for $tier")
        if (seedIndex == 0L) return probe
        val ramped = deliver(onboardingSeed, target, 0)
        return ramped?.takeIf { it.difficulty <= probe.difficulty } ?: probe.copy(ops = total)
    }
    val seeds = longArrayOf(seedIndex + 1, mix(seedIndex, 1) and 0x7fffffff, mix(seedIndex, 2) and 0x7fffffff, PROBE_SEED)
    for ((step, seed) in seeds.withIndex()) {
        deliver(seed, target, step)?.let { return it }
    }
    if (fallback != null) return fallback()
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
    val t = lex.rules(tier)
    val autoFound = words.indices.filter { i -> state.words[i].let { w -> (0 until w.word.text.length).all { state.crossed(w.cell(it)) } } }
    val d = lex.effort(wheel, words, autoFound, t.russianPrimary).toDouble()
    return Level(tier, wheel, root, words, emptyList(), autoFound, d, step, ops)
}

internal fun difficulty(t: Rules, length: Int, effective: Int, meanLen: Double, lrank: Double, cpw: Double): Double =
    (length - 4) + 0.3 * effective + 0.8 * (meanLen - 3) + (lrank - 3) +
        (if (t.dense) 1 else 0) + (if (t.minLen >= 4) 1 else 0) - 0.8 * (cpw / 2)
