package com.miklushov.wordwisp.engine

import java.io.DataInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class InvariantsTest {
    @Test
    fun endlessLevelsMeetTheTierInvariants() {
        checkLoopExamples()
        val engine = shippedEngine()
        for (tier in Tier.entries) {
            val roots = mutableSetOf<String>()
            for (index in 50..249) {
                val context = "Endless $tier[$index]"
                val level = engine.endless(tier, index)
                assertNotNull("$context §12.11 level", level)
                assertEquals("$context tier", tier, level.tier)
                assertTrue("$context repeats a certified root", roots.add(level.root))
                checkLevel(engine, level, context)
            }
        }
    }

    @Test
    fun dailyLevelsMeetTheTierInvariants() {
        val engine = shippedEngine()
        // Calendar index zero is Monday under the asset contract.
        val weekdays = listOf(Tier.EASY, Tier.EASY, Tier.MEDIUM, Tier.MEDIUM, Tier.HARD, Tier.HARD, Tier.EXPERT)
        for (day in 0..59) {
            val context = "Daily[$day]"
            val level = engine.daily(day)
            assertEquals("$context weekday tier", weekdays[day % 7], level.tier)
            checkLevel(engine, level, context)
        }
    }

    @Test
    fun endlessAndDailyAreRepeatableInTheSameJvmAndInReverseOrder() {
        val forward = shippedEngine()
        val inputs = Tier.entries.flatMap { tier -> (50..249).map { tier to it } }
        val endless = inputs.map { (tier, index) ->
            forward.endless(tier, index).snapshot().also { first ->
                assertEquals("repeat Endless $tier[$index]", first, forward.endless(tier, index))
            }
        }
        val dailies = (0..59).map { day ->
            forward.daily(day).snapshot().also { first ->
                assertEquals("repeat Daily[$day]", first, forward.daily(day))
            }
        }
        val reverse = shippedEngine()
        for (day in dailies.indices.reversed()) {
            assertEquals("reversed Daily[$day]", dailies[day], reverse.daily(day))
        }
        for (position in inputs.indices.reversed()) {
            val (tier, index) = inputs[position]
            assertEquals("reversed Endless $tier[$index]", endless[position], reverse.endless(tier, index))
        }
    }

    @Test
    fun dailiesRejectMismatchedGeneratorAndDictionaryVersions() {
        val dailies = asset("dailies.bin")
        val lexicon = asset("lexicon.bin")
        val certified = asset("certified.bin")
        DataInputStream(dailies.inputStream()).expectHeader("WWDL")
        assertNotNull(Engine(lexicon, certified, dailies).daily(0))
        for (versionOffset in listOf(4, 5)) {
            val corrupt = dailies.copyOf().apply { this[versionOffset] = 2 }
            assertThrows("Daily version at byte $versionOffset", IllegalArgumentException::class.java) {
                Engine(lexicon, certified, corrupt).daily(0)
            }
        }
    }
}

private fun Level.snapshot(): Level = copy(words = words.toList(), reveal = reveal.toList(), autoFound = autoFound.toList())

private data class TierCaps(
    val wheel: IntRange, val effective: IntRange, val minLength: Int, val rank: Int, val scowl: Int,
    val rootRank: Int, val loops: Int, val full: Int, val family: Int, val duplicatePairs: Int,
    val short: Int, val revealPercent: Int, val opBudget: Int,
)

private val caps = mapOf(
    Tier.EASY to TierCaps(5..5, 4..7, 3, 12_000, 35, 12_000, 1, 0, 1, 1, 4, 15, 90_000),
    Tier.MEDIUM to TierCaps(6..6, 6..9, 3, 15_000, 35, 8_000, 1, 0, 1, 1, 3, 5, 120_000),
    Tier.HARD to TierCaps(6..7, 8..11, 3, 25_000, 50, 12_000, 2, 2, 2, 1, 3, 0, 450_000),
    Tier.EXPERT to TierCaps(7..8, 10..14, 4, 40_000, 50, 20_000, 2, 3, 2, 0, 0, 0, 600_000),
)

private fun checkLevel(engine: Engine, level: Level, context: String) {
    val tier = caps.getValue(level.tier)
    val expert = level.tier == Tier.EXPERT
    val dense = level.tier == Tier.HARD || expert
    val grid = OracleGrid(level.words, context)
    val words = level.words.map { it.word }
    fun check(rule: Int, detail: String, holds: Boolean) = assertTrue("$context §12.$rule $detail", holds)

    grid.checkRunsAndConnectivity()
    check(2, "oriented box ${grid.width}×${grid.height}",
        grid.width in grid.height..(if (expert) 10 else 9) && grid.height in 1..(if (expert) 8 else 7))
    check(2, "normalized origin", grid.top == 0 && grid.left == 0)
    check(3, "root and wheel multiset", level.root in words && letterKey(level.root) == letterKey(level.wheel))
    check(3, "wheel size ${level.wheel.length}", level.wheel.length in tier.wheel)
    for ((index, word) in words.withIndex()) {
        check(3, "wheel cannot spell $word", canSpell(word, level.wheel))
        val entry = shippedLexicon[word]
        val rankCap = if (word == level.root) tier.rootRank else tier.rank
        val scowlCap = if (word.length == 3) 35 else tier.scowl
        check(4, "answer caps for $word", entry != null && 'A' in entry.flags &&
            entry.rank in 1..rankCap && entry.scowl <= scowlCap)
        check(4, "minimum length / glue for $word", word.length >= tier.minLength ||
            (word.length == 3 && index in grid.fullyCrossed))
    }
    grid.checkNoHangs()

    val full = grid.fullyCrossed
    check(6, "effective word count ${words.size - full.size}", words.size - full.size in tier.effective)
    check(6, "loops ${grid.loops}", grid.loops >= tier.loops)
    check(6, "fully crossed count ${full.size}", full.size <= tier.full)
    assertEquals("$context §3.3 autoFound", full, level.autoFound)
    if (dense) {
        check(6, "dense levels contain a filled 2×2", grid.blocks >= 1)
    } else {
        check(6, "open levels contain no filled 2×2", grid.blocks == 0)
        check(6, "elbows over half of crossings", 2 * grid.elbows <= grid.crossings.size)
        for ((index, cells) in grid.wordCells.withIndex()) {
            val across = level.words[index].dir == 0
            for (cell in cells.filterNot { it in grid.crossings }) {
                val side = if (across) Cell(1, 0) else Cell(0, 1)
                check(6, "side contact at $cell", cell + side !in grid.letters && cell - side !in grid.letters)
            }
        }
    }

    val family = words.groupingBy(::letterKey).eachCount().values.maxOrNull()
    val duplicatePairs = words.indices.sumOf { i ->
        (i + 1 until words.size).count { j -> nearDuplicate(words[i], words[j]) }
    }
    val short = words.indices.count { words[it].length == 3 && it !in full }
    check(7, "largest anagram family $family", family != null && family <= tier.family)
    check(7, "near-duplicate pairs $duplicatePairs", duplicatePairs <= tier.duplicatePairs)
    check(7, "chosen three-letter words $short", short <= tier.short)

    val revealCount = (tier.revealPercent * grid.letters.size + 50) / 100
    check(8, "reveal count $revealCount", level.reveal.size == revealCount)
    check(8, "reveals must be distinct crossings",
        level.reveal.toSet().size == level.reveal.size && level.reveal.all { it in grid.crossings })
    checkTraces(engine, level, context)
    check(11, "fallback step ${level.step}", level.step in 0..3)
    check(12, "chain ops ${level.ops}", level.ops in 0..4 * (tier.opBudget + 5_000))
}

private val inflectionSuffixes = setOf("s", "es", "ed", "d", "ing", "er", "r", "ers", "ly", "y")
private val doubledSuffixes = setOf("ed", "ing", "er")

// FINAL §3.1 and §3.4, with the v4 reference's concrete inflections and S2's prefix cutoff.
private fun nearDuplicate(a: String, b: String): Boolean {
    val (short, long) = if (a.length <= b.length) a to b else b to a
    val prefixLength = maxOf(4, short.length - 1)
    if (short.length >= prefixLength && short.take(prefixLength) == long.take(prefixLength)) return true
    if (long.startsWith(short)) {
        val suffix = long.substring(short.length)
        if (suffix in inflectionSuffixes) return true
        if (suffix.firstOrNull() == short.last() && suffix.drop(1) in doubledSuffixes) return true
    }
    val stem = short.dropLast(1)
    return (short.endsWith('e') && long == stem + "ing") ||
        (short.endsWith('y') && (long == stem + "ies" || long == stem + "ied"))
}

private operator fun Cell.plus(other: Cell) = Cell(r + other.r, c + other.c)
private operator fun Cell.minus(other: Cell) = Cell(r - other.r, c - other.c)
private val across = Cell(0, 1)
private val down = Cell(1, 0)

internal class OracleGrid(private val words: List<Placed>, private val context: String) {
    val wordCells = words.map { word ->
        assertTrue("$context §12.1 direction of ${word.word}", word.dir == 0 || word.dir == 1)
        assertTrue("$context §12.1 length of ${word.word}", word.word.length in 3..8)
        word.word.indices.map { i -> Cell(word.r + i * word.dir, word.c + i * (1 - word.dir)) }
    }
    private val directions = mutableMapOf<Cell, Int>()
    val letters: Map<Cell, Char> = buildMap {
        for ((index, word) in words.withIndex()) {
            val direction = 1 shl word.dir
            for ((i, cell) in wordCells[index].withIndex()) {
                val oldDirs = directions.getOrDefault(cell, 0)
                assertTrue("$context §12.1 same-direction overlap at $cell", oldDirs and direction == 0)
                directions[cell] = oldDirs or direction
                val oldLetter = put(cell, word.word[i])
                assertTrue("$context §12.1 conflicting letters at $cell", oldLetter == null || oldLetter == word.word[i])
            }
        }
    }

    init {
        assertTrue("$context §12.1 empty grid", letters.isNotEmpty())
    }

    val top = letters.keys.minOf { it.r }
    val left = letters.keys.minOf { it.c }
    val height = letters.keys.maxOf { it.r } - top + 1
    val width = letters.keys.maxOf { it.c } - left + 1
    val crossings = directions.filterValues { it == 3 }.keys
    val fullyCrossed = wordCells.indices.filter { i -> wordCells[i].all { it in crossings } }
    val blocks = letters.keys.count { it + across in letters && it + down in letters && it + across + down in letters }
    val loops = crossings.size - words.size + 1 - blocks
    val elbows = wordCells.flatMap { listOf(it.first(), it.last()) }
        .groupingBy { it }.eachCount().count { (cell, ends) -> cell in crossings && ends == 2 }

    fun checkRunsAndConnectivity() {
        assertEquals("$context §12.1 distinct words", words.size, words.map { it.word }.toSet().size)
        val runs = buildSet {
            for ((dir, delta) in listOf(across, down).withIndex()) {
                for (start in letters.keys) {
                    if (start - delta in letters || start + delta !in letters) continue
                    val word = buildString {
                        var cell = start
                        while (cell in letters) {
                            append(letters.getValue(cell))
                            cell += delta
                        }
                    }
                    add(Placed(word, start.r, start.c, dir))
                }
            }
        }
        assertEquals("$context §12.1 maximal runs", words.toSet(), runs)

        val first = letters.keys.first()
        val seen = mutableSetOf(first)
        val pending = ArrayDeque(listOf(first))
        while (pending.isNotEmpty()) {
            val cell = pending.removeFirst()
            for (neighbor in listOf(cell + across, cell - across, cell + down, cell - down)) {
                if (neighbor in letters && seen.add(neighbor)) pending.addLast(neighbor)
            }
        }
        assertEquals("$context §12.2 connected cells", letters.keys, seen)
    }

    fun checkNoHangs() {
        for ((index, cells) in wordCells.withIndex()) {
            val crossIndices = cells.indices.filter { cells[it] in crossings }
            val hanging = crossIndices.size == 1 && crossIndices.single() in listOf(0, cells.lastIndex)
            assertTrue("$context §12.5 hanging word ${words[index]}", !hanging)
        }
    }
}

private fun checkLoopExamples() {
    for ((rows, cols) in listOf(3 to 3, 3 to 4, 4 to 5, 3 to 8)) {
        val words = List(rows) { Placed("a".repeat(cols), it, 0, 0) } +
            List(cols) { Placed("a".repeat(rows), 0, it, 1) }
        assertEquals("§12.13 solid ${rows}×$cols", 0, OracleGrid(words, "solid").loops)
    }
    val ring = listOf(Placed("aaaaa", 0, 0, 0), Placed("aaaaa", 4, 0, 0),
        Placed("aaaaa", 0, 0, 1), Placed("aaaaa", 0, 4, 1))
    assertEquals("§12.13 ring", 1, OracleGrid(ring, "ring").loops)
}
