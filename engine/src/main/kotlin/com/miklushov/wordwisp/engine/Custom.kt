package com.miklushov.wordwisp.engine

import java.math.BigInteger
import java.math.BigInteger.ONE
import java.math.BigInteger.ZERO

internal data class Slot(val dir: Int, val cells: List<Cell>)
internal val cellOrder = compareBy(Cell::r, Cell::c)
private val directions = listOf(Cell(0, 1), Cell(1, 0))
private operator fun Cell.plus(other: Cell) = Cell(r + other.r, c + other.c)
private operator fun Cell.minus(other: Cell) = Cell(r - other.r, c - other.c)

internal fun runs(cells: Set<Cell>): List<Slot> = buildList {
    val ordered = cells.sortedWith(cellOrder)
    for ((dir, delta) in directions.withIndex()) for (start in ordered) {
        if (start - delta in cells || start + delta !in cells) continue
        val run = generateSequence(start) { (it + delta).takeIf(cells::contains) }.toList()
        add(Slot(dir, run))
    }
}

internal fun connectedCells(cells: Set<Cell>, start: Cell): Set<Cell> {
    val seen = hashSetOf(start)
    val pending = ArrayDeque(listOf(start))
    while (pending.isNotEmpty()) {
        val p = pending.removeLast()
        for (delta in directions) for (q in listOf(p + delta, p - delta)) {
            if (q in cells && seen.add(q)) pending.addLast(q)
        }
    }
    return seen
}

private fun earlyShapeError(shape: Set<Cell>): ShapeError? {
    if (shape.isEmpty()) return ShapeError("empty shape", emptyList())
    if (shape.size > 256 ||
        shape.maxOf { it.c }.toLong() - shape.minOf { it.c } >= 16 ||
        shape.maxOf { it.r }.toLong() - shape.minOf { it.r } >= 16) {
        return ShapeError("larger than the 9x7 box", emptyList())
    }
    return null
}

internal fun findShapeErrors(shape: Set<Cell>): List<ShapeError> {
    earlyShapeError(shape)?.let { return listOf(it) }
    return findShapeErrors(shape, runs(shape))
}

private fun findShapeErrors(shape: Set<Cell>, slots: List<Slot>): List<ShapeError> = buildList {
    for (slot in slots) if (slot.cells.size !in 3..8) add(ShapeError("run of ${slot.cells.size}", slot.cells))
    val ordered = shape.sortedWith(cellOrder)
    val inRun = slots.flatMap { it.cells }.toHashSet()
    val lone = ordered.filterNot(inRun::contains)
    if (lone.isNotEmpty()) add(ShapeError("cell in no run", lone))
    val connected = connectedCells(shape, ordered.first())
    if (connected.size != shape.size) add(ShapeError("not connected", ordered.filterNot(connected::contains)))
    val box = Tier.HARD.rules
    val top = ordered.first().r.toLong()
    val left = shape.minOf { it.c }.toLong()
    // Matches the Python reference: the box error names no cells.
    if (ordered.any { it.r - top >= box.height || it.c - left >= box.width }) add(ShapeError("larger than the 9x7 box", emptyList()))
}

private const val NODES = 300
private const val ROOTS_MAX = 40

private data class RootOrder(val id: Int, val score: Double)
private data class Crossing(val at: Int, val slot: Int, val other: Int)

internal fun customFill(lex: Lexicon, shape: Set<Cell>, seed: Int, chaotic: Boolean = false): CustomResult {
    earlyShapeError(shape)?.let { return CustomResult.Invalid(listOf(it)) }
    val original = runs(shape)
    val errors = findShapeErrors(shape, original)
    if (errors.isNotEmpty()) return CustomResult.Invalid(errors)
    val top = shape.minOf { it.r }
    val left = shape.minOf { it.c }
    val cells = shape.map { Cell(it.r - top, it.c - left) }.sortedWith(cellOrder)
    val slots = original.map { slot -> Slot(slot.dir, slot.cells.map { Cell(it.r - top, it.c - left) }) }
    val lens = slots.map { it.cells.size }
    val need = lens.groupingBy { it }.eachCount()
    val wheelSize = minOf(8, lens.max() + 1)
    val where = LinkedHashMap<Cell, MutableList<Pair<Int, Int>>>()
    for ((i, slot) in slots.withIndex()) for ((p, cell) in slot.cells.withIndex()) {
        where.getOrPut(cell) { ArrayList(2) }.add(i to p)
    }
    val neighbors = List(slots.size) { ArrayList<Crossing>() }
    for (cross in where.values) if (cross.size == 2) {
        val (i, p) = cross[0]
        val (j, q) = cross[1]
        neighbors[i].add(Crossing(p, j, q))
        neighbors[j].add(Crossing(q, i, p))
    }
    val rng = Rng(mix(GEN_VERSION.toLong(), 5, ShareCode.seedBits(seed).toLong(),
        *cells.map { (16 * it.r + it.c).toLong() }.toLongArray()))
    val hard = lex.rules(Tier.HARD, chaotic)
    val keyed = lex.keyed(chaotic)
    fun allowed(id: Int, cap: Int = hard.rank) = lex.classic(id) && lex.answerRank(id) in 1..cap &&
        (lex.alphabet == Alphabet.RUSSIAN || lex.scowl[id] <= hard.scowl)
    val ascending = compareBy<RootOrder> { it.score }.thenBy { it.id }
    val roots = keyed.entries.filter { (key, ids) -> key.length == wheelSize && ids.any { allowed(it, hard.rootRank) } }
        .sortedBy { it.key }.map { (_, ids) ->
            val id = ids.first { lex.classic(it) && (lex.alphabet != Alphabet.RUSSIAN || lex.answerRank(it) > 0) }
            RootOrder(id, rng.unit())
        }.sortedWith(ascending)
    var ops = 0
    val order = roots.map { (id, _) ->
        val counts = IntArray(9)
        for (key in subKeys(lex.words[id], 3)) {
            ops++
            if (key.length in need) counts[key.length] += keyed[key]?.count { allowed(it) } ?: 0
        }
        val slack = need.entries.sumOf { (n, count) -> count * logRank(1 + maxOf(0, counts[n] - count)) }
        RootOrder(id, -(slack + 1.5 * rng.unit()))
    }.sortedWith(ascending).take(ROOTS_MAX).let { top ->
        // Chaotic boards start anywhere in the top: the best roots alone would never spell a chaos word.
        if (chaotic && top.isNotEmpty()) rng.below(top.size).let { top.drop(it) + top.take(it) } else top
    }

    val wipe = IntArray(slots.size)
    for (strict in listOf(true, false)) for ((rootId, _) in order) {
        val root = lex.words[rootId]
        val words = lex.spell(root, index = keyed).filter { lex.words[it].length in need && allowed(it) }.groupBy { lex.words[it].length }
        if (need.any { (n, count) -> (words[n]?.size ?: 0) < count }) continue
        val groups = words.mapValues { (_, ids) ->
            ids.map { RootOrder(it, lex.logs[it] / 20.0 + 1.5 * rng.unit()) }.sortedWith(ascending).map { it.id }
        }
        val masks = groups.mapValues { (length, ids) ->
            Array(length) { p ->
                Array(lex.alphabet.size) { ZERO }.apply {
                    for ((index, id) in ids.withIndex()) {
                        val ch = lex.alphabet.index(lex.words[id][p])
                        this[ch] = this[ch].setBit(index)
                    }
                }
            }
        }
        val assigned = IntArray(slots.size) { -1 }
        var budget = NODES

        fun solve(dom: Array<BigInteger>): Boolean? {
            if (budget == 0) return null
            budget--
            val i = lens.indices.filter { assigned[it] == -1 }
                .minWithOrNull(compareBy<Int> { dom[it].bitCount() }.thenByDescending { neighbors[it].size })
                ?: return true
            val n = lens[i]
            var remaining = dom[i]
            while (remaining.signum() != 0) {
                val bit = remaining.lowestSetBit
                remaining = remaining.clearBit(bit)
                val id = groups.getValue(n)[bit]
                val word = lex.words[id]
                if (strict && assigned.any { it >= 0 && (lex.keys[it] == lex.keys[id] || nearDuplicate(lex.words[it], word)) }) continue
                val next = dom.copyOf()
                var ok = true
                for ((at, j, other) in neighbors[i]) if (assigned[j] == -1) {
                    next[j] = next[j].and(masks.getValue(lens[j])[other][lex.alphabet.index(word[at])])
                    if (next[j].signum() == 0) {
                        ok = false
                        wipe[j]++
                    }
                }
                for (j in lens.indices) if (ok && j != i && assigned[j] == -1 && lens[j] == n) {
                    next[j] = next[j].clearBit(bit)
                    if (next[j].signum() == 0) {
                        ok = false
                        wipe[j]++
                    }
                }
                if (!ok) continue
                assigned[i] = id
                val result = solve(next)
                if (result == true) return true
                assigned[i] = -1
                if (result == null) return null
            }
            return false
        }

        val filled = solve(Array(slots.size) { ONE.shiftLeft(groups.getValue(lens[it]).size).subtract(ONE) })
        ops += NODES - budget
        if (filled == true) {
            val placed = slots.mapIndexed { i, slot ->
                val (r, c) = slot.cells.first()
                Placed(lex.words[assigned[i]], r, c, slot.dir)
            }
            val autoFound = lens.indices.filter { neighbors[it].size == lens[it] }
            val difficulty = difficulty(hard, root.length, lens.size - autoFound.size, lens.average(),
                assigned.sumOf { lex.logs[it] }.toDouble() / (20 * lens.size), neighbors.sumOf { it.size }.toDouble() / lens.size)
            return CustomResult.Filled(Level(Tier.HARD, rng.shuffle(root), root, placed,
                emptyList(), autoFound, difficulty, if (strict) 0 else 1, ops))
        }
    }
    return CustomResult.NoFill(slots[lens.indices.maxBy { wipe[it] }].cells)
}
