package com.miklushov.wordwisp.engine

import java.io.File
import java.util.zip.GZIPInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class F115EngineTest {
    @Test fun neverWordsKeepTheirReleaseAcceptanceExceptInsults() {
        val failures = mutableListOf<String>()
        for (language in listOf("en", "ru")) {
            val engine = d1Engine(language)
            val previous = releaseTraces(language)
            val never = never(language)
            val insults = gridWords("insult-$language.txt")
            assertTrue(insults.isNotEmpty() && never.containsAll(insults))
            assertTrue((never intersect previous).isNotEmpty())
            val source = engine.daily(0)
            for (word in never + if (language == "en") setOf("dyke") else emptySet()) {
                val accepted = word in previous && word !in insults && word != "dyke"
                val emptyGrid = source.copy(wheel = word, words = emptyList())
                for (form in variants(word)) {
                    val verdict = engine.classify(emptyGrid, form, emptySet())
                    val expected = if (accepted) Trace.Bonus else Trace.None
                    if (verdict != expected) failures += "$language $form: $verdict, expected $expected"
                }
                val mixed = word.map { lookalikes[it] ?: it }.joinToString("")
                if (mixed != word && engine.accepts(mixed)) failures += "$language accepted mixed script $mixed"
            }
        }
        assertTrue(failures.joinToString(), failures.isEmpty())
    }

    @Test fun sampledGeneratedBoardsMeetFiltersAndCanBeSolved() {
        val failures = mutableListOf<String>()
        for (language in listOf("en", "ru")) {
            val engine = d1Engine(language)
            val banned = excluded(language)
            val rare = gridWords("rare-$language.txt") - banned
            val oldMain = GZIPInputStream(checkNotNull(javaClass.getResourceAsStream("/d1/0.6.5-$language-answers.txt.gz")))
                .bufferedReader().useLines { it.toSet() }
            fun verify(wheel: String, words: List<Placed>, forbidden: Set<String>, note: String,
                pending: Set<String> = words.map(Placed::word).toSet(),
            ) {
                verifyCells(wheel, words, pending)
                val invalid = words.map(Placed::word).filter { it in forbidden || !engine.accepts(it) }
                if (invalid.isNotEmpty()) failures += "$language $note: $invalid"
            }
            for (tier in Tier.entries) for (salt in listOf(0L, -104L, Long.MAX_VALUE)) for (index in 0 until 32) {
                val level = engine.endless(tier, index, salt)
                val forbidden = if (tier <= Tier.MEDIUM) banned + rare else banned
                verify(level.wheel, level.words, forbidden, "$tier/$index/$salt")
                if (level.root in forbidden || level.reveal.isNotEmpty())
                    failures += "$language $tier/$index/$salt root=${level.root} reveal=${level.reveal}"
                val needed = if (tier == Tier.EXPERT) 2 else if (tier == Tier.HARD) 1 else 0
                if (level.words.count { it.word in rare } < needed) failures += "$language $tier/$index/$salt rare quota"
            }
            val classicBan = banned + (rare - oldMain)
            var fills = 0
            val kinds = mutableSetOf<BloomKind>()
            for (seed in 0 until 32) {
                val span = 3 + seed % 6
                val line = (0 until span).map { Cell(0, it) }.toSet()
                val cross = line + (1..3).map { Cell(it, span / 2) }
                val elbow = line + (1..2).map { Cell(it, span - 1) }
                for (shape in listOf(line, cross, elbow)) {
                    val code = ShareCode.encode(shape, seed, language)
                    val external = ShareCode.decode(code)
                    val result = engine.custom(external.cells, external.seed)
                    if (result is CustomResult.Filled) {
                        fills++
                        val level = result.level
                        assertEquals(shape, level.words.flatMap(Placed::cells).toSet())
                        verify(level.wheel, level.words, classicBan, "Custom $seed")
                        if (level.root in classicBan || level.reveal.isNotEmpty())
                            failures += "$language Custom $seed root=${level.root} reveal=${level.reveal}"
                    }
                }
                var run = BloomRun.start(engine, seed.toLong(), 0)
                repeat(20) {
                    val stage = run.stage
                    kinds += stage.kind
                    val pending = stage.words.filterIndexed { index, _ -> index !in run.solved }
                    verify(stage.wheel, stage.words, classicBan, "Bloom $seed/${stage.stage}",
                        pending.map(Placed::word).toSet())
                    for (slot in pending) {
                        if (run.stage != stage) break
                        val (next, verdict) = run.submit(engine, slot.word, 0)
                        assertTrue("$language Bloom $seed/${stage.stage} rejected ${slot.word}: $verdict",
                            verdict.trace is Trace.Grid || verdict.trace == Trace.Found)
                        run = next
                    }
                    assertEquals("$language Bloom $seed could not clear ${stage.stage}", stage.stage + 1, run.stage.stage)
                }
            }
            assertTrue("$language successful Custom fills: $fills", fills >= 48)
            assertTrue("$language Bloom reached $kinds", kinds.containsAll(listOf(BloomKind.START, BloomKind.GROW, BloomKind.SWAP8)))
            println("$language 384 Endless levels, $fills/96 Custom fills, 640 Bloom stages $kinds")
        }
        assertTrue("${failures.size} violations, e.g. ${failures.take(30)}", failures.isEmpty())
    }

    @Test fun identicalInputsAreStableInTwoFreshJvms() {
        val entries = listOf(F115BoardSnapshot::class.java, Engine::class.java, Unit::class.java)
        val path = entries.map { File(it.protectionDomain.codeSource.location.toURI()).path }
            .distinct().joinToString(File.pathSeparator)
        fun snapshot(): String {
            val process = ProcessBuilder(
                File(System.getProperty("java.home"), "bin/java").path,
                "-cp", path, F115BoardSnapshot::class.java.name, d1Repo.resolve("app/src/main/assets").path,
            ).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            assertEquals(output, 0, process.waitFor())
            assertEquals(output, 160, output.lineSequence().count { it.startsWith("Level(") || it.startsWith("BloomStage(") })
            return output
        }
        assertEquals(snapshot(), snapshot())
    }

    private fun excluded(language: String) = crude(language) + never(language) + gridWords("insult-$language.txt") +
        if (language == "en") forms() else emptySet()

    private fun variants(word: String) = setOf(word, word.uppercase(), word.replace('е', 'ё'), word.replace('е', 'ё').uppercase())

    private fun verifyCells(
        wheel: String, words: List<Placed>, pending: Set<String> = words.map(Placed::word).toSet(),
    ) {
        val board = mutableMapOf<Cell, Char>()
        assertTrue("empty board on $wheel", words.isNotEmpty())
        for (slot in words) {
            val remaining = wheel.toMutableList()
            for ((cell, char) in slot.cells().zip(slot.word.asIterable())) {
                if (slot.word in pending) assertTrue("${slot.word} cannot be traced on $wheel", remaining.remove(char))
                val previous = board.put(cell, char)
                assertTrue("${slot.word} conflicts at $cell on $wheel", previous == null || previous == char)
            }
        }
    }

    private val lookalikes = mapOf('а' to 'a', 'е' to 'e', 'о' to 'o', 'р' to 'p', 'с' to 'c', 'х' to 'x',
        'a' to 'а', 'e' to 'е', 'o' to 'о', 'p' to 'р', 'c' to 'с', 'x' to 'х')
}

object F115BoardSnapshot {
    @JvmStatic fun main(args: Array<String>) {
        check(GEN_VERSION == 2)
        for (language in listOf("en", "ru")) {
            val dir = File(args.single()).let { if (language == "en") it else it.resolve(language) }
            fun read(name: String) = dir.resolve("$name.bin").readBytes()
            val engine = Engine(read("lexicon"), read("certified"), read("dailies"))
            for (tier in Tier.entries) for (seed in 0 until 8) println(engine.endless(tier, seed, 987654321L))
            for (seed in 0 until 8) println((engine.custom(
                (0..4).map { Cell(0, it) }.toSet(), seed,
            ) as CustomResult.Filled).level)
            for (seed in 0L until 8) {
                var stage = engine.bloomStart(seed)
                repeat(5) {
                    println(stage)
                    if (it < 4) stage = engine.bloomNext(seed, stage)
                }
            }
        }
    }
}
