package com.miklushov.wordwisp.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Stats counter of words the player found. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WordCounterTest {
    private val wall = 1_800_000_000_000L

    private fun withStore(test: AndroidComposeUiTest<ComponentActivity>.(ProgressStore, Engine, show: () -> Unit) -> Unit) =
        runAndroidComposeUiTest<ComponentActivity> {
            val host = requireNotNull(activity)
            val prefs = host.getSharedPreferences("words", Context.MODE_PRIVATE)
            check(prefs.edit().clear().currentTestInstall().putString(LANGUAGE_KEY, "en").putBoolean("tutorial-done", true)
                .putLong(ENDLESS_SALT_KEY, 7).commit())
            val engine = host.assets.readEngine("en")
            test(ProgressStore(prefs), engine) { setContent { App(engine, prefs, { dailyDate(3) }, { wall }, { 0L }, { null }) } }
        }

    private fun bonuses(engine: Engine, level: Level) = level.wheel.lowercase().let { wheel ->
        wheel.flatMap { a -> wheel.flatMap { b -> wheel.map { c -> "$a$b$c" } } }.distinct().filter { word ->
            word.all { letter -> word.count { it == letter } <= wheel.count { it == letter } } &&
                engine.classify(level, word, emptySet()) == Trace.Bonus
        }
    }

    @Test fun startsFromTheSolvedDailiesAndOutlivesTheSession() = withStore { store, engine, _ ->
        val key = dailyKey(1, Tier.MEDIUM)
        val level = runBlocking { store.daily(engine, Tier.MEDIUM, 1, key) }
        store.finish(key, 1, dailyDate(1), GameProgress(emptySet(), bonus = listOf("ONE", "TWO")), 9_000)
        assertEquals(level.words.size + 2, store.words())
        store.countWord()
        assertEquals("The first counted word keeps the start", level.words.size + 3, store.words())
        val prefs = requireNotNull(activity).getSharedPreferences("words", Context.MODE_PRIVATE)
        ProgressStore.closeSession(prefs, prefs, "en") { Stamp(wall, 0, null) }
        assertEquals("A cold start keeps the count", level.words.size + 3, store.words())
        assertEquals("Russian counts its own words", 0, ProgressStore(prefs, "ru").words())
    }

    @Test fun countsGridAndBonusWordsOnce() = withStore { store, engine, show ->
        val level = runBlocking { store.endless({ engine }, Tier.EASY, 0) }
        store.openBoard("endless:EASY:0")
        show()
        await("wheel")
        val bonus = bonuses(engine, level).first()
        val first = level.words.first().word
        motionTrace(bonus); waitForIdle()
        motionTrace(bonus); waitForIdle()
        motionTrace(first); waitForIdle()
        motionTrace(first); waitForIdle()
        assertEquals("One bonus word and one grid word, each traced twice", 2, store.words())
    }

    @Test fun statsShowTheCount() = withStore { store, _, show ->
        repeat(12) { store.countWord() }
        store.openBoard("stats")
        show()
        await("stats-words")
        mainClock.advanceTimeBy(1_000)
        for (text in listOf("Words found", "12"))
            onNode(hasText(text) and hasAnyAncestor(hasTestTag("stats-words")), useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun bloomCountsAWordOnceWhenItsSlotComesLater() = withStore { store, engine, show ->
        val start = BloomRun.start(engine, 5, wall, Tier.EASY)
        val (early, fresh) = start.stage.words.map { it.word }
        store.openBoard("bloom")
        runBlocking { store.saveBloom(BloomSave(start.copy(found = setOf(early)), Stamp(wall, 0, null)), false, null) }
        show()
        await("wheel")
        motionTrace(early)
        waitUntil("the slot is solved", 10_000) { runBlocking { store.bloom() }!!.run.solved.isNotEmpty() }
        assertEquals("A word counted as bonus before", 0, store.words())
        motionTrace(fresh)
        waitUntil("the new word is counted", 10_000) { store.words() == 1 }
    }
}
