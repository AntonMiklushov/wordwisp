@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
package com.miklushov.wordwisp.ui

import androidx.compose.ui.test.*
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.*
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], instrumentedPackages = ["com.miklushov.wordwisp.ui"], shadows = [F200ClickPlayer::class])
class F39CardsTest {
    private val window = F101Window(390, 844, 1f, "ru")
    private val pair = listOf(Placed("небо", 0, 0, 0), Placed("нёбо", 2, 0, 0))
    private val slots = pair + Placed("лоб", 0, 5, 1)
    private val wheel = "неблоуё"

    @Test fun endlessKeepsPalateDistinctFromSky() = puzzle()
    @Test fun endlessResultKeepsPalateDistinctFromSky() = puzzle(result = true)
    @Test fun bloomKeepsPalateDistinctFromSky() = bloom(false)
    @Test fun bloomResultKeepsPalateDistinctFromSky() = bloom(true)
    @Test fun dailyKeepsFoldedFlaxLinkWithYoEnabled() = puzzle(chip = "ЛЕНУ", daily = true)
    @Test fun lenuDoesNotBorrowFlaxAndAnswersTapThenDead() = puzzle(chip = "ЛЕНУ")
    @Test fun absentBonAnswersTapThenDead() = puzzle(chip = "БОН")
    @Test fun emptyLenAnswersTapThenDead() = puzzle(chip = "ЛЕН")

    private fun puzzle(result: Boolean = false, chip: String? = null, daily: Boolean = false) = f101Window(window) { prefs ->
        val store = ProgressStore(prefs, "ru")
        val key = if (daily) dailyKey(0, Tier.MEDIUM) else first
        val words = if (chip != null) listOf(pair.first(), slots.last()) else slots
        val level = Level(Tier.MEDIUM, if (chip != null) wheel.dropLast(1) else wheel, "небо", words,
            emptyList(), emptyList(), 0.0, 0, 0)
        val json = JSONArray(level.encode())
        if (!daily) json.put(false).put(true)
        prefs.edit().putBoolean("yo", daily).putBoolean("sound", true)
            .putString("ru:level:$key", json.toString()).apply()
        val open = if (result) words else words.dropLast(1)
        val progress = GameProgress(open.flatMap { it.cells() }.toSet(), bonus = listOfNotNull(chip))
        store.saveProgress(key, progress, key, 1000)
        if (result) store.finish(key, null, launchDate, progress, 1000)
        assertEquals("Restore the saved Russian board", level, store.level(key))
        setContent { Session(prefs) }
        await34(if (result) "result" else "game")
        if (chip == null) checkPair(false)
        else {
            assertEquals(Trace.Bonus, (if (daily) ru else yoRu).classify(level, chip, emptySet()))
            f101Tap("bonus words")
            await34("bonus-word")
            F200ClickPlayer.requests.clear()
            motionTag("bonus-word").assertTextEquals(chip).performClick()
            if (daily) card("лену → лен", "Растение, из стеблей которого делают ткань, а из семян масло")
            else {
                card(chip.lowercase(), "Нет определения")
                mainClock.advanceTimeBy(500)
                waitForIdle()
                assertEquals(listOf(Beat.Tap, Beat.Dead), F200ClickPlayer.requests.map { it.first })
            }
        }
    }

    private fun bloom(result: Boolean) = f101Window(window) { prefs ->
        prefs.edit().putBoolean("yo", false).apply()
        val store = ProgressStore(prefs, "ru")
        val base = BloomRun.start(yoRu, 77, 123)
        val names = slots.map { it.word }
        // Previously found bonuses can have unsolved slots on a later stage. Only those slots appear on the result.
        val run = base.copy(stage = base.stage.copy(wheel = wheel, words = slots, used = names, added = names),
            found = names.take(2).toSet(), words = 2, longest = "небо", solved = if (result) emptySet() else setOf(0, 1))
        val saved = if (result) run.advance(300123) else run
        runBlocking { store.saveBloom(BloomSave(saved, Stamp(saved.at, saved.at, 1)), false, null) }
        assertEquals("Restore the saved ё run", saved, runBlocking { store.bloom() }?.run)
        setContent { WithBloom(store, { saved.at }, 1, engines34) }
        await34(if (result) "bloom-result" else "game")
        checkPair(result)
    }

    private fun ComposeUiTest.checkPair(unfound: Boolean) {
        for (slot in pair.reversed()) {
            if (unfound) onNode(hasTestTag("unfound-word") and hasText(slot.word.uppercase()), useUnmergedTree = true)
                .performScrollTo().performClick()
            else motionTag("cell:${slot.r}:1").performTouchInput { click() }
            card(slot.word, if (slot.word == "нёбо")
                "Горизонтальная перегородка, разобщающая полость рта с полостью носа и носовой части глотки"
                else "Пространство над поверхностью Земли или другого астрономического объекта, панорама")
            motionTag("definition").performClick()
            waitUntil(timeoutMillis = 5000) { !motionTagExists("definition") }
        }
    }

    private fun ComposeUiTest.card(heading: String, text: String) {
        await34("definition-text")
        motionTag("definition-word").assertIsDisplayed().assertTextEquals(heading)
        motionTag("definition-text").assertIsDisplayed().assertTextEquals(text)
    }
}
