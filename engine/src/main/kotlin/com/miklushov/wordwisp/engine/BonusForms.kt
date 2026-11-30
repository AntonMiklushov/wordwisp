package com.miklushov.wordwisp.engine

import java.io.DataInputStream

/** Russian bonus forms. Restart keys bound a lookup to one 32-word block. */
internal class BonusForms(input: DataInputStream) {
    private val size = input.readInt().also { require(it in 1..input.available() / 3) }
    private val offsets = IntArray((size + BONUS_BLOCK_SIZE - 1) / BONUS_BLOCK_SIZE) { input.readInt() }
    private val body = ByteArray(input.available()).also { input.readFully(it) }
    private val alphabet = Alphabet.RUSSIAN
    private val restarts = Array(offsets.size) { i ->
        val offset = offsets[i]
        require(offset in 0 until body.size - 2 && (i == 0 && offset == 0 || i > 0 && offset > offsets[i - 1]))
        decode(offset, "")
    }.also { keys -> require((1 until keys.size).all { keys[it] > keys[it - 1] }) }

    fun classify(word: String): Trace {
        if (word.length !in 3..8) return Trace.None
        val found = restarts.binarySearch(word)
        val block = if (found >= 0) found else -found - 2
        if (block < 0) return Trace.None
        var offset = offsets[block]
        var previous = ""
        repeat(minOf(BONUS_BLOCK_SIZE, size - block * BONUS_BLOCK_SIZE)) {
            val decoded = decode(offset, previous)
            val tag = body[offset + 1].toInt() and 255
            if (decoded == word) return if (tag and 128 == 0) Trace.Bonus else Trace.Hidden
            if (decoded > word) return Trace.None
            previous = decoded
            offset += 2 + (tag and 127)
        }
        return Trace.None
    }

    private fun decode(offset: Int, previous: String): String {
        require(offset in 0 until body.size - 1)
        val prefix = body[offset].toInt()
        val suffix = body[offset + 1].toInt() and 127
        require(prefix in 0..previous.length && suffix > 0 && prefix + suffix in 3..8 && offset + 2 + suffix <= body.size)
        return buildString(prefix + suffix) {
            append(previous, 0, prefix)
            for (i in 0 until suffix) {
                val index = body[offset + 2 + i].toInt()
                require(index in 0 until alphabet.size)
                append(alphabet.base + index)
            }
        }
    }
}
