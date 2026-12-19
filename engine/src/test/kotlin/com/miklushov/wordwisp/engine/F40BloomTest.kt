package com.miklushov.wordwisp.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

@RunWith(Parameterized::class)
class F40BloomTest(private val language: String) {
    private val engine get() = engines.getValue(language).value
    private val runs get() = samples.getValue(language).value

    @Test fun o1StartWheelsVary() = checkVariety(stage = 1, minDistinct = 60, maxCopies = 10)

    // Release 0.6.5 gave 100 to 121 distinct wheels over eight blocks of 200 seeds; 93 is the approved ru floor.
    @Test fun o2StageFiveWheelsVary() =
        checkVariety(stage = 5, minDistinct = if (language == "ru") 93 else 100, maxCopies = 20)

    @Test fun o3GrowthRarelyAddsOnlyOneWord() {
        val growth = runs.flatMap { run ->
            run.zipWithNext().filter { (before, after) ->
                before.wheel.length < 8 && after.kind != BloomKind.RESET
            }
        }
        val singles = growth.count { (before, after) -> newWords(before, after).size == 1 }
        val result = "O3 $language: $singles/${growth.size} one-word growth stages (at most 2%)"
        println(result)
        assertTrue(result, growth.isNotEmpty() && singles * 50 <= growth.size)
    }

    @Test fun o4StabilityStaysWithinBudget() = checkStability(runs)

    internal fun checkYo(engine: Engine) {
        val sample = List(SEEDS) { seed ->
            generateSequence(engine.bloomStart(seed.toLong())) { engine.bloomNext(seed.toLong(), it) }
                .take(STAGES).toList()
        }
        checkVariety(1, 60, 10, sample)
        checkVariety(5, 100, 20, sample)
        checkStability(sample)
    }

    private fun checkStability(runs: List<List<BloomStage>>) {
        val stages = runs.flatten()
        val resets = stages.count { it.kind == BloomKind.RESET }
        val dissolves = stages.count { it.kind == BloomKind.DISSOLVE }
        val ops = stages.sumOf { it.ops.toLong() }
        val (baseDissolves, baseOps) = baseline.getValue(language)
        // 2026-12-01 ruling: Russian dissolves may reach 2% of all stages.
        val dissolveCap = if (language == "ru") stages.size / 50 else 2 * baseDissolves
        val result = "O4 $language: $resets/${stages.size} RESET, $dissolves/${stages.size} DISSOLVE, " +
            "${ops.toDouble() / stages.size} mean ops ($ops total)"
        println(result)
        assertTrue("$result (RESET at most 0.5%)", resets * 200 <= stages.size)
        assertTrue("$result (DISSOLVE at most $dissolveCap/${stages.size})", dissolves <= dissolveCap)
        assertTrue("$result (ops total at most ${1.5 * baseOps})", ops * 2 <= baseOps * 3)
    }

    @Test fun o6GridAndWheelContractsHold() {
        printFamiliaritySample()
        for ((seed, run) in runs.withIndex()) {
            val seen = mutableSetOf<String>()
            for ((index, stage) in run.withIndex()) {
                val before = run.getOrNull(index - 1)
                val where = "$language seed $seed stage ${index + 1}"
                assertEquals("$where stage number", index + 1, stage.stage)
                val added = newWords(before, stage)
                assertEquals("$where actual and reported additions", added.sorted(), stage.added.sorted())
                for (word in added) assertTrue("$where repeats $word", seen.add(word))
                assertEquals("$where has duplicate grid words", stage.words.size, stage.words.map { it.word }.toSet().size)
                val cells = stage.words.flatMap { it.cells() }
                assertTrue("$where has no grid", cells.isNotEmpty())
                val width = cells.maxOf { it.c } - cells.minOf { it.c } + 1
                val height = cells.maxOf { it.r } - cells.minOf { it.r } + 1
                assertTrue("$where grid is ${width}x$height (maximum 10x8)", width <= 10 && height <= 8)
                checkWheel(before, stage, where)
            }
        }
        println("O6 $language: ${runs.size * STAGES} stages obey placement, 10x8 and wheel contracts")
    }

    private fun checkWheel(before: BloomStage?, after: BloomStage, where: String) {
        val wheel = after.wheel
        assertTrue("$where wheel length ${wheel.length} outside 4..8", wheel.length in 4..8)
        if (before == null) {
            assertEquals("$where opening wheel length", 4, wheel.length)
            assertEquals("$where opening kind", BloomKind.START, after.kind)
            return
        }
        val old = before.wheel
        val growth = wheel.length - old.length
        val incoming = wheel.toSet().sumOf { letter ->
            maxOf(0, wheel.count { it == letter } - old.count { it == letter })
        }
        // design/generator/FINAL.md's Bloom chain permits a same-length fallback swap below eight letters.
        val legal = when (after.kind) {
            BloomKind.GROW -> growth == 1 && incoming == 1
            BloomKind.BRIDGE -> growth == 1 && incoming == 2
            BloomKind.SWAP -> old.length < 8 && growth == 0 && incoming == 1
            BloomKind.DISSOLVE -> old.length < 8 &&
                ((growth == 0 && incoming == 1) || (growth == 1 && incoming in 1..2))
            BloomKind.SWAP8 -> old.length == 8 && growth == 0 && incoming == 1
            BloomKind.RESET -> true
            BloomKind.START -> false
        }
        assertTrue("$where illegal ${after.kind} wheel transition $old → $wheel", legal)
    }

    private fun printFamiliaritySample() {
        for (seed in 0 until SEEDS step 17) {
            val run = runs[seed]
            for (number in listOf(1, 2 + seed / 17 % 4, 6 + seed / 17 % 10)) {
                val words = newWords(run.getOrNull(number - 2), run[number - 1])
                println("J7 $language seed=$seed stage=$number: ${words.joinToString()}")
            }
        }
        for (tier in listOf(Tier.EASY, Tier.MEDIUM)) for (index in 0 until 10) {
            val words = engine.endless(tier, index).words.joinToString { it.word }
            println("J7 $language Endless $tier board=${index + 1}: $words")
        }
    }

    private fun checkVariety(stage: Int, minDistinct: Int, maxCopies: Int, runs: List<List<BloomStage>> = this.runs) {
        val counts = runs.groupingBy { letterKey(it[stage - 1].wheel) }.eachCount()
        val (common, copies) = counts.maxBy { it.value }
        val result = "O${if (stage == 1) 1 else 2} $language: ${counts.size}/$SEEDS distinct stage-$stage wheels, " +
            "$common $copies/$SEEDS (need at least $minDistinct distinct, at most $maxCopies copies)"
        println(result)
        assertTrue(result, counts.size >= minDistinct && copies <= maxCopies)
    }

    private fun newWords(before: BloomStage?, after: BloomStage): List<String> {
        val kept = before?.words.orEmpty().map { it.word }.toSet() - after.dissolved.toSet()
        return after.words.map { it.word }.filterNot(kept::contains)
    }

    companion object {
        private const val SEEDS = 200
        private const val STAGES = 15

        // d2e109c, seeds 0..199, stages 1..15: 0 RESET in 3,000 stages in each language.
        // DISSOLVE count and total ops: English mean 8,940.043, Russian mean 3,561.863333.
        private val baseline = mapOf("en" to (29 to 26_820_129L), "ru" to (18 to 10_685_590L))

        private val engines = languages().associateWith { language ->
            lazy {
                if (language == "en") shippedEngine() else
                    Engine(asset("ru/lexicon.bin"), asset("ru/certified.bin"))
            }
        }

        private val samples = languages().associateWith { language ->
            lazy {
                val start = System.nanoTime()
                val engine = engines.getValue(language).value
                assertEquals(language, engine.language)
                List(SEEDS) { seed ->
                    generateSequence(engine.bloomStart(seed.toLong())) { engine.bloomNext(seed.toLong(), it) }
                        .take(STAGES).toList()
                }.also {
                    println("Sampled $language: $SEEDS runs × $STAGES stages in ${(System.nanoTime() - start) / 1_000_000} ms")
                }
            }
        }

        @JvmStatic @Parameterized.Parameters(name = "{0}")
        fun languages() = listOf("en", "ru")
    }
}

class F43BloomAnswersTest {
    // Owner ruling 2026-12-01: these Russian words are never grid answers in any mode; they stay bonus words.
    private val hidden = setOf("очко", "оргия", "кал", "рвота", "труп", "наркотик", "оспа", "попка")

    @Test fun ownerHiddenRussianWordsAreBonusOnly() {
        val lex = Lexicon(asset("ru/lexicon.bin"))
        val wrong = hidden.filter { word -> lex.id(word).let { it < 0 || lex.has(it, ANSWER) || !lex.has(it, BONUS) } }
        assertTrue("Russian words still answers or missing as bonus: $wrong", wrong.isEmpty())
    }

    @Test fun russianBloomNeverPlacesOwnerHiddenWords() {
        val engine = Engine(asset("ru/lexicon.bin"), asset("ru/certified.bin"))
        val placements = (0L until 30).flatMap { index ->
            // The app uses the start time in epoch milliseconds as the run seed.
            val seed = 1796040000000L + index * 792163L
            generateSequence(engine.bloomStart(seed)) { engine.bloomNext(seed, it) }
                .take(12).flatMap { stage ->
                    stage.words.asSequence().filter { it.word in hidden }.map { it.word to stage.stage }
                }.distinctBy { it.first }.map { (word, stage) -> "$word (seed $seed stage $stage)" }.toList()
        }
        assertTrue("Russian Bloom placed hidden answers: ${placements.joinToString()}", placements.isEmpty())
    }
}
