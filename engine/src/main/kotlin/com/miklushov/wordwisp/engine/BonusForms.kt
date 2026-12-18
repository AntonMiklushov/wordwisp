package com.miklushov.wordwisp.engine

import java.io.DataInputStream

/** Russian bonus forms. Restart keys bound a lookup to one 32-word block. */
internal class BonusForms(input: DataInputStream, private val yo: YoSpellings? = null) {
    private val size = input.readInt().also { require(it in 1..input.available() / 3) }
    private val offsets = IntArray((size + BONUS_BLOCK_SIZE - 1) / BONUS_BLOCK_SIZE) { input.readInt() }
    private val body = ByteArray(input.available()).also { input.readFully(it) }
    private val alphabet = Alphabet.RUSSIAN
    private val restarts = Array(offsets.size) { i ->
        val offset = offsets[i]
        require(offset in 0 until body.size - 2 && (i == 0 && offset == 0 || i > 0 && offset > offsets[i - 1]))
        decode(offset, "")
    }.also { keys -> require((1 until keys.size).all { keys[it] > keys[it - 1] }) }

    fun classify(word: String): Trace = if (word in spellings(word.replace('ё', 'е'))) Trace.Bonus else Trace.None

    /** The words a [folded] form stands for, the grid spelling first; none if it is no form. */
    fun spellings(folded: String): List<String> {
        val form = find(folded)
        return if (form < 0) emptyList() else yo?.of(form, folded) ?: listOf(folded)
    }

    private fun find(word: String): Int {
        if (word.length !in 3..8) return -1
        val found = restarts.binarySearch(word)
        val block = if (found >= 0) found else -found - 2
        if (block < 0) return -1
        var offset = offsets[block]
        var previous = ""
        repeat(minOf(BONUS_BLOCK_SIZE, size - block * BONUS_BLOCK_SIZE)) { i ->
            val decoded = decode(offset, previous)
            val tag = body[offset + 1].toInt() and 255
            if (decoded == word) return block * BONUS_BLOCK_SIZE + i
            if (decoded > word) return -1
            previous = decoded
            offset += 2 + tag
        }
        return -1
    }

    private fun decode(offset: Int, previous: String): String {
        require(offset in 0 until body.size - 1)
        val prefix = body[offset].toInt()
        val suffix = body[offset + 1].toInt() and 255
        require(prefix in 0..previous.length && suffix > 0 && prefix + suffix in 3..8 && offset + 2 + suffix <= body.size)
        return buildString(prefix + suffix) {
            append(previous, 0, prefix)
            for (i in 0 until suffix) {
                val index = body[offset + 2 + i].toInt()
                require(index in 0 until alphabet.size)
                append(alphabet.letters[index])
            }
        }
    }
}

/** The folded forms that have ё spellings, by their place among the bonus forms. */
internal class YoSpellings(input: DataInputStream) {
    private val forms = input.places(input.u24())
    // Bits 0-3: which е becomes ё, one word each; 16: the е form is a word too; 32: the grid spelling is the last, not the first.
    private val marks = ByteArray(forms.size).also(input::readFully)
    val fewerGrowable = input.places(input.readUnsignedByte())
    init {
        require(marks.all { it.toInt() and 31 != 0 }) // A mark with no spelling would drop its word
        input.expectEnd()
    }

    /** Null for a form that is spelled as it is. */
    fun of(form: Int, folded: String): List<String>? {
        val mark = marks.getOrElse(forms.binarySearch(form)) { return null }.toInt()
        val words = buildList {
            if (mark and 16 != 0) add(folded)
            folded.indices.filter { folded[it] == 'е' }.forEachIndexed { nth, at ->
                if (mark and 15 and (1 shl nth) != 0) add(folded.replaceRange(at, at + 1, "ё"))
            }
        }
        return if (mark and 32 != 0) words.reversed() else words
    }

    /** Ascending numbers as gaps, seven bits a byte, the lowest first. */
    private fun DataInputStream.places(count: Int): IntArray {
        var last = -1
        return IntArray(count) {
            var gap = 0
            var shift = 0
            do {
                val byte = readUnsignedByte()
                gap = gap or (byte and 127 shl shift)
                shift += 7
            } while (byte > 127)
            last += gap + 1
            last
        }
    }
}
