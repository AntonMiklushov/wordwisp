package com.miklushov.wordwisp.engine

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

internal fun DataInputStream.ascii(length: Int): String =
    ByteArray(length).also { readFully(it) }.toString(Charsets.US_ASCII)

internal fun DataInputStream.letters(length: Int, alphabet: Alphabet): String =
    if (alphabet == Alphabet.ENGLISH) ascii(length) else CharArray(length) {
        val index = readUnsignedByte()
        require(index < alphabet.size) { "Invalid letter code $index" }
        alphabet.base + index
    }.concatToString()

internal const val BONUS_BLOCK_SIZE = 32

internal fun DataInputStream.u24(): Int = (readUnsignedByte() shl 16) or readUnsignedShort()
internal fun DataInputStream.expectEnd() = require(read() == -1) { "Unexpected trailing asset bytes" }

internal fun readAsset(asset: ByteArray, magic: String): DataInputStream {
    require(asset.size >= 6) { "Truncated $magic header" }
    return DataInputStream(ByteArrayInputStream(asset)).apply {
        require(ascii(4) == magic && readUnsignedByte() == GEN_VERSION && readUnsignedByte() == DICT_VERSION) {
            "Invalid $magic magic or version"
        }
    }
}

private fun DataOutputStream.letters(word: String, alphabet: Alphabet) {
    if (alphabet == Alphabet.ENGLISH) writeBytes(word) else word.forEach { writeByte(alphabet.index(it)) }
}

private fun asset(magic: String, write: DataOutputStream.() -> Unit): ByteArray {
    val bytes = ByteArrayOutputStream()
    DataOutputStream(bytes).use {
        it.writeBytes(magic)
        it.writeByte(GEN_VERSION)
        it.writeByte(DICT_VERSION)
        it.write()
    }
    return bytes.toByteArray()
}

private fun DataOutputStream.u24(n: Int) {
    require(n in 0..0xffffff)
    writeByte(n ushr 16)
    writeShort(n)
}

internal data class CertifiedTier(val roots: IntArray, val openingCount: Int)

internal fun readCertified(bytes: ByteArray, lex: Lexicon): List<CertifiedTier> {
    val input = readAsset(bytes, "WWCR")
    val roots = Tier.entries.map { tier ->
        val count = input.readUnsignedShort()
        require(count in 1..(input.available() / 3))
        IntArray(count) {
            val id = input.u24()
            require(id in lex.words.indices && lex.has(id, ANSWER) && lex.words[id].length in lex.rules(tier).wheel)
            id
        }
    }
    // Older tables end after the root IDs. New tables add one opening count per tier.
    val legacy = input.available() == 0
    val tiers = roots.map { ids ->
        val openingCount = if (legacy) minOf(10, ids.size) else input.readUnsignedByte()
        require(openingCount in 1..minOf(40, ids.size))
        CertifiedTier(ids, openingCount)
    }
    input.expectEnd()
    return tiers
}

// These bytes and weekday tiers are part of the archive format across generator updates.
private fun dailyHeader(alphabet: Alphabet): String =
    if (alphabet == Alphabet.ENGLISH) "WWDL\u0001\u0001" else "WWDR\u0001\u0001"
private val weekdays = listOf(Tier.EASY, Tier.EASY, Tier.MEDIUM, Tier.MEDIUM, Tier.HARD, Tier.HARD, Tier.EXPERT)
private const val DAILY_SALT = 0x4441494c59L
private const val DAILY_MIN_GAP = 60

// Header, u16 day count, u24 offsets (including end), unchanged day records,
// then a word table: u24 count followed by (u24 ID, u8 length, encoded word).
private class DailyRecords(private val bytes: ByteArray, private val alphabet: Alphabet) {
    val offsets: IntArray
    val count: Int get() = offsets.lastIndex
    val words: Map<Int, String>
    private val start: Int

    init {
        val input = DataInputStream(bytes.inputStream())
        require(bytes.size >= 8 && input.ascii(6) == dailyHeader(alphabet)) { "Invalid WWDL magic or version" }
        val days = input.readUnsignedShort()
        require(days in 1..(input.available() / 3 - 1))
        offsets = IntArray(days + 1) { input.u24() }
        start = bytes.size - input.available()
        require(offsets.first() == 0 && offsets.last() <= input.available())
        for (i in 0 until days) require(offsets[i] < offsets[i + 1])
        input.skipBytes(offsets.last())
        require(input.available() >= 3) { "WWDL is missing its word table" }
        words = buildMap {
            val size = input.u24()
            require(size in 1..(input.available() / 7))
            repeat(size) {
                val id = input.u24()
                val length = input.readUnsignedByte()
                require(length in 3..8)
                val word = input.letters(length, alphabet)
                require(word.all { it in alphabet.letters } && put(id, word) == null)
            }
            input.expectEnd()
        }
    }

    fun copyRecords(to: ByteArrayOutputStream) = to.write(bytes, start, offsets.last())

    fun decode(day: Int): Level {
        require(day in 0 until count) { "Daily index out of range: $day" }
        val input = DataInputStream(ByteArrayInputStream(bytes, start + offsets[day], offsets[day + 1] - offsets[day]))
        val header = input.readUnsignedByte()
        val count = header and 31
        require(count in 1..24)
        val ops = input.u24()
        val difficulty = input.readDouble()
        var packedWheel = (input.readUnsignedByte().toLong() shl 32) or (input.readInt().toLong() and 0xffffffffL)
        val words = List(count) {
            val id = input.u24()
            val word = requireNotNull(words[id]) { "Unknown Daily word ID: $id" }
            val p = input.readUnsignedByte()
            Placed(word, p ushr 5, (p ushr 1) and 15, p and 1)
        }
        val wheel = if (alphabet == Alphabet.ENGLISH) buildString {
            while (packedWheel != 0L) {
                append(('a' - 1) + (packedWheel.toInt() and 31))
                packedWheel = packedWheel ushr 5
            }
        } else CharArray(words.first().word.length) {
            val letter = alphabet.base + (packedWheel.toInt() and 31)
            packedWheel = packedWheel ushr 5
            letter
        }.concatToString()
        // Archives from before 0.7.0 stored open letters; no level has any now.
        repeat(input.readUnsignedByte()) { input.readUnsignedByte() }
        val full = input.u24()
        input.expectEnd()
        return Level(weekdays[day % 7], wheel, words.first().word, words, emptyList(),
            words.indices.filter { full and (1 shl it) != 0 }, difficulty, header ushr 5, ops)
    }
}

internal class DailyArchive(bytes: ByteArray, alphabet: Alphabet) {
    private val records = DailyRecords(bytes.copyOf(), alphabet)

    operator fun get(day: Int): Level = records.decode(day)
}

/** Copies existing day records and adds consecutive new days with archive-local word IDs. */
class DailyAssetBuilder(private val existing: ByteArray? = null, russian: Boolean = false) {
    private val alphabet = if (russian) Alphabet.RUSSIAN else Alphabet.ENGLISH
    private val old = existing?.let { DailyRecords(it, alphabet) }
    val count: Int get() = old?.count ?: 0

    fun wheels(): List<String> = List(count) { checkNotNull(old).decode(it).wheel }

    fun append(levels: List<Level>): ByteArray {
        if (levels.isEmpty() && existing != null) return existing.copyOf()
        require(count + levels.size in 1..0xffff)
        val words = old?.words?.toMutableMap() ?: mutableMapOf()
        val ids = words.entries.associateTo(HashMap()) { (id, word) -> word to id }
        var nextId = (words.keys.maxOrNull() ?: -1) + 1
        val records = ByteArrayOutputStream()
        val payload = DataOutputStream(records)
        val offsets = IntArray(count + levels.size + 1)
        old?.offsets?.copyInto(offsets)
        old?.copyRecords(records)
        for ((index, level) in levels.withIndex()) {
            val day = count + index
            require(level.words.size in 1..24 && level.step in 0..7)
            require(level.tier == weekdays[day % 7] && level.root == level.words.first().word)
            offsets[day] = records.size()
            payload.writeByte((level.step shl 5) or level.words.size)
            payload.u24(level.ops)
            payload.writeDouble(level.difficulty)
            val bias = if (alphabet == Alphabet.ENGLISH) 1 else 0
            val wheel = level.wheel.reversed().fold(0L) { acc, char ->
                (acc shl 5) or (alphabet.index(char) + bias).toLong()
            }
            payload.writeByte((wheel ushr 32).toInt())
            payload.writeInt(wheel.toInt())
            for (w in level.words) {
                val id = ids.getOrPut(w.word) {
                    require(w.word.length in 3..8 && w.word.all { it in alphabet.letters })
                    nextId++.also { words[it] = w.word }
                }
                payload.u24(id)
                payload.writeByte((w.r shl 5) or (w.c shl 1) or w.dir)
            }
            payload.writeByte(level.reveal.size)
            for (p in level.reveal) payload.writeByte((p.r shl 4) or p.c)
            payload.u24(level.autoFound.fold(0) { mask, i -> mask or (1 shl i) })
        }
        offsets[offsets.lastIndex] = records.size()
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeBytes(dailyHeader(alphabet))
            out.writeShort(offsets.lastIndex)
            offsets.forEach { out.u24(it) }
            records.writeTo(out)
            out.u24(words.size)
            for ((id, word) in words.toSortedMap()) {
                out.u24(id)
                out.writeByte(word.length)
                out.letters(word, alphabet)
            }
        }
        return bytes.toByteArray()
    }
}

/** Build-time access to the same codecs and generator used by [Engine]. */
class AssetBuilder(lexicon: ByteArray) {
    private val lex = Lexicon(lexicon)

    fun roots(tier: Tier): List<Int> = roots(lex, tier)
    fun probe(tier: Tier, root: Int): RootFit? = probe(lex, tier, root)

    fun allows(tier: Tier, word: String, root: Boolean): Boolean {
        val id = lex.id(word)
        val rules = lex.rules(tier)
        return lex.has(id, ANSWER) && rules.allows(lex, id, if (root) rules.rootRank else rules.rank)
    }

    data class RootFit(val id: Int, val effort: Int, val coverage: Double)

    fun dailySchedule(certified: List<IntArray>, previousWheels: List<String>, end: Int): IntArray {
        val owner = HashMap<String, Tier>()
        val priority = Tier.entries.sortedBy { tier ->
            certified[tier.ordinal].size - weekdays.count { it == tier } * end / 7
        }
        for (tier in priority) for (root in certified[tier.ordinal]) owner.putIfAbsent(lex.keys[root], tier)
        val order = Tier.entries.map { tier ->
            val roots = certified[tier.ordinal]
            val salt = mix(tier.id, 0, DAILY_SALT)
            IntArray(roots.size) { roots[permIndex(roots.size, it, salt)] }
        }
        val last = HashMap<String, Int>()
        for ((day, wheel) in previousWheels.withIndex()) last[letterKey(wheel)] = day
        return IntArray(end - previousWheels.size) { offset ->
            val day = previousWheels.size + offset
            val tier = weekdays[day % 7]
            var root = -1
            var earliest = day
            for (candidate in order[tier.ordinal]) {
                val key = lex.keys[candidate]
                val seen = last[key] ?: -1
                // Pair ordering can move either occurrence by one day.
                if (seen >= 0 && day - seen < DAILY_MIN_GAP + 2) continue
                if (seen < earliest || (seen == earliest && owner[key] == tier && owner[lex.keys[root]] != tier)) {
                    root = candidate
                    earliest = seen
                }
            }
            check(root >= 0) { "Daily $day has no $tier wheel outside the repeat window" }
            last[lex.keys[root]] = day
            root
        }
    }

    fun dailyPair(day: Int, root: Int, second: Int?): List<Level> {
        val first = dailyDraw(day, root)
        if (second == null) return listOf(first)
        return listOf(first, dailyDraw(day + 1, second)).sortedBy { it.difficulty }
    }

    private fun dailyDraw(day: Int, root: Int): Level {
        val tier = weekdays[day % 7]
        val index = if (tier == Tier.EXPERT) day / 7 else 2 * (day / 7) + (day % 7) % 2
        val level = generate(lex, tier, root, mix(DAILY_SALT, index.toLong()) and 0x7fffffff)
        val words = level.words
        val pairs = words.indices.sumOf { i ->
            (i + 1 until words.size).count { j -> nearDuplicate(words[i].word, words[j].word) }
        }
        val rules = lex.rules(tier)
        check(pairs <= rules.duplicates && level.ops in 0..4 * (rules.budget + 5_000)) {
            "Daily $day violates its near-duplicate or operation budget"
        }
        return level
    }

    data class Row(val word: String, val rank: Int, val scowl: Int, val flags: Int)

    companion object {
        fun lexicon(rows: List<Row>, russianBonus: ByteArray? = null): ByteArray {
            val alphabet = if (russianBonus == null) Alphabet.ENGLISH else Alphabet.RUSSIAN
            return asset(if (russianBonus == null) "WWLX" else "WWLR") {
                u24(rows.size)
                var previous = ""
                for ((word, rank, scowl, flags) in rows) {
                    require(word > previous && word.length in 3..8 && word.all { it in alphabet.letters })
                    val prefix = word.commonPrefixWith(previous).length
                    writeByte(prefix)
                    writeByte(word.length - prefix)
                    letters(word.substring(prefix), alphabet)
                    u24(rank)
                    writeByte(scowl)
                    writeByte(flags)
                    previous = word
                }
                if (russianBonus != null) write(russianBonus)
            }
        }

        fun certified(roots: List<IntArray>, openingCounts: List<Int>? = null): ByteArray = asset("WWCR") {
            require(roots.size == Tier.entries.size)
            for (tier in roots) {
                require(tier.size in 1..0xffff)
                writeShort(tier.size)
                tier.forEach { u24(it) }
            }
            if (openingCounts != null) {
                require(openingCounts.size == roots.size)
                for ((i, count) in openingCounts.withIndex()) {
                    require(count in 1..minOf(40, roots[i].size))
                    writeByte(count)
                }
            }
        }
    }
}
