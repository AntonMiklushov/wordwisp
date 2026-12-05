package com.miklushov.wordwisp.engine

import kotlin.math.ln
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class F51BloomHpOracleTest {
    @Test fun gridWordsRestoreFullHpInBothLanguages() {
        assertEquals("English stage 1", 0.85, en.sample().gridGain(), EPS)
        assertEquals("Russian stage 5", 0.95 / (1 + 0.6 * ln(5.0)), ru.sample().gridGain(), EPS)
    }

    @Test fun offGridMainAnswersRestoreHalfHp() {
        val (english, englishWord) = en.bonus(en.wordsWithFlags(MAIN, ANSWER, BONUS))
        english.checkBonus(englishWord, factor = 0.5, answer = true)
        val (russian, russianWord) = ru.bonus(ru.wordsWithFlags(MAIN, ANSWER, BONUS))
        russian.checkBonus(russianWord, factor = 0.5, answer = true)
    }

    @Test fun englishBonusOnlyWordRestoresThirtyPercentHp() {
        val (sample, word) = en.bonus(listOf("hist"))
        sample.checkBonus(word)
    }

    @Test fun russianObliqueFormRestoresThirtyPercentHp() {
        val (sample, word) = ru.bonus(listOf("трона"))
        sample.checkBonus(word)
    }

    @Test fun englishCrudeWordRestoresThirtyPercentHp() {
        val (sample, word) = en.bonus(listOf("shit"))
        sample.checkBonus(word)
    }

    @Test fun russianCrudeWordRestoresThirtyPercentHp() {
        val (sample, word) = ru.bonus(listOf("говна"))
        sample.checkBonus(word)
    }

    @Test fun russianSensitiveBonusOnlyWordRestoresThirtyPercentHp() {
        val word = "рвота"
        assertEquals("SB ships with the bonus bit only", BONUS, ru.lexicon.flags[ru.lexicon.id(word)].toInt())
        val (sample, _) = ru.bonus(listOf(word))
        sample.checkBonus(word)
    }

    @Test fun previouslyFoundAnswerBonusRestoresFullHpOnItsGeneratedSlot() {
        val (run, _, word) = promotionFixture(synthetic = false)
        val (withBonus, event) = run.submit(en.engine, word, run.at)
        assertEquals(Trace.Bonus, event.trace)
        assertFullHpWithoutRescoring(clearStage(en.engine, withBonus), word, 0.75)
    }

    @Test fun previouslyFoundNonAnswerBonusRestoresFullHpIfItHasALaterSlot() {
        val (run, donor, word) = promotionFixture(synthetic = true)
        assertFalse(en.lexicon.has(en.lexicon.id(word), ANSWER))
        val (withBonus, event) = run.submit(en.engine, word, run.at)
        assertEquals(Trace.Bonus, event.trace)
        val next = clearStage(en.engine, withBonus)
        val slot = next.stage.words.single { it.word == donor }
        // Generation only places answers. Extend the stage-two slot by one cell to exercise submit's precedence.
        val stage = next.stage.copy(
            words = next.stage.words.map { if (it == slot) it.copy(word = word) else it },
            added = next.stage.added.map { if (it == slot.word) word else it },
            used = next.stage.used.map { if (it == slot.word) word else it },
        )
        assertFullHpWithoutRescoring(next.copy(stage = stage), word, 0.85)
    }

    private fun promotionFixture(synthetic: Boolean): Triple<BloomRun, String, String> {
        val lexicon = en.lexicon
        val fourLetterBonuses = en.wordsWithFlags(BONUS).filter {
            val id = lexicon.id(it)
            !lexicon.has(id, ANSWER) && !lexicon.has(id, MAIN)
        }.groupBy(::letterKey)
        for (seed in 0L until 1_000) {
            val run = BloomRun.start(en.engine, seed, 0)
            val next = en.engine.bloomNext(seed, run.stage)
            val nextRun = run.copy(stage = next, solved = next.words.indices.filter { next.words[it].word !in next.added }.toSet())
            val current = run.stage.words.map(Placed::word)
            for ((index, slot) in next.words.withIndex()) {
                if (slot.word.length != 3 || !nextRun.isNonClearingSlot(index)) continue
                if (!synthetic && slot.word !in current && canSpell(slot.word, run.stage.wheel) &&
                    lexicon.has(lexicon.id(slot.word), BONUS) && lexicon.has(lexicon.id(slot.word), MAIN)
                ) return Triple(drain(run), slot.word, slot.word)
                if (synthetic) {
                    val bonus = fourLetterBonuses[letterKey(run.stage.wheel)].orEmpty().firstOrNull {
                        it.startsWith(slot.word) && canSpell(it, next.wheel) && it !in current &&
                            next.words.none { placed -> placed.word == it }
                    }
                    if (bonus != null) return Triple(drain(run), slot.word, bonus)
                }
            }
        }
        error("No matching English Bloom bonus promotion in the first 1,000 seeds (synthetic=$synthetic)")
    }

    private fun assertFullHpWithoutRescoring(run: BloomRun, word: String, stageOneGain: Double) {
        val before = drain(run)
        val slot = before.stage.words.indexOfFirst { it.word == word }
        assertEquals("English promotion stage", 2, before.stage.stage)
        assertTrue("$word was already found and now has an unsolved slot", word in before.found && slot >= 0 && slot !in before.solved)
        val (after, event) = before.submit(en.engine, word, before.at)
        assertEquals(BloomEvent(Trace.Grid(slot), 0, false), event)
        assertTrue("$word solved its slot", slot in after.solved)
        assertEquals(before.score, after.score)
        assertEquals(before.flow, after.flow, EPS)
        assertEquals("$word full grid HP", stageOneGain / (1 + 0.6 * ln(2.0)), after.hp - before.hp, EPS)
    }

    private class Fixtures(val language: String, val stage: Int, val length: Int, val points: Int, val flow: Double) {
        val engine = d1Engine(language)
        val lexicon = Lexicon(d1Asset(language, "lexicon.bin"))

        fun wordsWithFlags(vararg flags: Int): List<String> = lexicon.words.indices.filter { id ->
            lexicon.words[id].length == length && flags.all { lexicon.has(id, it) }
        }.map { lexicon.words[it] }

        private fun samples(): Sequence<Sample> {
            assertEquals(language, engine.language)
            return (0L until 1_000).asSequence().mapNotNull { seed ->
                var run = BloomRun.start(engine, seed, 0)
                repeat(stage - 1) { run = clearStage(engine, run) }
                val slot = run.stage.words.indices.firstOrNull {
                    run.stage.words[it].word.length == length && run.isNonClearingSlot(it)
                } ?: return@mapNotNull null
                Sample(engine, lexicon, run, run.stage.words[slot].word, points, flow)
            }
        }

        fun sample(): Sample = samples().firstOrNull()?.drained()
            ?: error("No $language stage-$stage Bloom comparison slot in the first 1,000 seeds")

        fun bonus(words: Collection<String>): Pair<Sample, String> {
            val byKey = words.filter { it.length == length }.groupBy(::letterKey)
            for (sample in samples()) {
                val run = sample.run
                val word = subKeys(run.stage.wheel, length).asSequence().flatMap { byKey[it].orEmpty() }.firstOrNull {
                    it !in run.found && run.stage.words.none { slot -> slot.word == it }
                }
                if (word != null) return sample.drained() to word
            }
            error("No $language stage-$stage Bloom bonus from ${words.take(5)} in the first 1,000 seeds")
        }
    }

    private data class Sample(
        val engine: Engine, val lexicon: Lexicon, val run: BloomRun, val gridWord: String,
        val basePoints: Int, val baseFlowGain: Double,
    ) {
        fun drained() = copy(run = drain(run))

        fun gridGain(): Double {
            val (after, event) = run.submit(engine, gridWord, run.at)
            assertTrue("$gridWord must solve a grid slot without clearing the stage", event.trace is Trace.Grid && !event.cleared)
            assertTrue("$gridWord must not reach the HP cap", after.hp < 1.0)
            return after.hp - run.hp
        }

        fun checkBonus(word: String, factor: Double = 0.3, answer: Boolean = false) {
            val where = "${engine.language} seed ${run.seed} stage ${run.stage.stage} '$word'"
            assertEquals("$where answer membership", answer, lexicon.has(lexicon.id(word), ANSWER))
            assertEquals("$where comparison word length", gridWord.length, word.length)
            val (after, event) = run.submit(engine, word, run.at)
            assertEquals("$where score gain", basePoints, after.score - run.score)
            assertEquals("$where flow gain", baseFlowGain, after.flow - run.flow, EPS)
            assertEquals("$where HP gain relative to $gridWord", factor, (after.hp - run.hp) / gridGain(), EPS)
            assertEquals(where, BloomEvent(Trace.Bonus, basePoints, false), event)
        }
    }

    private companion object {
        const val EPS = 1e-12

        // Points and flow gains measured on 7e12363.
        val en by lazy { Fixtures("en", 1, 4, 15, 0.0525) }
        val ru by lazy { Fixtures("ru", 5, 5, 30, 0.07) }

        fun clearStage(engine: Engine, initial: BloomRun): BloomRun {
            var run = initial
            for (slot in initial.stage.words) {
                if (run.stage.stage != initial.stage.stage) break
                run = run.submit(engine, slot.word, run.at).first
            }
            assertEquals(initial.stage.stage + 1, run.stage.stage)
            return run
        }

        fun drain(run: BloomRun): BloomRun {
            val drainMs = ((run.hp - 0.1) / BloomRules.drainPerSecond(run.stage.stage) * 1000).toLong()
            return run.advance(run.at + drainMs).also { assertTrue("HP before submit", it.hp in 0.09..0.11) }
        }
    }
}
