package com.miklushov.wordwisp.tools

import com.miklushov.wordwisp.engine.AssetBuilder
import com.miklushov.wordwisp.engine.AssetBuilder.Row
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File

internal fun buildRussianLexicon(data: File, lists: File): ByteArray {
    val source = data.resolve("lexicon-hybrid.tsv")
    require(source.isFile) { "Prepare Russian data with python3 -B design/russian/fetch.py" }
    val alphabet = 'а'..'я'
    val rows = ArrayList<Row>()
    val rejected = insults(lists, "ru")
    val rare = gridList(lists, "rare-ru")
    val chaos = gridList(lists, "chaos-ru")
    // The local TSV can predate the answer review; its sensitive words stay bonus-only, as 0.6.5 shipped them.
    val sensitive = gridList(lists, "sensitive-ru")
    val body = ByteArrayOutputStream()
    val offsets = ArrayList<Int>()
    var count = 0
    var previous = ""
    source.forEachLine(Charsets.UTF_8) { line ->
        val (word, marker, _, rank, flag) = line.split('\t')
        require(word.length in 3..8 && word > previous && word.all { it in alphabet })
        if (word in rejected) return@forEachLine
        when (if (word in sensitive) "SB" else flag) {
            "AB" -> rows.add(Row(word, rank.toInt(), marker.toInt().also { require(it in 0..127) }, 3))
            "SB" -> rows.add(Row(word, rank.toInt(), 0, 2))
            // Rare and chaos words that are only bonus forms need a row of their own.
            "B", "H" -> if (word in rare || word in chaos) rows.add(Row(word, rank.toInt(), 0, 2))
            else -> error("Invalid Russian flag for $word: $flag")
        }
        val prefix = if (count % 32 == 0) {
            offsets.add(body.size())
            0
        } else word.commonPrefixWith(previous).length
        body.write(prefix)
        body.write(word.length - prefix)
        for (i in prefix until word.length) body.write(word[i] - alphabet.first)
        count++
        previous = word
    }
    val packed = ByteArrayOutputStream()
    DataOutputStream(packed).use { out ->
        out.writeInt(count)
        offsets.forEach(out::writeInt)
        body.writeTo(out)
    }
    val applied = applyLists(rows, lists, "ru", gridList(lists, "obscure-ru"))
    val (primaryOnly, strict) = applied.partition { it.scowl == 127 }
    val grow = growable(strict, alphabet)
    println("Russian nouns ${applied.count { it.flags and 1 != 0 }}, bonus forms $count, growable keys ${grow.size}")
    return AssetBuilder.lexicon((markGrowable(strict, grow) + primaryOnly).sortedBy(Row::word),
        packed.toByteArray())
}
