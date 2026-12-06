package com.miklushov.wordwisp.engine

import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class F169BloomDifficultyTest {
    private val languages = listOf("en", "ru")
    private fun lexicon(language: String) = asset(if (language == "ru") "ru/lexicon.bin" else "lexicon.bin")
    private fun engine(language: String) = Engine(
        lexicon(language), asset(if (language == "ru") "ru/certified.bin" else "certified.bin"),
    )

    // Bind the tier-aware entry point once D2 exposes it. At base the same requests
    // all execute the released untiered behavior, so failures measure the actual output.
    private val tieredStart = BloomRun.Companion::class.java.methods.singleOrNull {
        it.name == "start" && it.parameterCount == 4 && Tier::class.java in it.parameterTypes
    }

    private fun start(engine: Engine, seed: Long, tier: Tier): BloomRun {
        val times = listOf(seed, 0L).iterator()
        val method = tieredStart ?: return BloomRun.start(engine, seed, 0)
        val args = method.parameterTypes.map {
            when (it) {
                Tier::class.java -> tier
                Engine::class.java -> engine
                else -> times.next()
            }
        }
        return method.invoke(BloomRun.Companion, *args.toTypedArray()) as BloomRun
    }

    private fun clear(engine: Engine, initial: BloomRun, gap: Long = 0, observe: (BloomRun, BloomEvent) -> Unit = { _, _ -> }): BloomRun {
        var run = initial
        while (run.stage.stage == initial.stage.stage) {
            val slot = run.stage.words.indices.first { it !in run.solved }
            val (next, event) = run.submit(engine, run.stage.words[slot].word, run.at + gap)
            check(event.trace == Trace.Grid(slot)) { "${run.stage.wheel}: slot $slot returned ${event.trace}" }
            observe(next, event)
            run = next
        }
        return run
    }

    @Test fun mediumAndOtherModesKeepTheirBaseBytes() {
        assertEquals(2, GEN_VERSION)
        assertEquals(2, DICT_VERSION)
        val expected = mapOf("en" to "c4bf521f4e10a5ed5740c68631cd39606c83fa14282cd2fa92abd71e7a8f4576", "ru" to "b79068c8937a5ca5bc8565a796535abd25b40e85d22fe9eb42c96d460b883081")
        val actual = languages.associateWith { language ->
            val engine = engine(language)
            val digest = MessageDigest.getInstance("SHA-256")
            fun add(value: Any) { digest.update("$value\n".toByteArray(Charsets.UTF_8)) }
            fun addRun(run: BloomRun) {
                with(run) {
                    add(listOf(seed, stage, startedAt, hp.toBits(), flow.toBits(), at, score, found.sorted(),
                        solved.sorted(), words, longest, bestFlow.toBits(), ended))
                }
            }
            val kinds = mutableSetOf<BloomKind>()
            for (seed in listOf(0L, 6L, 19L, 5000L, 5099L, -19L)) {
                var run = start(engine, seed, Tier.MEDIUM)
                repeat(20) {
                    kinds += run.stage.kind
                    addRun(run)
                    run = clear(engine, run, gap = 1379) { after, event -> add(event); addRun(after) }
                }
                addRun(run.advance(run.at + 300_000))
            }
            assertTrue("$language sample covers start, growth and eight-letter swaps: $kinds",
                kinds.containsAll(listOf(BloomKind.START, BloomKind.GROW, BloomKind.SWAP8)))
            val fallback = start(engine, 5000, Tier.MEDIUM)
            // This wheel has no growable one-swap neighbor, so the next board must be fresh.
            val word = if (language == "en") "cat" else "кот"
            val stalled = fallback.stage.copy(stage = 16, wheel = if (language == "en") "actzzzzz" else "котяяяяя",
                words = listOf(Placed(word, 0, 0, 0)), added = listOf(word), used = listOf(word))
            val reset = clear(engine, fallback.copy(stage = stalled), gap = 1379) { after, event ->
                add(event)
                addRun(after)
            }
            assertEquals("$language last-resort stage", BloomKind.RESET, reset.stage.kind)

            var fills = 0
            // F116GridTest hashes wheels and placements. Here every Level field and
            // Custom outcome is pinned, along with the run transitions above.
            for (tier in Tier.entries) for (index in listOf(0, 4, 9, 63, 151)) {
                val endless = engine.endless(tier, index, 11)
                add(endless)
                add(engine.daily(tier, index))
                val shape = endless.words.flatMapTo(linkedSetOf(), Placed::cells)
                val custom = engine.custom(shape, index * 7919)
                if (custom is CustomResult.Filled) fills++
                add(custom)
            }
            assertTrue("$language sample must include a filled Custom grid", fills > 0)
            digest.digest().joinToString("") { "%02x".format(it) }.also {
                println("F169 base $language SHA-256=$it kinds=$kinds plus RESET customFilled=$fills")
            }
        }
        assertEquals("d9317da bilingual generation, HP, flow and points digests", expected, actual)
    }

    @Test fun eachTierChangesActualHpLoss() {
        val factors = listOf(0.7, 1.0, 1.25, 1.5)
        val errors = mutableListOf<String>()
        for (language in languages) {
            val engine = engine(language)
            for (stage in listOf(1, 6, 20)) {
                fun loss(tier: Tier): Double {
                    val run = start(engine, 19, tier)
                    val sameState = run.copy(stage = run.stage.copy(stage = stage), hp = 0.75)
                    return sameState.hp - sameState.advance(5000).hp
                }
                val medium = loss(Tier.MEDIUM)
                Tier.entries.zip(factors).forEach { (tier, factor) ->
                    val actual = loss(tier)
                    // Absolute tolerance in HP-bar units for Double arithmetic and tick rounding.
                    if (kotlin.math.abs(actual - medium * factor) > 1e-10)
                        errors += "$language stage $stage $tier expected ${factor}×, got ${actual / medium}×"
                }
            }
        }
        assertTrue(errors.joinToString("\n"), errors.isEmpty())
    }

    @Test fun easyUsesSixtyPercentOfTheMediumRankCaps() {
        val errors = mutableListOf<String>()
        for (language in languages) {
            val engine = engine(language)
            val lex = Lexicon(lexicon(language))
            // D1's Medium caps, indexed by wheel size 4..8 (including fresh boards).
            val caps = if (language == "en") listOf(4800, 6000, 9000, 15000, 24000)
                else listOf(10200, 15000, 19200, 24000, 24000)
            var count = 0
            var first = ""
            sample(engine, Tier.EASY) { seed, stage, word ->
                val rank = lex.answerRank(lex.id(word))
                val cap = caps[stage.wheel.length - 4]
                if (rank > cap) {
                    count++
                    if (first.isEmpty()) first = "seed $seed stage ${stage.stage} $word rank $rank > $cap"
                }
            }
            if (count > 0) errors += "$language Easy: $count words above cap, first $first"
        }
        assertTrue(errors.joinToString("\n"), errors.isEmpty())
    }

    @Test fun hardAllowsRareAndExpertAddsAtLeastTripleTheShare() {
        val errors = mutableListOf<String>()
        for (language in languages) {
            val engine = engine(language)
            val lex = Lexicon(lexicon(language))
            val rarePool = lex.words.indices.filter { lex.has(it, ANSWER) && lex.has(it, RARE) && lex.words[it].length in 3..8 }
            val newPool = rarePool.count { !lex.has(it, MAIN) }
            val totals = listOf(Tier.HARD, Tier.EXPERT).map { tier ->
                var added = 0
                var rare = 0
                var newlyAllowed = 0
                sample(engine, tier) { _, _, word ->
                    added++
                    val id = lex.id(word)
                    if (lex.has(id, RARE)) {
                        rare++
                        if (!lex.has(id, MAIN)) newlyAllowed++
                    }
                }
                Triple(added, rare, newlyAllowed)
            }
            val (hard, expert) = totals
            val report = "$language 100 runs × 20 stages: Hard ${hard.second}/${hard.first} " +
                "(${hard.second.toDouble() / hard.first}, ${hard.third} outside MAIN), " +
                "Expert ${expert.second}/${expert.first} (${expert.second.toDouble() / expert.first}, " +
                "${expert.third} outside MAIN); shipped 3–8-letter RARE pool ${rarePool.size} ($newPool outside MAIN)"
            println(report)
            if (hard.third == 0 || expert.third == 0 || expert.second.toLong() * hard.first < 3L * hard.second * expert.first)
                errors += "$report. Required: both tiers add RARE outside MAIN and Expert share is at least 3× Hard. " +
                    "Measured generated pool falls short."
        }
        assertTrue(errors.joinToString("\n"), errors.isEmpty())
    }

    @Test fun identicalPlayAtIdenticalHpAndFlowEarnsIdenticalPoints() {
        for (language in languages) {
            val engine = engine(language)
            val stage = start(engine, 6, Tier.MEDIUM).stage
            val outcomes = Tier.entries.map { tier ->
                val run = start(engine, 6, tier).copy(stage = stage)
                val points = mutableListOf<Int>()
                val after = clear(engine, run) { _, event -> points += event.points }
                points to after.score
            }
            assertTrue("$language fixture scores points", outcomes.first().second > 0)
            assertEquals("$language trace-by-trace points and stage clear", listOf(outcomes.first()), outcomes.distinct())
        }
    }

    private fun sample(engine: Engine, tier: Tier, inspect: (Long, BloomStage, String) -> Unit) {
        for (seed in 5000L until 5100L) {
            var run = start(engine, seed, tier)
            var previous = emptySet<String>()
            repeat(20) { index ->
                val stage = run.stage
                assertEquals(index + 1, stage.stage)
                val words = stage.words.map(Placed::word)
                val additions = words.filterNot { it in previous && it !in stage.dissolved }
                assertEquals("seed $seed stage ${stage.stage} additions", additions.sorted(), stage.added.sorted())
                additions.forEach { inspect(seed, stage, it) }
                previous = words.toSet()
                if (index < 19) run = clear(engine, run)
            }
        }
    }
}
