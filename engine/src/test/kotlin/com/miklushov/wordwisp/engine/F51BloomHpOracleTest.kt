package com.miklushov.wordwisp.engine

import java.security.MessageDigest
import kotlin.math.ln
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class F51BloomHpOracleTest {
    @Test fun gridWordsRestoreFullHpInBothLanguages() {
        assertEquals("English stage 1", 0.85, en.gridGain(), EPS)
        assertEquals("Russian stage 5", 0.95 / (1 + 0.6 * ln(5.0)), ru.gridGain(), EPS)
    }

    @Test fun offGridMainAnswersRestoreHalfHp() {
        en.checkBonus("hits", factor = 0.5, answer = true)
        ru.checkBonus("вагон", factor = 0.5, answer = true)
    }

    @Test fun englishBonusOnlyWordRestoresThirtyPercentHp() = en.checkBonus("hist")

    @Test fun russianObliqueFormRestoresThirtyPercentHp() = ru.checkBonus("трона")

    @Test fun englishHiddenWordRestoresThirtyPercentHp() = en.checkBonus("shit", trace = Trace.Hidden)

    @Test fun russianHiddenWordRestoresThirtyPercentHp() = ru.checkBonus("говна", trace = Trace.Hidden)

    @Test fun russianSensitiveBonusOnlyWordRestoresThirtyPercentHp() {
        val word = "рвота"
        assertEquals("SB ships with the bonus bit only", BONUS, ru.lexicon.flags[ru.lexicon.id(word)].toInt())
        ru.checkBonus(word)
    }

    @Test fun previouslyFoundAnswerBonusRestoresFullHpOnItsGeneratedSlot() {
        val (withBonus, event) = en.run.submit(en.engine, "his", en.run.at)
        assertEquals(Trace.Bonus, event.trace)
        assertFullHpWithoutRescoring(clearStage(en.engine, withBonus), "his", 0.75)
    }

    @Test fun previouslyFoundNonAnswerBonusRestoresFullHpIfItHasALaterSlot() {
        val word = "hist"
        assertFalse(en.lexicon.has(en.lexicon.id(word), ANSWER))
        val (withBonus, event) = en.run.submit(en.engine, word, en.run.at)
        assertEquals(Trace.Bonus, event.trace)
        val next = clearStage(en.engine, withBonus)
        val slot = next.stage.words.single { it.word == "his" }
        // Generation only places answers. Extend the stage-two slot by one cell to exercise submit's precedence.
        val stage = next.stage.copy(
            words = next.stage.words.map { if (it == slot) it.copy(word = word) else it },
            added = next.stage.added.map { if (it == slot.word) word else it },
            used = next.stage.used.map { if (it == slot.word) word else it },
        )
        assertFullHpWithoutRescoring(next.copy(stage = stage), word, 0.85)
    }

    @Test fun shippedLanguageAssetsMatchBase7e12363() {
        val hashes = mapOf(
            "certified.bin" to "e8b24c22ac6773f7fc4f26adc41a49ff45b6a98eeff3aa78531e2afef4bf4c97",
            "dailies.bin" to "a21b4368e204d975066f9d9fb80e4a2d5a8879afe4824cbda79b8f4b4d054cb6",
            "lexicon.bin" to "6e6a0817c688ddef4fa7ae1cb11b5e2d9e2c163afc8f772214cb3691daa41074",
            "ru/certified.bin" to "90782a02710b6b8eda87483dafb744fcbb7b0158a111ebb00b084a1ac18da726",
            "ru/dailies.bin" to "6406304d741795501622896acd1a514eb18d0ab0090850eec2217d9494aace81",
            "ru/lexicon.bin" to "db05e6092f722df4cdc4a880b71aa992964e37759d09039c0f03137024a80586",
        )
        for ((name, expected) in hashes) {
            val digest = MessageDigest.getInstance("SHA-256").digest(asset(name))
            assertEquals(name, expected, digest.joinToString("") { "%02x".format(it) })
        }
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

    private class Sample(
        language: String, seed: Long, stage: Int, private val gridWord: String,
        private val basePoints: Int, private val baseFlowGain: Double,
    ) {
        val engine = if (language == "en") shippedEngine()
            else Engine(asset("ru/lexicon.bin"), asset("ru/certified.bin"), asset("ru/dailies.bin"))
        val lexicon = Lexicon(asset(if (language == "en") "lexicon.bin" else "ru/lexicon.bin"))
        val run = run {
            assertEquals(language, engine.language)
            var current = BloomRun.start(engine, seed, 0)
            repeat(stage - 1) { current = clearStage(engine, current) }
            drain(current)
        }

        fun gridGain(): Double {
            val (after, event) = run.submit(engine, gridWord, run.at)
            assertTrue("$gridWord must solve a grid slot without clearing the stage", event.trace is Trace.Grid && !event.cleared)
            assertTrue("$gridWord must not reach the HP cap", after.hp < 1.0)
            return after.hp - run.hp
        }

        fun checkBonus(word: String, trace: Trace = Trace.Bonus, factor: Double = 0.3, answer: Boolean = false) {
            val where = "${engine.language} seed ${run.seed} stage ${run.stage.stage} '$word'"
            assertEquals("$where answer membership", answer, lexicon.has(lexicon.id(word), ANSWER))
            assertEquals("$where comparison word length", gridWord.length, word.length)
            val (after, event) = run.submit(engine, word, run.at)
            assertEquals(where, BloomEvent(trace, basePoints, false), event)
            assertEquals("$where score gain", basePoints, after.score - run.score)
            assertEquals("$where flow gain", baseFlowGain, after.flow - run.flow, EPS)
            assertEquals("$where HP gain relative to $gridWord", factor, (after.hp - run.hp) / gridGain(), EPS)
        }
    }

    private companion object {
        const val EPS = 1e-12

        // Points and flow gains measured on 7e12363.
        val en by lazy { Sample("en", 1, 1, "this", 15, 0.0525) }
        val ru by lazy { Sample("ru", 55, 5, "грант", 30, 0.07) }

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
