package com.miklushov.wordwisp.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class F27Test {
    private fun russian() = Engine(asset("ru/lexicon.bin"), asset("ru/certified.bin"))

    @Test fun freshBloomEndsAt150SecondsWithRealisticPollingJitter() {
        val engine = shippedEngine()
        val start = BloomRun.start(engine, 0, 0)
        var run = start
        for (now in 126L until 150_000L step 126) run = run.advance(now)
        run = run.advance(150_000)
        val word = run.stage.words.first().word
        val (after, event) = run.submit(engine, word, 150_000)
        assertEquals("Expected end at 150s after 1ms polling jitter; HP ${run.hp}, boundary trace ${event.trace}, post-trace HP ${after.hp}",
            Triple(150_000L, 0.0, Trace.None), Triple(run.ended, after.hp, event.trace))
    }

    @Test fun legacyRussianSaveCanClearItsCurrentStage() {
        val engine = russian()
        val words = listOf(Placed("скот", 0, 0, 0), Placed("сток", -2, 2, 1), Placed("тоска", -2, 0, 0),
            Placed("сан", -3, 4, 1), Placed("сито", 0, 0, 1), Placed("сотник", 3, -1, 0))
        val used = words.map { it.word }
        // A board saved by v1: Russian Bloom seed 0, stage 4, after tracing сито.
        val stage = BloomStage(4, BloomKind.GROW, "аикност", words, used.takeLast(2), emptyList(),
            listOf("кост", "акост", "акност", "аикност"), used, 1035, 1)
        val run = BloomRun(0L, stage, 0L, .5, 0.0, 0L, 300, used.dropLast(1).toSet(),
            (0..4).toSet(), 5, "тоска", 0.0, null)
        val (next, event) = run.submit(engine, "сотник", 1_000)
        assertTrue("The last word on the saved board must clear it", event.cleared)
        assertEquals(5, next.stage.stage)
        assertTrue("A dictionary update must preserve already used words", next.stage.used.containsAll(used))
    }

    @Test fun firstRussianBoardsAvoidObscureMandatorySenses() {
        val engine = russian()
        val placements = buildList {
            for (tier in Tier.entries) for (i in 0..9) add("Endless $tier ${i + 1}" to engine.endless(tier, i))
            for (tier in Tier.entries) for (i in 0..13) add("Daily $tier ${i + 1}" to engine.daily(tier, i))
        }
        val excluded = setOf("валек", "стрит", "барк")
        val matches = placements.flatMap { (name, level) ->
            level.words.filter { it.word in excluded }.map { "$name: ${it.word}" }
        }
        assertTrue("Required grid words with specialist senses: $matches", matches.isEmpty())
    }
}
