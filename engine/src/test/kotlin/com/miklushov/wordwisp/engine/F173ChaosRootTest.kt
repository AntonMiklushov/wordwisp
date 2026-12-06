package com.miklushov.wordwisp.engine

import java.io.File
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

@RunWith(Parameterized::class)
class F173ChaosRootTest(private val language: String, private val tier: Tier, private val mode: String) {
    @Test fun chaoticModeUsesACuratedRoot() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "tools/data/grid").isDirectory }
        val chaos = File(root, "tools/data/grid/chaos-$language.txt").readLines().toSet()
        val bytes = d1Asset(language, "lexicon.bin")
        val engine = Engine(bytes, d1Asset(language, "certified.bin"))
        val chaotic = F173Modes(engine, true)
        val context = "$language $tier $mode"
        val witness = when (mode) {
            "Endless" -> (0..4999).firstNotNullOfOrNull { index ->
                chaotic.endless(tier, index, 0).root.takeIf { it in chaos }?.let { "index $index: $it" }
            }
            "Custom" -> {
                val shape = f173CustomRootShape(language)
                (0..999).firstNotNullOfOrNull { seed ->
                    val level = (chaotic.custom(shape, seed) as? CustomResult.Filled)?.level
                    level?.root?.takeIf { it in chaos }?.let { "seed $seed: $it" }
                }
            }
            else -> {
                val exhaustive = mode == "Bloom fresh reset"
                val lex = Lexicon(bytes)
                val fixture = f173ResetFixture(lex, chaos, language, exhaustive)
                (0L..999L).firstNotNullOfOrNull { seed ->
                    val stage = chaotic.next(seed, fixture, tier)
                    // The frozen first placement is the root. A multiword reset came
                    // from fresh; the final unused-word fallback can only return one.
                    val rootWord = stage.words.firstOrNull()?.word
                    if (stage.stage == 20 && stage.kind == BloomKind.RESET && rootWord in chaos &&
                        (stage.words.size > 1) == exhaustive) "seed $seed, stage 20: $rootWord" else null
                }
            }
        }
        assertNotNull("$context placed no chaos root in the predetermined range", witness)
        println("F173 $context $witness")
    }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0} {1} {2}")
        fun cases(): List<Array<Any>> = buildList {
            for (language in listOf("en", "ru")) {
                // Positive pools in the shipped-data projection at 05d4722.
                val endless = if (language == "en") listOf(Tier.EASY, Tier.MEDIUM, Tier.HARD)
                    else listOf(Tier.MEDIUM, Tier.HARD, Tier.EXPERT)
                for (tier in endless) add(arrayOf(language, tier, "Endless"))
                add(arrayOf(language, Tier.HARD, "Custom"))
                for (tier in Tier.entries) {
                    add(arrayOf(language, tier, "Bloom unused reset"))
                    if (language == "en" && tier != Tier.EASY) add(arrayOf(language, tier, "Bloom fresh reset"))
                }
            }
        }
    }
}

private fun f173ResetFixture(lex: Lexicon, chaos: Set<String>, language: String, exhaustive: Boolean): BloomStage {
    val word = if (language == "en") "cat" else "кот"
    val wheel = if (language == "en") "actzzzzz" else "котяяяяя"
    val available = if (exhaustive) setOf("shit", "his", "hit", "sit", "its") else emptySet()
    val firstChaos = if (language == "en") "bastard" else "разврат"
    // The wheel has no growable neighbor. Control which roots remain unused so
    // one fixture isolates the fresh search and the other exhausts its 4-letter keys.
    val used = (lex.words.filterIndexed { id, entry -> lex.has(id, ANSWER) || entry in chaos } + chaos)
        .toSortedSet().filter { entry ->
            if (exhaustive) entry !in available
            else entry.length == 4 || entry < firstChaos
        }
    return BloomStage(19, BloomKind.SWAP8, wheel, listOf(Placed(word, 0, 0, 0)),
        listOf(word), emptyList(), listOf(wheel), (used + word).distinct(), 0, 0)
}

// Closed crossings constrain the root more than the original one-slot shapes.
// Both frames produced a curated root when the shipped answer rows were enabled.
private fun f173CustomRootShape(language: String): Set<Cell> {
    val rows = if (language == "en") listOf(".#.#.....", ".########", ".#.#.....", ".#.#.....", ".#.#.....", "######...")
        else listOf("....#", "#####", "#.#.#", "###.#", "..#.#")
    return buildSet {
        for ((r, row) in rows.withIndex()) for ((c, mark) in row.withIndex()) {
            if (mark == '#') add(Cell(r, c))
        }
    }
}
