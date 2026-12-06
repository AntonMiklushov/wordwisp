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

internal data class CertifiedTier(val roots: IntArray, val openingCount: Int, val chaos: IntArray = IntArray(0))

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
    // An optional last section holds the chaos roots of each tier.
    val chaos = if (input.available() == 0) tiers else tiers.mapIndexed { i, tier ->
        val count = input.readUnsignedShort()
        require(count <= input.available() / 3)
        tier.copy(chaos = IntArray(count) {
            input.u24().also { id -> require(id in lex.words.indices && lex.has(id, CHAOS) && lex.words[id].length in lex.rules(Tier.entries[i]).wheel) }
        })
    }
    input.expectEnd()
    return chaos
}

/** Build-time access to the same codecs and generator used by [Engine]. */
class AssetBuilder(lexicon: ByteArray) {
    private val lex = Lexicon(lexicon)

    fun roots(tier: Tier, chaotic: Boolean = false): List<Int> = roots(lex, tier, chaotic)
    fun probe(tier: Tier, root: Int, chaotic: Boolean = false): RootFit? = probe(lex, tier, root, chaotic)
    fun isChaos(id: Int): Boolean = lex.has(id, CHAOS)

    fun allows(tier: Tier, word: String, root: Boolean, chaotic: Boolean = false): Boolean {
        val id = lex.id(word)
        val rules = lex.rules(tier, chaotic)
        return lex.answer(id, chaotic) && rules.allows(lex, id, if (root) rules.rootRank else rules.rank)
    }

    data class RootFit(val id: Int, val effort: Int, val coverage: Double)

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

        fun certified(roots: List<IntArray>, openingCounts: List<Int>? = null, chaos: List<IntArray>? = null): ByteArray = asset("WWCR") {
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
            if (chaos != null) {
                require(openingCounts != null && chaos.size == roots.size)
                for (tier in chaos) {
                    writeShort(tier.size)
                    tier.forEach { u24(it) }
                }
            }
        }
    }
}
