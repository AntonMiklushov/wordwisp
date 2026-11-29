package com.miklushov.wordwisp.engine

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.MessageDigest

internal fun DataInputStream.ascii(length: Int): String =
    ByteArray(length).also { readFully(it) }.toString(Charsets.US_ASCII)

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

internal fun readCertified(bytes: ByteArray, lex: Lexicon): List<IntArray> {
    val input = readAsset(bytes, "WWCR")
    val roots = Tier.entries.map { tier ->
        val count = input.readUnsignedShort()
        require(count in 1..(input.available() / 3))
        IntArray(count) {
            val id = input.u24()
            require(id in lex.words.indices && lex.has(id, ANSWER) && lex.words[id].length in tier.rules.wheel)
            id
        }
    }
    input.expectEnd()
    return roots
}

// These bytes and weekday tiers are part of the archive format across generator updates.
private const val DAILY_HEADER = "WWDL\u0001\u0001"
private val weekdays = listOf(Tier.EASY, Tier.EASY, Tier.MEDIUM, Tier.MEDIUM, Tier.HARD, Tier.HARD, Tier.EXPERT)
private const val DAILY_SALT = 0x4441494c59L

// Header, u16 day count, u24 offsets (including end), unchanged day records,
// then a word table: u24 count followed by (u24 ID, u8 length, ASCII word).
private class DailyRecords(private val bytes: ByteArray) {
    val offsets: IntArray
    val count: Int get() = offsets.lastIndex
    val words: Map<Int, String>?
    private val start: Int

    init {
        val input = DataInputStream(bytes.inputStream())
        require(bytes.size >= 8 && input.ascii(6) == DAILY_HEADER) { "Invalid WWDL magic or version" }
        val days = input.readUnsignedShort()
        require(days in 1..(input.available() / 3 - 1))
        offsets = IntArray(days + 1) { input.u24() }
        start = bytes.size - input.available()
        require(offsets.first() == 0 && offsets.last() <= input.available())
        for (i in 0 until days) require(offsets[i] < offsets[i + 1])
        input.skipBytes(offsets.last())
        words = if (input.available() == 0) null else buildMap {
            require(input.available() >= 3)
            val size = input.u24()
            require(size in 1..(input.available() / 7))
            repeat(size) {
                val id = input.u24()
                val length = input.readUnsignedByte()
                require(length in 3..8)
                val word = input.ascii(length)
                require(word.all { it in 'a'..'z' } && put(id, word) == null)
            }
            input.expectEnd()
        }
    }

    fun copyRecords(to: ByteArrayOutputStream) = to.write(bytes, start, offsets.last())

    fun decode(day: Int, wordAt: (Int) -> String): Level {
        require(day in 0 until count) { "Daily index out of range: $day" }
        val input = DataInputStream(ByteArrayInputStream(bytes, start + offsets[day], offsets[day + 1] - offsets[day]))
        val header = input.readUnsignedByte()
        val count = header and 31
        require(count in 1..24)
        val ops = input.u24()
        val difficulty = input.readDouble()
        var packedWheel = (input.readUnsignedByte().toLong() shl 32) or (input.readInt().toLong() and 0xffffffffL)
        val wheel = buildString {
            while (packedWheel != 0L) {
                append(('a' - 1) + (packedWheel.toInt() and 31))
                packedWheel = packedWheel ushr 5
            }
        }
        val words = List(count) {
            val word = wordAt(input.u24())
            val p = input.readUnsignedByte()
            Placed(word, p ushr 5, (p ushr 1) and 15, p and 1)
        }
        val reveal = List(input.readUnsignedByte()) {
            val p = input.readUnsignedByte()
            Cell(p ushr 4, p and 15)
        }
        val full = input.u24()
        input.expectEnd()
        return Level(weekdays[day % 7], wheel, words.first().word, words, reveal,
            words.indices.filter { full and (1 shl it) != 0 }, difficulty, header ushr 5, ops)
    }
}

internal class DailyArchive(bytes: ByteArray) {
    private val records = DailyRecords(bytes.copyOf())
    private val words = requireNotNull(records.words) { "WWDL is missing its word table" }

    operator fun get(day: Int): Level = records.decode(day) { id -> requireNotNull(words[id]) { "Unknown Daily word ID: $id" } }
}

/** Copies existing day records and adds consecutive new days with archive-local word IDs. */
class DailyAssetBuilder(private val existing: ByteArray? = null, private val legacyLexicon: (() -> ByteArray)? = null) {
    private val old = existing?.let(::DailyRecords)
    val count: Int get() = old?.count ?: 0

    fun append(levels: List<Level>): ByteArray {
        if (levels.isEmpty() && old?.words != null) return checkNotNull(existing).copyOf()
        require(count + levels.size in 1..0xffff)
        val words = old?.words?.toMutableMap() ?: legacyWords()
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
            val wheel = level.wheel.reversed().fold(0L) { acc, char -> (acc shl 5) or (char - 'a' + 1).toLong() }
            payload.writeByte((wheel ushr 32).toInt())
            payload.writeInt(wheel.toInt())
            for (w in level.words) {
                val id = ids.getOrPut(w.word) {
                    require(w.word.length in 3..8 && w.word.all { it in 'a'..'z' })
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
            out.writeBytes(DAILY_HEADER)
            out.writeShort(offsets.lastIndex)
            offsets.forEach { out.u24(it) }
            records.writeTo(out)
            out.u24(words.size)
            for ((id, word) in words.toSortedMap()) {
                out.u24(id)
                out.writeByte(word.length)
                out.writeBytes(word)
            }
        }
        return bytes.toByteArray()
    }

    private fun legacyWords(): MutableMap<Int, String> {
        val words = HashMap<Int, String>()
        val archive = old ?: return words
        val asset = requireNotNull(legacyLexicon) { "Legacy WWDL requires its original lexicon" }()
        val digest = MessageDigest.getInstance("SHA-256").digest(asset).joinToString("") { "%02x".format(it) }
        require(digest == "9e0972c8788f66cb29203681363da55e7055735dff21704b5511922fef08d762") {
            "Legacy WWDL requires the original Wordwisp v1 lexicon"
        }
        val lex = Lexicon(asset)
        for (day in 0 until count) archive.decode(day) { id ->
            words.getOrPut(id) {
                require(lex.has(id, ANSWER))
                lex.words[id]
            }
        }
        return words
    }
}

/** Build-time access to the same codecs and generator used by [Engine]. */
class AssetBuilder(lexicon: ByteArray) {
    private val lex = Lexicon(lexicon)

    fun roots(tier: Tier): List<Int> = roots(lex, tier)
    fun certifies(tier: Tier, root: Int): Boolean = certifies(lex, tier, root)

    fun daily(day: Int, certified: List<IntArray>): Level {
        require(day >= 0)
        val tier = weekdays[day % 7]
        val index = if (tier == Tier.EXPERT) day / 7 else 2 * (day / 7) + (day % 7) % 2
        val level = generate(lex, tier, certified[tier.ordinal], index, DAILY_SALT)
        val words = level.words
        val pairs = words.indices.sumOf { i ->
            (i + 1 until words.size).count { j -> nearDuplicate(words[i].word, words[j].word) }
        }
        check(pairs <= tier.rules.duplicates && level.ops in 0..4 * (tier.rules.budget + 5_000)) {
            "Daily $day violates its near-duplicate or operation budget"
        }
        return level
    }

    data class Row(val word: String, val rank: Int, val scowl: Int, val flags: Int)

    companion object {
        fun lexicon(rows: List<Row>): ByteArray = asset("WWLX") {
            u24(rows.size)
            var previous = ""
            for ((word, rank, scowl, flags) in rows) {
                require(word > previous && word.length in 3..8 && word.all { it in 'a'..'z' })
                val prefix = word.commonPrefixWith(previous).length
                writeByte(prefix)
                writeByte(word.length - prefix)
                writeBytes(word.substring(prefix))
                u24(rank)
                writeByte(scowl)
                writeByte(flags)
                previous = word
            }
        }

        fun certified(roots: List<IntArray>): ByteArray = asset("WWCR") {
            require(roots.size == Tier.entries.size)
            for (tier in roots) {
                require(tier.size in 1..0xffff)
                writeShort(tier.size)
                tier.forEach { u24(it) }
            }
        }
    }
}
