package com.miklushov.wordwisp.tools

import com.miklushov.wordwisp.engine.AssetBuilder.Row
import com.miklushov.wordwisp.engine.Cell
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier

private val directions = listOf(Cell(0, 1), Cell(1, 0))
private operator fun Cell.plus(other: Cell) = Cell(r + other.r, c + other.c)
private operator fun Cell.minus(other: Cell) = Cell(r - other.r, c - other.c)

private data class Caps(val effective: IntRange, val rank: Int, val root: Int, val full: Int, val short: Int, val reveal: Int)

private val caps = listOf(
    Caps(4..7, 12_000, 12_000, 0, 4, 15),
    Caps(6..9, 15_000, 8_000, 0, 3, 5),
    Caps(8..11, 25_000, 12_000, 2, 3, 0),
    Caps(10..14, 40_000, 20_000, 3, 0, 0),
)

internal fun verifyDaily(day: Int, level: Level, lexicon: Map<String, Row>) {
    fun verify(ok: Boolean, rule: String) = check(ok) { "Daily $day violates $rule" }
    val cap = caps[level.tier.ordinal]
    val dense = level.tier >= Tier.HARD
    val expert = level.tier == Tier.EXPERT
    val grid = LinkedHashMap<Cell, Char>()
    val counts = HashMap<Cell, Int>()
    val ends = HashMap<Cell, Int>()
    val words = level.words
    verify(words.first().word == level.root && letterKey(level.wheel) == letterKey(level.root), "root letters")
    verify(words.distinctBy { it.word }.size == words.size, "distinct words")
    for (word in words) {
        val row = lexicon.getValue(word.word)
        val rank = if (word.word == level.root) cap.root else cap.rank
        verify(row.flags and 1 != 0 && row.rank in 1..rank && row.scowl <= if (dense && word.word.length > 3) 50 else 35,
            "answer policy")
        verify(word.word.all { ch -> word.word.count { it == ch } <= level.wheel.count { it == ch } }, "spellability")
        val cells = word.cells()
        for ((i, p) in cells.withIndex()) {
            val old = grid.put(p, word.word[i])
            verify(old == null || old == word.word[i], "matching letters")
            counts[p] = counts.getOrDefault(p, 0) + 1
        }
        for (end in listOf(cells.first(), cells.last())) ends[end] = ends.getOrDefault(end, 0) + 1
    }
    val width = grid.keys.maxOf { it.c } + 1
    val height = grid.keys.maxOf { it.r } + 1
    verify(grid.keys.minOf { it.r } == 0 && grid.keys.minOf { it.c } == 0 &&
        width in height..(if (expert) 10 else 9) && height <= if (expert) 8 else 7, "oriented box")
    val runs = buildSet {
        for ((dir, delta) in directions.withIndex()) for (start in grid.keys) {
            if (start - delta in grid || start + delta !in grid) continue
            val text = buildString {
                var p = start
                while (p in grid) {
                    append(grid.getValue(p))
                    p += delta
                }
            }
            add(Placed(text, start.r, start.c, dir))
        }
    }
    verify(runs == words.toSet(), "maximal runs")
    val first = grid.keys.first()
    val queue = ArrayDeque(listOf(first))
    val visited = hashSetOf(first)
    while (queue.isNotEmpty()) {
        val p = queue.removeFirst()
        for (delta in directions) for (neighbor in listOf(p + delta, p - delta)) {
            if (neighbor in grid && visited.add(neighbor)) queue.addLast(neighbor)
        }
    }
    verify(visited.size == grid.size, "connectivity")
    val crossings = counts.filterValues { it == 2 }.keys
    val blocks = grid.keys.count { p -> p + Cell(1, 0) in grid && p + Cell(0, 1) in grid && p + Cell(1, 1) in grid }
    val full = ArrayList<Int>()
    var short = 0
    for ((i, word) in words.withIndex()) {
        val cells = word.cells()
        val shared = cells.filter { it in crossings }
        verify(shared.size != 1 || shared.single() !in listOf(cells.first(), cells.last()), "no hangs")
        if (shared.size == cells.size) full.add(i) else if (cells.size == 3) short++
        if (!dense) for (p in cells.filterNot { it in crossings }) {
            val side = directions[1 - word.dir]
            verify(p - side !in grid && p + side !in grid, "open side contact")
        }
    }
    verify((if (dense) blocks >= 1 else blocks == 0) && crossings.size - words.size + 1 - blocks >= if (dense) 2 else 1,
        "blocks and loops")
    verify(dense || 2 * crossings.count { ends[it] == 2 } <= crossings.size, "elbows")
    verify(full == level.autoFound && full.size <= cap.full && words.size - full.size in cap.effective && short <= cap.short,
        "effective words and glue")
    verify(words.groupingBy { letterKey(it.word) }.eachCount().values.all { it <= if (dense) 2 else 1 }, "anagram families")
    verify(level.reveal.size == (cap.reveal * grid.size + 50) / 100 &&
        level.reveal.toSet().size == level.reveal.size && level.reveal.all { it in crossings }, "reveals")
}
