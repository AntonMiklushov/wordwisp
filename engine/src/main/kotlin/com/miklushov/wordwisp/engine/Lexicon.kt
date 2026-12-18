package com.miklushov.wordwisp.engine

private val logThresholds = intArrayOf(
    2, 2, 2, 2, 2, 2, 3, 3, 3, 4, 4, 4, 5, 6, 6, 7, 8, 8, 9, 10,
    12, 13, 15, 16, 18, 20, 23, 26, 29, 32, 36, 40, 45, 51, 57, 64, 71, 80, 90, 100,
    113, 126, 142, 159, 178, 200, 224, 252, 282, 317, 355, 399, 447, 502, 563, 631, 708, 795, 892, 1000,
    1123, 1259, 1413, 1585, 1779, 1996, 2239, 2512, 2819, 3163, 3549, 3982, 4467, 5012, 5624, 6310,
    7080, 7944, 8913, 10000, 11221, 12590, 14126, 15849, 17783, 19953, 22388, 25119, 28184, 31623,
    35482, 39811, 44669, 50119, 56235, 63096, 70795, 79433, 89126,
)

internal fun logRank(rank: Int): Int {
    var low = 0
    var high = logThresholds.size
    while (low < high) {
        val mid = (low + high) / 2
        if (logThresholds[mid] <= rank) low = mid + 1 else high = mid
    }
    return low
}

internal const val ANSWER = 1
internal const val BONUS = 2
/** Curated crude words: grid words only in chaotic mode. */
internal const val CHAOS = 4
internal const val GROWABLE = 8
internal const val RARE = 16
internal const val MAIN = 32
internal const val RUSSIAN_PRIMARY_ONLY = 127

internal enum class Alphabet(val letters: String) {
    ENGLISH(('a'..'z').joinToString("")), RUSSIAN(('а'..'я').joinToString("")),
    // Ё is the 33rd letter: codes still sort as the characters do (ё > я).
    RUSSIAN_YO(('а'..'я').joinToString("") + 'ё');

    val russian get() = this != ENGLISH
    val size = letters.length
    fun index(letter: Char): Int = if (letter == 'ё') 32 else letter - letters[0]
    fun normalize(word: String): String = word.lowercase().let {
        if (this == RUSSIAN) it.replace('ё', 'е') else it
    }
}

internal fun letterKey(word: String): String = word.toCharArray().apply { sort() }.concatToString()

internal fun subKeys(letters: String, minLen: Int): List<String> {
    val sorted = letterKey(letters)
    val buffer = CharArray(sorted.length)
    return buildList {
        fun visit(start: Int, length: Int) {
            if (start == sorted.length) {
                if (length >= minLen) add(buffer.concatToString(0, length))
                return
            }
            var end = start + 1
            while (end < sorted.length && sorted[end] == sorted[start]) end++
            visit(end, length)
            for (i in start until end) {
                buffer[length + i - start] = sorted[start]
                visit(end, length + i - start + 1)
            }
        }
        visit(0, 0)
    }
}

internal fun canSpell(word: String, wheel: String): Boolean =
    word.length <= wheel.length && word.all { ch -> word.count { it == ch } <= wheel.count { it == ch } }

/** [yo]: the ё spellings of a Russian [asset]; with them ё is a letter of its own. */
internal class Lexicon(asset: ByteArray, yo: ByteArray? = null) {
    val alphabet = if (asset.getOrNull(3) != 'R'.code.toByte()) Alphabet.ENGLISH else if (yo == null) Alphabet.RUSSIAN else Alphabet.RUSSIAN_YO
    private val forms: BonusForms?
    fun rules(tier: Tier, chaotic: Boolean = false): Rules = rulesFor(tier, alphabet).copy(chaotic = chaotic)

    val words: Array<String>
    val rank: IntArray
    val scowl: ByteArray
    val flags: ByteArray
    val logs: IntArray
    val keys: Array<String>
    val byKey: Map<String, IntArray>
    private val bonusByKey by lazy { index(BONUS) }
    private val chaosByKey by lazy { index(ANSWER or CHAOS) }

    init {
        val input = readAsset(asset, if (alphabet.russian) "WWLR" else "WWLX")
        val size = input.u24()
        require(size <= input.available() / 8)
        rank = IntArray(size)
        scowl = ByteArray(size)
        flags = ByteArray(size)
        logs = IntArray(size)
        var previous = ""
        words = Array(size) { i ->
            val prefix = input.readUnsignedByte()
            val suffix = input.readUnsignedByte()
            require(prefix <= previous.length && suffix > 0 && prefix + suffix in 3..8)
            val word = previous.take(prefix) + input.letters(suffix, alphabet)
            require(word > previous && word.all { it in alphabet.letters })
            rank[i] = input.u24()
            logs[i] = logRank(rank[i])
            scowl[i] = input.readByte()
            flags[i] = input.readByte()
            require(flags[i].toInt() in 1..63)
            previous = word
            word
        }
        val spellings = yo?.let { YoSpellings(readAsset(it, "WWYO")) }
        forms = if (alphabet.russian) BonusForms(input, spellings) else null
        input.expectEnd()
        if (spellings != null) respell(spellings.fewerGrowable)
        keys = Array(size) { if (has(it, ANSWER or CHAOS)) letterKey(words[it]) else "" }
        byKey = index(ANSWER)
    }

    /** Gives every row its grid spelling and sorts the rows again; [fewer] are the rows that stop being growable. */
    private fun respell(fewer: IntArray) {
        for (row in fewer) {
            require(has(row, GROWABLE))
            flags[row] = (flags[row].toInt() - GROWABLE).toByte()
        }
        val spelled = words.map(::spelling)
        val order = words.indices.sortedBy(spelled::get)
        val old = listOf(rank.copyOf(), logs.copyOf())
        val bytes = listOf(scowl.copyOf(), flags.copyOf())
        order.forEachIndexed { to, from ->
            words[to] = spelled[from]
            rank[to] = old[0][from]
            logs[to] = old[1][from]
            scowl[to] = bytes[0][from]
            flags[to] = bytes[1][from]
        }
    }

    /** The grid spelling of a [folded] word: ёлка for елка with ё on. */
    fun spelling(folded: String): String = forms?.spellings(folded)?.firstOrNull() ?: folded

    private fun index(flag: Int): Map<String, IntArray> {
        val groups = LinkedHashMap<String, MutableList<Int>>()
        for (id in words.indices) if (has(id, flag)) {
            val key = if (keys[id].isEmpty()) letterKey(words[id]) else keys[id]
            groups.getOrPut(key) { ArrayList() }.add(id)
        }
        return groups.mapValues { (_, ids) -> ids.toIntArray() }
    }

    fun id(word: String): Int = words.binarySearch(word)
    fun has(id: Int, flag: Int): Boolean = id in flags.indices && flags[id].toInt() and flag != 0

    /** The grid words: answers, and in chaotic mode the chaos words too. */
    fun answer(id: Int, chaotic: Boolean): Boolean = has(id, if (chaotic) ANSWER or CHAOS else ANSWER)
    fun keyed(chaotic: Boolean): Map<String, IntArray> = if (chaotic) chaosByKey else byKey

    /** Outside the rare tiers: every word but those that only the rare list made an answer. */
    fun classic(id: Int): Boolean = !has(id, RARE) || has(id, MAIN)

    fun spell(letters: String, minLen: Int = 3, index: Map<String, IntArray> = byKey): List<Int> =
        buildList { for (key in subKeys(letters, minLen)) index[key]?.forEach { add(it) } }

    // The Russian asset uses the SCOWL byte for the primary rank delta.
    fun answerRank(id: Int, primary: Boolean = false): Int {
        if (!alphabet.russian) return rank[id]
        val delta = scowl[id].toInt()
        if (delta == RUSSIAN_PRIMARY_ONLY) return if (primary) rank[id] else 0
        return rank[id] + if (primary) delta else 0
    }

    fun effort(wheel: String, placed: List<Placed>, autoFound: List<Int>, primary: Boolean = false): Int {
        fun order(id: Int): Long = ((answerRank(id, primary).takeIf { it > 0 } ?: (1 shl 24)).toLong() shl 24) + id
        val ids = placed.map { id(it.word) }
        val automatic = autoFound.map { ids[it] }.toSet()
        val required = ids.filterNot(automatic::contains)
        val rarest = LongArray(wheel.length + 1)
        for (id in required) {
            val length = words[id].length
            rarest[length] = maxOf(rarest[length], order(id))
        }
        // Russian effort follows the noun-first rule taught to players.
        val listed = if (forms == null) bonusByKey else byKey
        return required.count { !has(it, BONUS) } + spell(wheel, index = listed).count {
            it !in automatic && order(it) <= rarest[words[it].length]
        }
    }

    fun inflected(w: String): Boolean {
        fun hasRank(word: String): Boolean = id(word).let { it >= 0 && rank[it] > 0 }
        return (w.endsWith('s') && (hasRank(w.dropLast(1)) ||
            (w.endsWith("es") && hasRank(w.dropLast(2))) ||
            (w.endsWith("ies") && hasRank(w.dropLast(3) + "y")))) ||
            (w.endsWith("ed") && (hasRank(w.dropLast(2)) || hasRank(w.dropLast(1)))) ||
            (w.endsWith("ing") && (hasRank(w.dropLast(3)) || hasRank(w.dropLast(3) + "e")))
    }

    fun classify(words: List<Placed>, wheel: String, traced: String, found: Set<String>): Trace {
        val word = alphabet.normalize(traced)
        if (!canSpell(word, wheel)) return Trace.None
        val grid = words.indexOfFirst { it.word == word }
        if (grid >= 0) return Trace.Grid(grid)
        if (word in found) return Trace.Found
        forms?.let { return it.classify(word) }
        val id = id(word)
        return if (has(id, BONUS)) Trace.Bonus else Trace.None
    }
}
