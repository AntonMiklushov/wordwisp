package com.miklushov.wordwisp.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.engine.Cell
import com.miklushov.wordwisp.engine.CustomResult
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.ShareCode
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
import com.miklushov.wordwisp.readEngine
import java.time.LocalDate
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
class F25PlayerTest {
    @Test fun grazeCanBendAwayWithoutPickingUpTheLetter() = wheelPaths { start, target, spacing ->
        val (approach, closest) = outerApproach(start, target, spacing)
        val away = Offset(approach.y, -approach.x)
        val exit = closest + (approach * .866f + away * .5f) * (spacing * .25f)
        val before = closest - approach * (spacing * .25f)
        listOf(start, before, closest, exit) to listOf(0)
    }

    @Test fun preciseOuterZoneSampleSelectsBeforeRelease() {
        outerZoneSample(1.2f, listOf(0, 1))
        outerZoneSample(1.45f, listOf(0))
    }

    private fun outerZoneSample(radiusFactor: Float, expected: List<Int>) {
        for (side in listOf(230, 300)) {
            val radius = 25.5f * side / 300f
            wheelPaths(sides = listOf(side)) { start, target, spacing ->
                val (_, closest) = outerApproach(start, target, spacing, clearance = radiusFactor * radius / spacing)
                listOf(start, closest) to expected
            }
        }
    }

    @Test fun aStraightGrazeSkipsTheUnusedLetter() = wheelPaths { start, target, spacing ->
        val (approach, closest) = outerApproach(start, target, spacing)
        listOf(start, closest - approach * (spacing * .25f), closest, closest + approach * (spacing * .25f)) to listOf(0)
    }

    @Test fun bloomSweepOutsideTheTouchZoneSkipsTheLetter() = wheelPaths(sizes = 4..4) { start, target, spacing ->
        val (approach, closest) = outerApproach(start, target, spacing, clearance = .35f)
        listOf(start, closest + approach * (spacing * .25f)) to listOf(0)
    }

    private fun outerApproach(start: Offset, target: Offset, spacing: Float, clearance: Float = .375f): Pair<Offset, Offset> {
        val along = (target - start) / spacing
        val outside = Offset(along.y, -along.x)
        val projection = sqrt(1f - clearance * clearance)
        val approach = along * projection + outside * clearance
        return approach to start + approach * (spacing * projection)
    }

    @Test fun resharedRussianBoardOpensTheSamePuzzle() {
        // This exact board and legacy code were produced on c119fd4 with seed zero.
        val saved = Level(Tier.HARD, "ртпос", "спорт",
            listOf(Placed("пост", 0, 0, 0), Placed("порт", 0, 0, 1)),
            emptyList(), emptyList(), 3.325, 0, 15683)
        val code = saved.shareCode("24VZ24000007M")
        val decoded = ShareCode.decode(code)
        if (!ShareCode.isCurrent(decoded)) return
        val engine = RuntimeEnvironment.getApplication().assets.readEngine(decoded.language)
        val opened = engine.custom(decoded.cells, decoded.seed) as CustomResult.Filled
        assertEquals("Current share code $code must reproduce its saved Russian grid", saved.words, opened.level.words)
    }

    @Test fun aFirstRussianPuzzleHasNoRuleHintAndAcceptsBonusesInAnEnglishApp() = runAndroidComposeUiTest<ComponentActivity> {
        val host = requireNotNull(activity)
        val prefs = host.getSharedPreferences("F25", Context.MODE_PRIVATE)
        check(prefs.edit().clear().currentTestInstall().putString(LANGUAGE_KEY, "en").putBoolean("sound", false)
            .putBoolean("haptics", false).commit())
        val shape = (0..3).flatMap { listOf(Cell(0, it), Cell(it, 0)) }.toSet()
        val seed = 0
        val english = host.assets.readEngine("en")
        val russian = host.assets.readEngine("ru")
        val code = ShareCode.encode(shape, seed, russian.language)
        val expected = (russian.custom(shape, seed) as CustomResult.Filled).level
        fun spellings(left: String, prefix: String = ""): Sequence<String> = sequence {
            if (prefix.length >= 3) yield(prefix)
            for (i in left.indices) yieldAll(spellings(left.removeRange(i, i + 1), prefix + left[i]))
        }
        val bonus = spellings(expected.wheel).first { russian.classify(expected, it, emptySet()) == Trace.Bonus }
        setContent { App(english, prefs, { LocalDate.of(2026, 11, 30) }) }
        onNodeWithTag(f101Route("mode:custom"), useUnmergedTree = true).performClick()
        onNodeWithTag("code-input", useUnmergedTree = true).performTextReplacement(code)
        onNodeWithTag("import", useUnmergedTree = true).performClick()
        waitUntil(timeoutMillis = 10_000) {
            onAllNodes(hasTestTag("wheel"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        val store = ProgressStore(prefs, "en")
        val route = runOnIdle { store.activeRoute() }
        assertEquals("The imported share code reconstructs its Russian board", expected, store.level(checkNotNull(route)))
        val hintWasDisplayed = motionTagExists("rule-hint")
        motionTrace(bonus)
        onNodeWithTag("bonus words", useUnmergedTree = true).performClick()
        onNodeWithText(bonus, ignoreCase = true, useUnmergedTree = true).assertIsDisplayed()
        assertFalse("An imported Russian board must open without a rule hint", hintWasDisplayed)
    }

    private fun wheelPaths(
        sizes: IntRange = 5..8, sides: List<Int> = listOf(230, 300),
        path: (Offset, Offset, Float) -> Pair<List<Offset>, List<Int>>,
    ) {
        val failures = mutableListOf<String>()
        for (side in sides) for (size in sizes) {
            val letters = "KEYBOARD".take(size)
            runAndroidComposeUiTest<ComponentActivity> {
                setContent {
                    CompositionLocalProvider(LocalGameSettings provides GameSettings(false, sound = false, haptics = false)) {
                        PlayArea(letters, side.dp, 350.dp, 48.dp, false, 0, rememberPalette(0), { _, _ -> },
                            Modifier, null, {}) { _, _, reply -> reply(Trace.None) }
                    }
                }
                val wheel = onNodeWithTag("wheel")
                val origin = wheel.fetchSemanticsNode().boundsInRoot.topLeft
                val nodes = letters.indices.map { onNodeWithTag("letter:$it", useUnmergedTree = true) }
                val points = nodes.map { it.fetchSemanticsNode().boundsInRoot.center - origin }
                val (samples, expected) = path(points[0], points[1], (points[1] - points[0]).getDistance())
                wheel.performTouchInput {
                    down(samples.first())
                    for (point in samples.drop(1)) moveTo(point, delayMillis = 24)
                }
                val actual = letters.indices.filter { nodes[it].fetchSemanticsNode().config[SemanticsProperties.Selected] }
                wheel.performTouchInput { up() }
                if (actual != expected) failures += "${side}dp/$size letters expected $expected got $actual"
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
