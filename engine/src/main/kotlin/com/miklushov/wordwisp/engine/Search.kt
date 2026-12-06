package com.miklushov.wordwisp.engine

import kotlin.math.abs

private data class Preference(val word: Candidate, val score: Double)
private data class Move(val placement: Placement, val fit: Fit, val score: Double)
private data class Child(val state: State, val key: LayoutKey, val score: Double)

private class LayoutKey(st: State) : Comparable<LayoutKey> {
    private val words = LongArray(st.words.size) { i ->
        val w = st.words[i]
        val cell = w.start - st.box.top * STRIDE - st.box.left
        (((2 * cell + w.dir).toLong()) shl 24) or w.word.id.toLong()
    }.apply { sort() }
    private val hash = words.contentHashCode()

    override fun equals(other: Any?) = other is LayoutKey && words.contentEquals(other.words)
    override fun hashCode() = hash
    override fun compareTo(other: LayoutKey): Int {
        for (i in 0 until minOf(words.size, other.words.size)) {
            val cmp = words[i].compareTo(other.words[i])
            if (cmp != 0) return cmp
        }
        return words.size.compareTo(other.words.size)
    }
}

private val moveOrder = compareByDescending<Move> { it.score }
    .thenBy { it.placement.word.id }.thenBy { it.placement.start }.thenBy { it.placement.dir }
private val childOrder = compareByDescending<Child> { it.score }.thenBy { it.key }

internal fun search(lex: Lexicon, rules: Rules, rootId: Int, rng: Rng, ops: Ops, target: Double? = null): Pair<State, Metrics>? {
    val root = lex.words[rootId]
    return search(lex, rules, root, listOf(Placed(root, 0, 0, 0)), rng, ops, target = target, coverCommon = true)
}

internal fun search(
    lex: Lexicon, rules: Rules, wheel: String, frozen: List<Placed>, rng: Rng, ops: Ops,
    must: Char? = null, ban: Set<String> = emptySet(), maxWords: Int = rules.maxWords, target: Double? = null,
    coverCommon: Boolean = false, minNew: Int = 1,
): Pair<State, Metrics>? {
    val first = lex.id(frozen.first().word)
    val ids = lex.spell(wheel, index = lex.keyed(rules.chaotic)).filter { it != first && rules.allows(lex, it) && lex.words[it] !in ban }
    val count = ids.size + frozen.size
    val words = (ids + frozen.map { lex.id(it.word) }).mapIndexed { i, id ->
        if (id < 0) {
            // A saved placement can outlive its dictionary entry.
            val index = i - ids.size
            val word = frozen[index].word
            Candidate(lex.words.size + index, word, letterKey(word), 0, i, count)
        } else {
            val log = if (rules.russianPrimary) logRank(lex.answerRank(id, primary = true)) else lex.logs[id]
            Candidate(id, lex.words[id], lex.keys[id], log, i, count)
        }
    }
    for (i in words.indices) for (j in 0 until i) {
        val duplicate = nearDuplicate(words[i].text, words[j].text)
        words[i].duplicates[j] = duplicate
        words[j].duplicates[i] = duplicate
    }
    val candidates = words.take(ids.size)
    val common = IntArray(words.size) { i ->
        val w = words[i]
        if (coverCommon && w.id in lex.words.indices && rules.isObvious(lex, w.id)) {
            if (w.text.length >= 5) 2 else 1
        } else 0
    }
    val commonCount = common.count { it > 0 }
    if (3 * maxWords < 2 * commonCount) return null
    val longs = words.filter { common[it.order] == 2 }
    if (longs.groupingBy { it.key }.eachCount().values.any { it > rules.family } ||
        longs.indices.sumOf { i -> (0 until i).count { longs[i].duplicates[longs[it].order] } } > rules.duplicates) return null
    val rare = BooleanArray(words.size) { words[it].id in lex.words.indices && lex.has(words[it].id, RARE) }
    val pool = candidates.associateBy { it.text }
    val inflected = candidates.map { lex.inflected(it.text) }
    val start = rebuild(frozen.mapIndexed { i, w -> Placement(words[ids.size + i], ORIGIN + w.r * STRIDE + w.c, w.dir) }, lex.alphabet)
    var best: Pair<State, Metrics>? = null
    var bestScore = Double.NEGATIVE_INFINITY
    for (restart in 0 until rules.restarts) {
        if (ops.count >= rules.budget) break
        val order = candidates.map { w ->
            Preference(w, (w.text.length - 2) - rules.rankWeight * w.log + 1.5 * rng.unit() + 3 * common[w.order] - (if (inflected[w.order]) 1.0 else 0.0) +
                if (rare[w.order]) rules.rareBonus else 0.0)
        }.sortedWith(compareByDescending<Preference> { it.score }.thenBy { it.word.id })
        var beam = listOf(start)
        val seen = HashSet<LayoutKey>()
        while (beam.isNotEmpty() && ops.count < rules.budget) {
            val children = ArrayList<State>()
            for (st in beam) {
                if (st.words.size >= maxWords) continue
                for (move in moves(st, order, rules, pool, rng, ops, if (st.words.size == frozen.size) must else null)) {
                    val child = st.copy()
                    child.put(move.placement)
                    val short = child.short
                    for (extra in move.fit.incidental) child.put(extra)
                    child.short = short
                    child.box = move.fit.box
                    children.add(child)
                }
            }
            val next = ArrayList<Child>(children.size)
            for (child in children) {
                val key = LayoutKey(child)
                if (!seen.add(key)) continue
                ops.count += 2 * child.words.size
                val metrics = child.metrics()
                val score = metrics.score()
                val stripped = if (metrics.hanging > 0) stripHangs(child) else child
                val gated = if (stripped === child) metrics else stripped.metrics()
                val neff = gated.effective
                val gems = stripped.words.count { rare[it.word.order] }
                val coverage = stripped.words.count { common[it.word.order] > 0 }
                val pick = gated.score() + 1.5 * coverage + rules.rareBonus * gems +
                    if (target == null) neff.toDouble() else -1.75 * abs(neff - target)
                if (pick > bestScore && stripped.words.size - frozen.size >= minNew && gated.passes(rules) &&
                    3 * coverage >= 2 * commonCount && (rules.rare == 0 || gems >= rules.rare) &&
                    stripped.words.count { common[it.word.order] == 2 } == longs.size &&
                    (must == null || stripped.words.drop(frozen.size).any { must in it.word.text })) {
                    best = stripped to gated
                    bestScore = pick
                }
                next.add(Child(child, key, score + child.words.sumOf { common[it.word.order] + if (rare[it.word.order]) rules.rareBonus else 0.0 } + 0.5 * metrics.n + 0.5 * rng.unit()))
            }
            next.sortWith(childOrder)
            beam = next.take(rules.beam).map { it.state }
        }
    }
    return best
}

private fun moves(
    st: State, order: List<Preference>, rules: Rules, pool: Map<String, Candidate>, rng: Rng, ops: Ops,
    must: Char?,
): List<Move> {
    val letters = Array(st.alphabet.size) { ArrayList<Int>() }
    for (i in 0 until st.size) {
        val p = st.positions[i]
        val cell = st.cells[p].toInt()
        if (cell and CROSSED != CROSSED) letters[(cell and LETTER) - 1].add(2 * p + if (cell and ACROSS != 0) 1 else 0)
    }
    val moves = ArrayList<Move>()
    val tried = IntArray(2 * st.cells.size)
    for ((word, pref) in order) {
        ops.count += st.words.size
        val n = word.text.length
        if ((rules.dense && n < rules.minLen) || (must != null && must !in word.text) ||
            !st.allows(word, rules) || (n == 3 && st.short >= rules.short)) continue
        ops.count++
        for ((j, ch) in word.text.withIndex()) for (anchor in letters[st.alphabet.index(ch)]) {
            val dir = anchor and 1
            val start = anchor / 2 - j * stride(dir)
            val position = 2 * start + dir
            if (tried[position] == word.order + 1) continue
            tried[position] = word.order + 1
            val fit = check(st, word, start, dir, rules, pool, ops) ?: continue
            val placed = Placement(word, start, dir)
            if (fit.incidental.isNotEmpty()) {
                val tmp = st.copy()
                tmp.put(placed)
                if (!fit.incidental.all { tmp.allows(it.word, rules).also { allowed -> if (allowed) tmp.put(it) } }) continue
            }
            val xs = fit.crossings + fit.incidental.sumOf { it.word.text.length - 1 }
            val grow = fit.box.rows + fit.box.cols - st.box.rows - st.box.cols
            val hang = fit.crossings == 1 && fit.incidental.isEmpty() &&
                (st.cells[start] != 0.toByte() || st.cells[placed.cell(n - 1)] != 0.toByte())
            val value = 8 * (xs - 1) + rules.lengthWeight * n + pref - rules.growthPenalty * grow - 3 * (if (hang) 1 else 0)
            moves.add(Move(placed, fit, value + 2 * rng.unit()))
        }
        if (ops.count >= rules.budget) break
    }
    moves.sortWith(moveOrder)
    if (rules.beam == 1 && moves.isNotEmpty()) {
        val u = rng.unit()
        val k = if (u < 0.6) 0 else if (u < 0.85) 1 else 2
        return listOf(moves[minOf(k, moves.lastIndex)])
    }
    return moves.take(rules.moves)
}
