package com.miklushov.wordwisp.engine

import java.io.File
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test

/** Shipped assets: exclusions, finishability, insult forms and a digest to compare between JVMs. */
class F116GridTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "tools/data/grid").isDirectory }
    private fun list(name: String) = File(root, "tools/data/grid/$name.txt").readLines().filter(String::isNotBlank).toSet()
    private fun bytes(path: String) = File(root, "app/src/main/assets/$path").readBytes()
    private fun engine(l: String): Engine {
        val d = if (l == "en") "" else "ru/"
        return Engine(bytes("${d}lexicon.bin"), bytes("${d}certified.bin"), bytes("${d}dailies.bin"))
    }

    /** insult-forms-*.txt is made by d1/insult_forms.py; only the homographs the Director kept stay accepted. */
    @Test fun everyFormOfAListedInsultIsRejected() {
        fun column(name: String) = requireNotNull(javaClass.getResourceAsStream("/d1/$name")).bufferedReader()
            .readLines().map { it.substringBefore('\t') }.toSet()
        val homographs = column("insult-homographs.tsv")
        val accepted = mutableListOf<String>()
        val seen = HashSet<String>()
        for (language in listOf("en", "ru")) {
            val engine = engine(language)
            val forms = column("insult-forms-$language.txt")
            val listed = list("insult-$language")
            assertEquals("Run insult_forms.py again", emptySet<String>(), listed - forms)
            assertEquals("A listed word is no homograph", emptySet<String>(), listed intersect homographs)
            assertEquals(true, engine.accepts(if (language == "en") "table" else "стол"))
            seen += forms
            accepted += (forms - homographs).filter(engine::accepts)
        }
        assertEquals("Homograph outside the fixtures", emptySet<String>(), homographs - seen)
        // The Director's ruling (D1.10.3): these everyday words stay, so that a fix cannot reject too much.
        val kept = "spiced spices spicing spicer spicers spicy spicier spiciest retarder".split(" ")
        assertEquals(kept.toSet(), homographs)
        assertEquals(emptyList<String>(), kept.filterNot(engine("en")::accepts))
        // «хохлить» is an everyday verb that only shares the form «хохлят» with an insult.
        assertEquals(emptyList<String>(), listOf("хохлит", "хохлить", "хохлил").filterNot(engine("ru")::accepts))
        assertEquals(emptyList<String>(), accepted)
    }

    @Test fun gridsExcludeListsFitAndRepeat() {
        for (language in listOf("en", "ru")) {
            val engine = engine(language)
            val lex = Lexicon(bytes((if (language == "en") "" else "ru/") + "lexicon.bin"))
            val forms = if (language == "ru") list("obscure-ru") else
                File(root, "tools/data/inflections.tsv").readLines().mapTo(HashSet()) { it.substringBefore('\t') }
            val out = list("never-$language") + list("crude-$language") + forms
            val problems = LinkedHashSet<String>()
            var digest = 17L
            var boards = 0
            fun check(where: String, words: List<Placed>, wheel: String, fresh: Collection<String>, rare: Int?, all: Boolean) {
                boards++
                digest = digest * 31 + (wheel + words).hashCode()
                val cells = HashMap<Cell, Char>()
                for (w in words) w.cells().forEachIndexed { i, c ->
                    if (cells.put(c, w.word[i]).let { it != null && it != w.word[i] }) problems += "$where crossing ${w.word}"
                }
                if (words.map { it.word }.toSet().size != words.size) problems += "$where duplicate"
                for (w in words) {
                    if (w.word in out) problems += "$where excluded ${w.word}"
                    if (!engine.accepts(w.word)) problems += "$where unaccepted ${w.word}"
                    val id = lex.id(w.word)
                    if (!all && lex.has(id, RARE) && !lex.has(id, MAIN)) problems += "$where rare ${w.word}"
                }
                for (w in fresh) if (!canSpell(w, wheel)) problems += "$where unspellable $w from $wheel"
                if (rare != null && words.count { lex.has(lex.id(it.word), RARE) } < rare) problems += "$where too few rare"
            }
            for (tier in Tier.entries) for (salt in listOf(0L, 11L, -987654321L)) for (index in 0 until 120) {
                val level = engine.endless(tier, index * 7, salt)
                check("endless $tier $salt ${index * 7}", level.words, level.wheel, level.words.map { it.word },
                    when (tier) { Tier.HARD -> 1; Tier.EXPERT -> 2; else -> null }, tier >= Tier.HARD)
                assertEquals(emptyList<Cell>(), level.reveal)
            }
            // Custom: random subsets of generated crosswords give many valid shapes.
            val random = Random(116)
            var filled = 0
            for (i in 0 until 600) {
                val level = engine.endless(Tier.entries[i % 4], i, 5L)
                val shape = level.words.shuffled(random).take(2 + random.nextInt(level.words.size - 1)).flatMapTo(HashSet()) { it.cells() }
                if (engine.shapeErrors(shape).isNotEmpty()) continue
                val result = engine.custom(shape, i * 7919) as? CustomResult.Filled ?: continue
                filled++
                check("custom $i", result.level.words, result.level.wheel, result.level.words.map { it.word }, null, false)
            }
            for (seed in 5000L until 5100L) {
                var stage = engine.bloomStart(seed)
                repeat(40) {
                    check("bloom $seed ${stage.stage}", stage.words, stage.wheel, stage.added, null, false)
                    stage = engine.bloomNext(seed, stage)
                }
            }
            println("F116 $language boards=$boards custom=$filled digest=$digest problems=${problems.size}")
            assertEquals(emptyList<String>(), problems.take(20))
        }
    }

    @Test fun oldDailyArchiveExclusionCount() {
        for (language in listOf("en", "ru")) {
            val engine = engine(language)
            val insult = list("insult-$language")
            val hits = (0 until 3650).flatMap { d -> engine.daily(d).words.filter { it.word in insult }.map { d to it.word } }
            println("F116 $language daily insults=${hits.size} first=${hits.take(8)}")
        }
    }
}
