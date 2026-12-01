package com.miklushov.wordwisp.tools

import com.miklushov.wordwisp.engine.AssetBuilder
import com.miklushov.wordwisp.engine.AssetBuilder.Row
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File

internal fun buildRussianLexicon(data: File): ByteArray {
    val source = data.resolve("lexicon-hybrid.tsv")
    require(source.isFile) { "Prepare Russian data with python3 -B design/russian/fetch.py" }
    val alphabet = 'а'..'я'
    val answers = ArrayList<Row>()
    val sensitiveBonuses = ArrayList<Row>()
    val body = ByteArrayOutputStream()
    val offsets = ArrayList<Int>()
    var count = 0
    var previous = ""
    source.forEachLine(Charsets.UTF_8) { line ->
        val (word, marker, _, rank, flag) = line.split('\t')
        require(word.length in 3..8 && word > previous && word.all { it in alphabet })
        when (flag) {
            "AB" -> answers.add(Row(word, rank.toInt(), marker.toInt().also { require(it in 0..127) }, 3))
            "SB" -> sensitiveBonuses.add(Row(word, rank.toInt(), 0, 2))
            "B", "H" -> Unit
            else -> error("Invalid Russian flag for $word: $flag")
        }
        val prefix = if (count % 32 == 0) {
            offsets.add(body.size())
            0
        } else word.commonPrefixWith(previous).length
        body.write(prefix)
        body.write((word.length - prefix) or if (flag == "H") 128 else 0)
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
    val strict = answers.filter { it.scowl != 127 }
    val grow = growable(strict, alphabet)
    println("Russian nouns ${answers.size}, bonus forms $count, growable keys ${grow.size}")
    return AssetBuilder.lexicon((markGrowable(strict, grow) + answers.filter { it.scowl == 127 } + sensitiveBonuses).sortedBy(Row::word),
        packed.toByteArray())
}
