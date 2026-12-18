package com.miklushov.wordwisp.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Cell
import com.miklushov.wordwisp.engine.CustomResult
import com.miklushov.wordwisp.engine.ShareCode
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class F187ChaosSwitchTest {
    @Test fun immediateOffOnKeepsBoardsRunsAndScores() = roundTrip(readWhileOff = false)
    @Test fun offOnWithLoadsInBetweenKeepsBoardsRunsAndScores() = roundTrip(readWhileOff = true)

    private fun roundTrip(readWhileOff: Boolean) = f101Window { prefs ->
        val stamp = Stamp(1_796_241_600_000L, 100L, 1)
        val stores = listOf("en", "ru").associateWith { ProgressStore(prefs, it) }
        val store = stores.getValue("en")
        fun setChaos(on: Boolean) = store.saveSettings(store.settings().copy(chaos = on))
        setChaos(true)
        val route = "endless:HARD:0"
        val shape = (0..4).flatMap { listOf(Cell(2, it), Cell(it, 2)) }.toSet()
        val runs = stores.mapValues { (language, saved) ->
            val engine = requireNotNull(activity).assets.readEngine(language)
            val level = runBlocking { saved.endless({ engine }, Tier.HARD, 0) }
            saved.saveProgress(route, GameProgress(level.words.first().cells().toSet()), route, 713)
            val fill = (engine.custom(shape, 1, true) as CustomResult.Filled).level
            val code = ShareCode.encode(shape, 1, language, true)
            saved.rememberLevel("custom:$code", fill)
            saved.finish("custom:$code", null, launchDate, GameProgress(fill.words.flatMap { it.cells() }.toSet()), 900)
            saved.saveEditorFill(fill to code)
            val run = BloomRun.start(engine, 104L, stamp.wall, Tier.HARD, true).copy(score = 315)
                .let { if (language == "en") it else it.copy(score = 425, hp = 0.0, ended = stamp.wall) }
            runBlocking { checkNotNull(saved.saveBloom(BloomSave(run, stamp), run.ended != null, null)) }
            run
        }
        fun savedData() = prefs.all.filterKeys { name ->
            val key = name.removePrefix("ru:")
            key.startsWith("bloom-") || key.substringBefore(':') in
                setOf("level", "progress", "elapsed", "result", "custom-editor", "active-board")
        }
        val before = savedData()
        check(listOf("level:$route", "progress:$route", "bloom-run", "ru:bloom-run", "ru:bloom-top:hard")
            .all(before::containsKey))
        fun checkState(phase: String) {
            for ((language, saved) in stores) {
                assertEquals("$phase $language Bloom checkpoint", runs.getValue(language),
                    runBlocking { saved.bloom() }?.run)
            }
            val after = savedData()
            assertEquals("$phase changed persisted payloads", emptyList<String>(),
                (before.keys + after.keys).filter { before[it] != after[it] }.sorted())
        }
        setChaos(false)
        if (readWhileOff) checkState("while off")
        setChaos(true)
        checkState("after off/on")
    }

    @Test fun openingChaosWarningUsesPressFeedbackAndCancelLeavesItOff() = f101Window { _ ->
        val settings = mutableStateOf(GameSettings(chaos = false))
        val feedback = mutableListOf<Pair<Beat, Int>>()
        setContent {
            CompositionLocalProvider(LocalFeedback provides { beat, index -> feedback += beat to index }) {
                SettingsScreen(settings.value, "en", rememberPalette(), {}, { settings.value = it }, {}, {})
            }
        }
        f101Tap("setting:language")
        val ordinaryPress = runOnIdle { feedback.toList().also { feedback.clear() } }
        check(ordinaryPress.isNotEmpty()) { "The control press probe did not capture feedback" }
        f101Tap("setting:chaos")
        motionTag("chaos-confirm").assertExists()
        val warningPress = runOnIdle { feedback.toList().also { feedback.clear() } }
        f101Tap("chaos-cancel")
        motionTag("chaos-confirm").assertDoesNotExist()
        motionTag("setting:chaos").assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
        assertEquals("opening confirmation uses the ordinary tile press cue", ordinaryPress, warningPress)
    }
}
