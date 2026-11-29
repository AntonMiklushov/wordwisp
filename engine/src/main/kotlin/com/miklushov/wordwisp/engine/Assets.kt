package com.miklushov.wordwisp.engine

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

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

private val weekdays = listOf(Tier.EASY, Tier.EASY, Tier.MEDIUM, Tier.MEDIUM, Tier.HARD, Tier.HARD, Tier.EXPERT)
private const val DAILY_SALT = 0x4441494c59L

// WWDL: u16 day count, u24 offsets relative to the records (including the end).
// Each record packs step and word count, ops, difficulty, the shuffled wheel,
// placed word IDs with packed coordinates/direction, reveal cells and autoFound bits.
internal class DailyArchive(bytes: ByteArray, private val lex: Lexicon) {
    private val asset = bytes.copyOf()
    private val offsets: IntArray
    private val start: Int

    init {
        val input = readAsset(asset, "WWDL")
        val count = input.readUnsignedShort()
        require(count in 1..(input.available() / 3 - 1))
        offsets = IntArray(count + 1) { input.u24() }
        start = asset.size - input.available()
        require(offsets.first() == 0 && offsets.last() == input.available())
        for (i in 0 until count) require(offsets[i] < offsets[i + 1])
    }

    operator fun get(day: Int): Level {
        require(day in 0 until offsets.lastIndex) { "Daily index out of range: $day" }
        val input = DataInputStream(ByteArrayInputStream(asset, start + offsets[day], offsets[day + 1] - offsets[day]))
        val tier = weekdays[day % 7]
        val header = input.readUnsignedByte()
        val count = header and 31
        require(count in tier.rules.effective.first..tier.rules.maxWords && header ushr 5 in 0..3)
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
            val id = input.u24()
            require(lex.has(id, ANSWER))
            val p = input.readUnsignedByte()
            Placed(lex.words[id], p ushr 5, (p ushr 1) and 15, p and 1)
        }
        val reveal = List(input.readUnsignedByte()) {
            val p = input.readUnsignedByte()
            Cell(p ushr 4, p and 15)
        }
        val full = input.u24()
        input.expectEnd()
        return Level(tier, wheel, words.first().word, words, reveal,
            words.indices.filter { full and (1 shl it) != 0 }, difficulty, header ushr 5, ops)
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

    fun dailies(levels: List<Level>): ByteArray {
        val records = ByteArrayOutputStream()
        val payload = DataOutputStream(records)
        val offsets = IntArray(levels.size + 1)
        for ((day, level) in levels.withIndex()) {
            require(level.tier == weekdays[day % 7] && level.root == level.words.first().word)
            offsets[day] = records.size()
            payload.writeByte((level.step shl 5) or level.words.size)
            payload.u24(level.ops)
            payload.writeDouble(level.difficulty)
            val wheel = level.wheel.reversed().fold(0L) { acc, char -> (acc shl 5) or (char - 'a' + 1).toLong() }
            payload.writeByte((wheel ushr 32).toInt())
            payload.writeInt(wheel.toInt())
            for (w in level.words) {
                payload.u24(lex.id(w.word))
                payload.writeByte((w.r shl 5) or (w.c shl 1) or w.dir)
            }
            payload.writeByte(level.reveal.size)
            for (p in level.reveal) payload.writeByte((p.r shl 4) or p.c)
            payload.u24(level.autoFound.fold(0) { mask, i -> mask or (1 shl i) })
        }
        offsets[levels.size] = records.size()
        return asset("WWDL") {
            writeShort(levels.size)
            offsets.forEach { u24(it) }
            records.writeTo(this)
        }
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
