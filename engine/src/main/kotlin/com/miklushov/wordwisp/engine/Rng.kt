package com.miklushov.wordwisp.engine

internal class Rng(private var state: Long) {
    fun next(): Long {
        state += 0x9E3779B97F4A7C15uL.toLong()
        var z = state
        z = (z xor (z ushr 30)) * 0xBF58476D1CE4E5B9uL.toLong()
        z = (z xor (z ushr 27)) * 0x94D049BB133111EBuL.toLong()
        return z xor (z ushr 31)
    }

    fun below(n: Long): Long = java.lang.Long.remainderUnsigned(next(), n)
    fun below(n: Int): Int = below(n.toLong()).toInt()
    fun unit(): Double = (next() ushr 11) * (1.0 / (1L shl 53))

    fun shuffle(word: String): String {
        val chars = word.toCharArray()
        for (i in chars.lastIndex downTo 1) {
            val j = below(i + 1)
            val letter = chars[i]
            chars[i] = chars[j]
            chars[j] = letter
        }
        return chars.concatToString()
    }
}

internal fun mix(vararg parts: Long): Long {
    var h = 0x243F6A8885A308D3L
    for (part in parts) h = Rng(h xor part).next()
    return h
}

internal fun permIndex(n: Int, index: Int, salt: Long): Int {
    val bits = Int.SIZE_BITS - (n - 1).countLeadingZeroBits()
    val half = maxOf(1, (bits + 1) / 2)
    val mask = (1 shl half) - 1
    var x = index
    do {
        var a = x ushr half
        var b = x and mask
        for (round in 0L..3L) {
            val next = a xor (mix(salt, round, b.toLong()).toInt() and mask)
            a = b
            b = next
        }
        x = (a shl half) or b
    } while (x !in 0 until n)
    return x
}
