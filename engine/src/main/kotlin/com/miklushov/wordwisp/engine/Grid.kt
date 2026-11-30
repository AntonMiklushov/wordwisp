package com.miklushov.wordwisp.engine

// Root at (16,16) leaves room around every in-bounds placement for neighbor checks.
internal const val STRIDE = 32
internal const val ORIGIN = 16 * STRIDE + 16
internal fun row(p: Int) = p / STRIDE
internal fun col(p: Int) = p % STRIDE
internal fun stride(dir: Int) = if (dir == 0) 1 else STRIDE
internal const val ACROSS = 64
private fun bit(dir: Int) = ACROSS shl dir
internal const val CROSSED = 192
internal const val LETTER = 63

internal class Candidate(val id: Int, val text: String, val key: String, val log: Int, val order: Int, count: Int) {
    val duplicates = BooleanArray(count)
}

private val suffixes = setOf("s", "es", "ed", "d", "ing", "er", "r", "ers", "ly", "y")
private val doubled = setOf("ed", "ing", "er")

internal fun nearDuplicate(a: String, b: String): Boolean {
    val short = if (a.length <= b.length) a else b
    val long = if (a.length <= b.length) b else a
    val prefix = maxOf(4, short.length - 1)
    if (short.length >= prefix && short.regionMatches(0, long, 0, prefix)) return true
    if (long.startsWith(short)) {
        val suffix = long.substring(short.length)
        if (suffix in suffixes || (suffix.firstOrNull() == short.last() && suffix.drop(1) in doubled)) return true
    }
    val stem = short.dropLast(1)
    return (short.endsWith('e') && long == stem + "ing") ||
        (short.endsWith('y') && (long == stem + "ies" || long == stem + "ied"))
}

internal data class Placement(val word: Candidate, val start: Int, val dir: Int) {
    fun cell(i: Int) = start + i * stride(dir)
}

internal data class Box(val top: Int, val bottom: Int, val left: Int, val right: Int) {
    val rows get() = bottom - top + 1
    val cols get() = right - left + 1
    fun include(start: Int, length: Int, dir: Int): Box {
        val r = row(start)
        val c = col(start)
        return Box(minOf(top, r), maxOf(bottom, r + (length - 1) * dir),
            minOf(left, c), maxOf(right, c + (length - 1) * (1 - dir)))
    }
}

internal class State(
    val alphabet: Alphabet,
    val cells: ByteArray = ByteArray(STRIDE * STRIDE),
    val positions: IntArray = IntArray(80),
    val words: ArrayList<Placement> = ArrayList(),
    var size: Int = 0,
    var box: Box = Box(row(ORIGIN), row(ORIGIN), col(ORIGIN), col(ORIGIN)),
    var duplicates: Int = 0,
    var short: Int = 0,
) {
    fun copy() = State(alphabet, cells.copyOf(), positions.copyOf(), ArrayList(words), size, box, duplicates, short)
    fun crossed(p: Int) = cells[p].toInt() and CROSSED == CROSSED

    fun put(placement: Placement) {
        val (word, start, dir) = placement
        for (other in words) if (word.duplicates[other.word.order]) duplicates++
        words.add(placement)
        if (word.text.length == 3) short++
        for (i in word.text.indices) {
            val p = placement.cell(i)
            if (cells[p] == 0.toByte()) positions[size++] = p
            cells[p] = (cells[p].toInt() or (alphabet.index(word.text[i]) + 1) or bit(dir)).toByte()
        }
        box = box.include(start, word.text.length, dir)
    }

    fun allows(word: Candidate, rules: Rules): Boolean {
        var family = 0
        var pairs = duplicates
        for (other in words) {
            if (other.word === word) return false
            if (other.word.key == word.key && ++family >= rules.family) return false
            if (word.duplicates[other.word.order] && ++pairs > rules.duplicates) return false
        }
        return pairs <= rules.duplicates
    }

    fun metrics(): Metrics {
        var crosses = 0
        var blocks = 0
        for (i in 0 until size) {
            val p = positions[i]
            if (crossed(p)) crosses++
            if (cells[p + 1] != 0.toByte() && cells[p + STRIDE] != 0.toByte() && cells[p + STRIDE + 1] != 0.toByte()) blocks++
        }
        var full = 0
        var hanging = 0
        var leaves = 0
        var short = 0
        var length = 0
        var log = 0
        var family = 0
        var elbows = 0
        val ends = IntArray(words.size * 2)
        for ((i, w) in words.withIndex()) {
            val n = w.word.text.length
            val last = w.cell(n - 1)
            val firstCrossed = crossed(w.start)
            val lastCrossed = crossed(last)
            var crossings = 0
            for (j in 0 until n) if (crossed(w.cell(j))) crossings++
            if (crossings == n) full++ else if (n == 3) short++
            if (crossings == 1) {
                if (firstCrossed || lastCrossed) hanging++
                if (n >= 4) leaves++
            }
            var relatives = 1
            for (j in 0 until i) {
                if (words[j].word.key == w.word.key) relatives++
                if (firstCrossed && (ends[2 * j] == w.start || ends[2 * j + 1] == w.start)) elbows++
                if (lastCrossed && (ends[2 * j] == last || ends[2 * j + 1] == last)) elbows++
            }
            ends[2 * i] = w.start
            ends[2 * i + 1] = last
            family = maxOf(family, relatives)
            length += n
            log += w.word.log
        }
        val n = words.size
        return Metrics(n, full, blocks, crosses - n + 1 - blocks, hanging, leaves, short, family, duplicates,
            if (crosses == 0) 1.0 else elbows.toDouble() / crosses,
            size.toDouble() / (box.rows * box.cols), 2.0 * crosses / n, length.toDouble() / n, log.toDouble() / (20 * n))
    }
}

internal data class Fit(val crossings: Int, val incidental: List<Placement>, val box: Box)

internal fun check(st: State, word: Candidate, start: Int, dir: Int, rules: Rules, pool: Map<String, Candidate>, ops: Ops): Fit? {
    ops.count++
    val along = stride(dir)
    val side = stride(1 - dir)
    val n = word.text.length
    val box = st.box.include(start, n, dir)
    if (if (rules.fixed) box.cols > rules.width || box.rows > rules.height
        else maxOf(box.rows, box.cols) > rules.width || minOf(box.rows, box.cols) > rules.height) return null
    val cells = st.cells
    if (cells[start - along] != 0.toByte() || cells[start + along * n] != 0.toByte()) return null
    var crossings = 0
    var incidental: MutableList<Placement>? = null
    for (i in 0 until n) {
        val p = start + along * i
        val old = cells[p].toInt()
        val letter = word.text[i]
        if (old != 0) {
            if (old and LETTER != st.alphabet.index(letter) + 1 || old and bit(dir) != 0) return null
            crossings++
            continue
        }
        if (cells[p - side] == 0.toByte() && cells[p + side] == 0.toByte()) continue
        if (!rules.dense) return null
        var top = p
        while (cells[top - side] != 0.toByte()) top -= side
        val run = StringBuilder()
        var q = top
        while (q == p || cells[q] != 0.toByte()) {
            if (cells[q].toInt() and bit(1 - dir) != 0) return null
            run.append(if (q == p) letter else st.alphabet.base + ((cells[q].toInt() and LETTER) - 1))
            q += side
        }
        ops.count += run.length
        val extra = pool[run.toString()] ?: return null
        if (extra === word || st.words.any { it.word === extra } || incidental?.any { it.word === extra } == true) return null
        if (incidental == null) incidental = ArrayList()
        incidental.add(Placement(extra, top, 1 - dir))
    }
    if (crossings == 0 || crossings == n) return null
    return Fit(crossings, incidental ?: emptyList(), box)
}

internal data class Metrics(
    val n: Int, val full: Int, val blocks: Int, val loops: Int, val hanging: Int, val leaves: Int,
    val short: Int, val family: Int, val duplicates: Int, val elbow: Double, val fill: Double,
    val cpw: Double, val meanLen: Double, val lrank: Double,
) {
    val effective get() = n - full
    fun score() = 3 * minOf(cpw, 3.0) + 2 * minOf(loops, 4) / 4.0 + 3 * fill +
        (meanLen - 3) - 3 * elbow - 1.5 * leaves / n

    fun passes(rules: Rules): Boolean =
        effective in rules.effective && hanging == 0 &&
            (!rules.dense || blocks >= 1) && elbow <= rules.elbow + 1e-9 &&
            full <= rules.full && short <= rules.short && family <= rules.family && duplicates <= rules.duplicates
}

internal inline fun hangs(length: Int, crossed: (Int) -> Boolean): Boolean =
    (crossed(0) || crossed(length - 1)) && (0 until length).count(crossed) == 1

internal fun rebuild(placements: List<Placement>, alphabet: Alphabet): State {
    val first = placements.first().start
    return State(alphabet, box = Box(row(first), row(first), col(first), col(first))).apply { placements.forEach(::put) }
}

internal fun stripHangs(initial: State): State {
    var state = initial
    while (true) {
        val drop = (1 until state.words.size).firstOrNull { i ->
            val w = state.words[i]
            hangs(w.word.text.length) { state.crossed(w.cell(it)) }
        } ?: return state
        state = rebuild(state.words.filterIndexed { i, _ -> i != drop }, state.alphabet)
    }
}
