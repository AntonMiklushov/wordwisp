package com.miklushov.wordwisp.tools

import com.google.gson.JsonParser
import com.miklushov.wordwisp.engine.AssetBuilder.Row
import java.io.File

private const val ANSWER = 1
private const val BONUS = 2
private const val GROWABLE = 8
private const val RARE = 16
private const val MAIN = 32
private const val CHAOS = 4

private val wordPattern = Regex("[a-z]{3,8}")
private val basePattern = Regex("[a-z]+")
private val matchPattern = Regex("[a-z*]+")
private val wildcard = Regex("(.)\\*")
private val vowelGroups = Regex("[aeiouy]+")
private val endings = listOf("s", "x", "z", "ch", "sh", "o")
private const val VOWELS = "aeiou"

private enum class Policy { BLOCK, SLUR, ALLOW, ARCHAIC, REJECT }
private data class Filter(val policy: Policy, val origin: String)

private fun forms(base: String): Set<String> = buildSet {
    add(base)
    add(base + "s")
    if (endings.any { base.endsWith(it) }) add(base + "es")
    val cvc = base.length >= 3 && base.last() !in "aeiouwxy" &&
        base[base.lastIndex - 1] in VOWELS && base[base.lastIndex - 2] !in VOWELS &&
        vowelGroups.findAll(base.dropLast(1)).count() == 1
    val stem = if (cvc) base + base.last() else base
    for (suffix in listOf("ed", "ing", "er", "ers", "y")) add(stem + suffix)
    if (base.endsWith('e')) {
        add(base + "d")
        add(base + "r")
        add(base + "rs")
        add(base.dropLast(1) + "ing")
        add(base.dropLast(1) + "y")
    }
    if (base.endsWith('y')) {
        add(base.dropLast(1) + "ies")
        add(base.dropLast(1) + "ied")
    }
}

internal fun buildWords(data: File, audit: File): List<Row> {
    val enable = data.resolve("enable1.txt").useLines { it.filter(wordPattern::matches).toSet() }
    val scowl = HashMap<String, Int>()
    for (size in listOf(10, 20, 35, 40, 50, 55, 60, 70)) for (region in listOf("english", "american")) {
        data.resolve("scowl/$region-words.$size").useLines(Charsets.ISO_8859_1) { lines ->
            lines.filter(wordPattern::matches).forEach { scowl.putIfAbsent(it, size) }
        }
    }
    val vocabulary = enable + scowl.keys
    val counts = HashMap<String, Long>()
    data.resolve("gb_counts_vocab.tsv").forEachLine { line ->
        val (word, count) = line.split('\t')
        counts.putIfAbsent(word, count.toLong())
    }
    val ranked = vocabulary.filter { it in counts }.sortedWith(compareByDescending<String> { counts.getValue(it) }.thenBy { it })
    val rank = ranked.withIndex().associate { it.value to it.index + 1 }
    val reviewed = data.resolve("reviewed.tsv").useLines { lines ->
        lines.filter { it.isNotBlank() && !it.startsWith('#') }.associate { line ->
            val (word, policy) = line.split('\t')
            word to Policy.valueOf(policy.uppercase())
        }
    }
    val bases = filterBases(data, vocabulary)
    for ((word, policy) in reviewed) if (policy == Policy.BLOCK || policy == Policy.SLUR) {
        bases[word] = Filter(policy, "reviewed")
    }
    val blocked = HashMap<String, Filter>()
    val expansions = ArrayList<Pair<String, String>>()
    for ((base, filter) in bases.toSortedMap()) {
        for (form in forms(base).sorted()) {
            if (form !in vocabulary || form in reviewed) continue
            val old = blocked[form]
            if (old != null && (filter.policy != Policy.SLUR || old.policy == Policy.SLUR)) continue
            blocked[form] = if (form == base) filter else filter.copy(origin = filter.origin + "+infl")
            if (form != base && form !in bases) expansions.add(form to base)
        }
    }
    for ((word, policy) in reviewed) when (policy) {
        Policy.BLOCK, Policy.SLUR, Policy.REJECT -> if (word in vocabulary) blocked[word] = Filter(policy, "reviewed")
        Policy.ALLOW -> blocked.remove(word)
        Policy.ARCHAIC -> Unit
    }
    val unreviewed = expansions.filter { (word, _) ->
        word in enable && (blocked.getValue(word).policy == Policy.SLUR ||
            (scowl.getOrDefault(word, 99) <= 50 && rank.getOrDefault(word, 0) in 1..40_000))
    }.map { (form, base) -> "$form<$base" }.sorted()
    check(unreviewed.isEmpty()) { "Expansion-only hits need a reviewed.tsv line: ${unreviewed.joinToString(" ")}" }

    val source = enable.sorted().mapNotNull { word ->
        val policy = blocked[word]?.policy
        if (policy == Policy.SLUR || policy == Policy.REJECT) return@mapNotNull null
        val frequency = rank.getOrDefault(word, 0)
        val size = scowl.getOrDefault(word, 99)
        val answer = policy == null && reviewed[word] != Policy.ARCHAIC && size <= 50 && frequency > 0
        Row(word, frequency, size, BONUS or (if (answer) ANSWER else 0))
    }
    val forms = data.resolve("inflections.tsv").readLines().mapTo(HashSet()) { it.substringBefore('\t') }
    val rows = applyLists(source, data, "en", forms)
    // A 0.6.5 answer that is now only a form may still make its letters a growable wheel.
    val keyOnly = forms - gridList(data, "never-en") - gridList(data, "crude-en")
    val grow = growable(rows, keyOnly = keyOnly)
    val report = buildString {
        appendLine("Vocabulary: ${vocabulary.size}, ranked: ${rank.size}")
        appendLine("Words: ${rows.size}, answers: ${rows.count { it.flags and ANSWER != 0 }}, " +
            "listed: ${rows.count { it.flags and BONUS != 0 }}")
        appendLine("Growable keys by length 4..8: ${(4..8).map { n -> grow.count { it.length == n } }}")
        appendLine("Expansion-only hits outside review caps: ${expansions.map { (f, b) -> "$f<$b" }.sorted().joinToString(" ")}")
    }
    audit.mkdirs()
    audit.resolve("blocked.tsv").bufferedWriter().use { out ->
        for ((word, filter) in blocked.toSortedMap()) out.appendLine("$word\t${filter.policy.name.lowercase()}\t${filter.origin}")
    }
    audit.resolve("build_report.txt").writeText(report)
    print(report.lineSequence().take(3).joinToString("\n", postfix = "\n"))
    return markGrowable(rows, grow, keyOnly)
}

private fun filterBases(data: File, vocabulary: Set<String>): MutableMap<String, Filter> {
    val bases = HashMap<String, Filter>()
    val ldnoobw = Filter(Policy.BLOCK, "ldnoobw")
    data.resolve("ldnoobw-en").forEachLine { line ->
        val word = line.trim().lowercase()
        if (basePattern.matches(word)) bases.putIfAbsent(word, ldnoobw)
    }
    data.resolve("dsojevic-en.json").reader().use { input ->
        for (element in JsonParser.parseReader(input).asJsonArray) {
            val entry = element.asJsonObject
            val slur = entry.getAsJsonArray("tags")?.any { it.asString in setOf("racial", "lgbtq") } == true
            val filter = Filter(if (slur) Policy.SLUR else Policy.BLOCK, "dsojevic:${entry["id"].asString}")
            for (alternative in entry["match"].asString.split('|')) {
                if (!matchPattern.matches(alternative)) continue
                val matches = if ('*' in alternative) {
                    val pattern = Regex(wildcard.replace(alternative) { it.groupValues[1] + "+" })
                    vocabulary.filter(pattern::matches)
                } else if (alternative in vocabulary) listOf(alternative) else emptyList()
                for (word in matches) if (slur || word !in bases) bases[word] = filter
            }
        }
    }
    return bases
}

internal fun gridList(data: File, name: String): Set<String> =
    data.resolve("grid/$name.txt").readLines().filterTo(HashSet(), String::isNotBlank)

/** Group insults that are not accepted at all: no grid, no bonus, not in the lexicon. */
internal fun insults(data: File, language: String): Set<String> = gridList(data, "insult-$language").also {
    check(gridList(data, "never-$language").containsAll(it)) { "insult-$language must be a subset of never-$language" }
}

/**
 * The owner's word decisions (tools/data/grid) on top of the source answers. Group insults, crude
 * words and [forms] leave the grids and stay bonus words (chaos words get CHAOS: grid words only in chaotic mode); [insults] are dropped; rare words become grid words of
 * the hard tiers. MAIN remembers the source answers for Bloom HP.
 */
internal fun applyLists(rows: List<Row>, data: File, language: String, forms: Set<String> = emptySet()): List<Row> {
    val out = gridList(data, "never-$language") + gridList(data, "crude-$language") + forms
    val rare = gridList(data, "rare-$language") - out
    check(rows.mapTo(HashSet(), Row::word).containsAll(rare)) { "Rare $language words missing from the lexicon" }
    val rejected = insults(data, language)
    val chaos = gridList(data, "chaos-$language")
    return rows.filterNot { it.word in rejected }.map { row ->
        val main = if (row.flags and ANSWER != 0) MAIN else 0
        val flags = when (row.word) {
            in out -> row.flags and ANSWER.inv()
            in rare -> row.flags or ANSWER or RARE
            else -> row.flags
        }
        row.copy(flags = flags or main or if (row.word in chaos) CHAOS else 0)
    }
}

internal fun letterKey(word: String): String = word.toCharArray().apply { sort() }.concatToString()

// Bloom places answers, but no word that only the rare list made one. [keyOnly] words are never
// placed; those that were source answers still spell growable wheels.
private fun Row.isGrowing(keyOnly: Set<String>) =
    flags and ANSWER != 0 && (flags and RARE == 0 || flags and MAIN != 0) || flags and MAIN != 0 && word in keyOnly

internal fun markGrowable(rows: List<Row>, grow: Set<String>, keyOnly: Set<String> = emptySet()): List<Row> =
    rows.map { row ->
        if (row.isGrowing(keyOnly) && letterKey(row.word) in grow) row.copy(flags = row.flags or GROWABLE) else row
    }

internal fun growable(
    rows: List<Row>, alphabet: Iterable<Char> = 'a'..'z', keyOnly: Set<String> = emptySet(),
): Set<String> {
    val russian = alphabet.first() == 'а'
    val caps = if (russian) intArrayOf(17_000, 25_000, 32_000, 40_000, 40_000)
        else intArrayOf(8_000, 10_000, 15_000, 25_000, 40_000)
    val keys = Array(9) { HashSet<String>() }
    for (row in rows) {
        val word = row.word
        if (word.length >= 4 && row.isGrowing(keyOnly) && row.rank <= caps[word.length - 4]) {
            keys[word.length].add(letterKey(word))
        }
    }
    fun shorter(key: String) = key.indices.map { key.removeRange(it, it + 1) }
    fun neighbors(key: String, pool: Set<String>) = buildSet {
        for (base in shorter(key)) for (letter in alphabet) {
            val neighbor = letterKey(base + letter)
            if (neighbor != key && neighbor in pool) add(neighbor)
        }
    }

    var swaps: Set<String> = keys[8]
    if (russian) {
        // Keep the main swap network so new runs cannot start in isolated clusters.
        val remaining = swaps.toSortedSet()
        var largest = emptyList<String>()
        while (remaining.isNotEmpty()) {
            val first = remaining.first()
            remaining.remove(first)
            val component = mutableListOf(first)
            var cursor = 0
            while (cursor < component.size) {
                val adjacent = neighbors(component[cursor++], remaining)
                remaining.removeAll(adjacent)
                component.addAll(adjacent)
            }
            if (component.size > largest.size) largest = component
        }
        swaps = largest.toSet()
    } else {
        while (true) {
            val current = swaps
            swaps = current.filterTo(HashSet()) { neighbors(it, current).size >= 3 }
            if (swaps.size == current.size) break
        }
    }
    val grown = swaps.toMutableSet()
    for (length in 7 downTo 4) {
        if (russian) {
            // A bridge shares all but one old letter with the next wheel.
            val bases = keys[length + 1].filter { it in grown }.flatMap(::shorter).flatMap(::shorter).toHashSet()
            grown += keys[length].filter { key -> shorter(key).any { it in bases } }
        } else {
            grown += keys[length].filter { key -> alphabet.any { letterKey(key + it) in grown } }
        }
    }
    return grown
}
