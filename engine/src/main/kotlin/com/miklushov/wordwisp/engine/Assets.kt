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
        alphabet.letters[index]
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

/** Ascending numbers as gaps, seven bits a byte, the lowest first. */
private fun DataOutputStream.places(places: List<Int>) {
    var last = -1
    for (place in places) {
        require(place > last)
        var gap = place - last - 1
        while (gap > 127) {
            writeByte(gap and 127 or 128)
            gap = gap ushr 7
        }
        writeByte(gap)
        last = place
    }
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
    // Older tables end after the root IDs. New tables add one opening count per tier; ё tables are always new.
    val yo = lex.alphabet == Alphabet.RUSSIAN_YO
    val legacy = input.available() == 0 && !yo
    val tiers = roots.map { ids ->
        val openingCount = if (legacy) minOf(10, ids.size) else input.readUnsignedByte()
        require(openingCount in 1..minOf(40, ids.size))
        CertifiedTier(ids, openingCount)
    }
    // The last section holds the chaos roots of each tier; only tables without ё may omit it.
    val chaos = if (input.available() == 0 && !yo) tiers else tiers.mapIndexed { i, tier ->
        val count = input.readUnsignedShort()
        require(count <= input.available() / 3)
        tier.copy(chaos = IntArray(count) {
            input.u24().also { id -> require(id in lex.words.indices && lex.has(id, CHAOS) && lex.words[id].length in lex.rules(Tier.entries[i]).wheel) }
        })
    }
    // A root stands once per list: a repeat would shrink an opening or chaos pool.
    require(chaos.all { it.roots.toSet().size == it.roots.size && it.chaos.toSet().size == it.chaos.size })
    input.expectEnd()
    return chaos
}

/** Build-time access to the same codecs and generator used by [Engine]. */
class AssetBuilder(lexicon: ByteArray, yo: ByteArray? = null) {
    private val lex = Lexicon(lexicon, yo)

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

        /**
         * The ё spellings of a Russian lexicon: [spellings] lists, for each changed one of the bonus [forms], its
         * words with the grid spelling first; [fewer] are the rows that stop being growable.
         */
        fun yo(forms: List<String>, spellings: Map<String, List<String>>, fewer: List<Int>): ByteArray = asset("WWYO") {
            val places = forms.indices.filter { forms[it] in spellings }
            u24(places.size)
            places(places)
            for (place in places) {
                val form = forms[place]
                val words = spellings.getValue(form)
                // The order the reader rebuilds: the е form, then the ё words by the place of their ё.
                val ordered = words.sortedBy { it.indexOf('ё') }
                val last = words.first() != ordered.first()
                require(words.first() == if (last) ordered.last() else ordered.first()) { "No mark for $words" }
                var mark = if (last) 32 else 0
                for (word in words) {
                    mark = mark or if (word == form) 16 else {
                        val at = word.indexOf('ё')
                        val nth = form.take(at + 1).count { it == 'е' } - 1
                        require(nth in 0..3 && word == form.replaceRange(at, at + 1, "ё")) { "No mark for $word" }
                        1 shl nth
                    }
                }
                writeByte(mark)
            }
            require(fewer.size <= 255)
            writeByte(fewer.size)
            places(fewer)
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
