package com.miklushov.wordwisp.tools

import com.miklushov.wordwisp.engine.AssetBuilder
import com.miklushov.wordwisp.engine.AssetBuilder.Row
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest

/** The folded Russian lexicon and its ё spellings (ru/yo.bin). */
internal fun buildRussianLexicon(data: File, lists: File): Pair<ByteArray, ByteArray> {
    val source = data.resolve("lexicon-hybrid.tsv")
    require(source.isFile) { "Prepare Russian data with python3 -B design/russian/fetch.py" }
    val yoSource = data.resolve("yo-spellings.tsv")
    require(yoSource.isFile) { "Prepare the ё spellings with python3 -B design/russian/yo.py" }
    // Any other spelling list changes ru/yo.bin without a sign.
    require(MessageDigest.getInstance("SHA-256").digest(yoSource.readBytes()).joinToString("") { "%02x".format(it) } ==
        "1db87f800043222f60ea971de26891ebe9dc3bd41016f57e24f1fd87219814b3") { "yo-spellings.tsv is not the committed file" }
    val alphabet = 'а'..'я'
    val rows = ArrayList<Row>()
    val rejected = insults(lists, "ru")
    val rare = gridList(lists, "rare-ru")
    val chaos = gridList(lists, "chaos-ru")
    // The local TSV can predate the answer review; its sensitive words stay bonus-only, as 0.6.5 shipped them.
    val sensitive = gridList(lists, "sensitive-ru")
    val body = ByteArrayOutputStream()
    val offsets = ArrayList<Int>()
    val forms = ArrayList<String>()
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
        val prefix = if (forms.size % 32 == 0) {
            offsets.add(body.size())
            0
        } else word.commonPrefixWith(previous).length
        body.write(prefix)
        body.write(word.length - prefix)
        for (i in prefix until word.length) body.write(word[i] - alphabet.first)
        forms.add(word)
        previous = word
    }
    val packed = ByteArrayOutputStream()
    DataOutputStream(packed).use { out ->
        out.writeInt(forms.size)
        offsets.forEach(out::writeInt)
        body.writeTo(out)
    }
    val applied = applyLists(rows, lists, "ru", gridList(lists, "obscure-ru"))
    val (marked, keys) = withGrowable(applied, alphabet)
    println("Russian nouns ${applied.count { it.flags and 1 != 0 }}, bonus forms ${forms.size}, growable keys $keys")
    val folded = marked.sortedBy(Row::word)
    val spellings = yoSource.readLines().map { it.split('\t') }.associate { it.first() to it.drop(1) }
    // Ё is a letter of its own here, so some wheels lose their neighbours.
    val (spelled, _) = withGrowable(applied.map { it.copy(word = spellings[it.word]?.first() ?: it.word) },
        alphabet + 'ё')
    val yoFlags = spelled.associate { it.word.replace('ё', 'е') to it.flags }
    // Only GROWABLE can differ between the two, so more flags mean a gained wheel.
    val fewer = folded.indices.filter { folded[it].flags != yoFlags.getValue(folded[it].word) }
    check(fewer.all { yoFlags.getValue(folded[it].word) < folded[it].flags }) { "Rows gain GROWABLE with ё" }
    return AssetBuilder.lexicon(folded, packed.toByteArray()) to AssetBuilder.yo(forms, spellings, fewer)
}

/** [rows] with GROWABLE set, and the number of growable keys; primary-only rows stay out of the wheels. */
private fun withGrowable(rows: List<Row>, alphabet: Iterable<Char>): Pair<List<Row>, Int> {
    val (primaryOnly, strict) = rows.partition { it.scowl == 127 }
    val grow = growable(strict, alphabet)
    return markGrowable(strict, grow) + primaryOnly to grow.size
}
