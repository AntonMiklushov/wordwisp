package com.miklushov.wordwisp.ui

import android.app.Activity
import android.content.Context
import android.graphics.Rect
import android.os.Bundle
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.test.core.app.ActivityScenario
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowInfoTrackerDecorator
import androidx.window.layout.WindowLayoutInfo
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.MainActivity
import com.miklushov.wordwisp.PROGRESS_PREFS
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.readEngine
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.ShareCode
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.*
import org.junit.Before
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
@Ignore("pre-existing, recorded in notes")
class F63PreexistingTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)
    private val bloom get() = app.getSharedPreferences("wordwisp-bloom", Context.MODE_PRIVATE)

    @Before fun returningPlayer() {
        check(prefs.edit().putString(LANGUAGE_KEY, "en").putBoolean("tutorial-done", true)
            .putBoolean("sound", false).putBoolean("haptics", false).commit())
    }

    @Test fun coldStartInfersRussianFromRussianOnlyLegacyData() = runEmptyComposeUiTest {
        check(prefs.edit().remove(LANGUAGE_KEY).commit())
        val russian = ProgressStore(prefs, "ru", bloom)
        val board = app.assets.readEngine("ru").daily(1)
        russian.rememberLevel("daily:1", board)
        russian.saveProgress("daily:1", GameProgress(board.reveal.toSet()), "daily:1", 6200)

        ActivityScenario.launch(MainActivity::class.java).use {
            waitUntil("Russian Home or language picker", 5000) {
                exists("home-screen") || exists("language-picker")
            }
            assertEquals("Russian progress identifies a returning Russian player",
                listOf(true, false, "ru"), listOf(exists("home-screen"), exists("language-picker"),
                    prefs.getString(LANGUAGE_KEY, null)))
            assertFalse(prefs.contains("ru:progress:daily:1"))
            assertNotNull(russian.level("daily:1"))
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun landscapeHudFitsBothLanguages() {
        val problems = listOf("en", "ru").flatMap(::landscapeHudProblems)
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    private fun landscapeHudProblems(language: String): List<String> {
        val problems = mutableListOf<String>()
        val engine = app.assets.readEngine(language)
        val board = engine.daily(1)
        val boardStore = ProgressStore(prefs, language, bloom)
        val shape = board.words.flatMap(Placed::cells).toSet()
        val custom = "custom:${ShareCode.encode(shape, seed = 63, language = language)}"
        boardStore.rememberLevel(custom, board)
        boardStore.rememberLevel("endless:MEDIUM:0", board)
        check(prefs.edit().putString(LANGUAGE_KEY, language).commit())
        val routes = listOf("daily:1", "archive:0", "endless:MEDIUM:0", custom, "bloom")
        val qualifiers = RuntimeEnvironment.getQualifiers()
        val fontScale = RuntimeEnvironment.getFontScale()
        try {
            RuntimeEnvironment.setQualifiers("en-rUS-w640dp-h320dp-land-notnight-mdpi")
            for (scale in listOf(1.3f, 2f)) {
                RuntimeEnvironment.setFontScale(scale)
                for (folded in listOf(false, true)) {
                    if (folded) installVerticalHinge()
                    runEmptyComposeUiTest {
                        for (route in routes) {
                            boardStore.openBoard(route)
                            Robolectric.buildActivity(MainActivity::class.java).setup(Bundle()).use { activity ->
                                waitUntilAtLeastOneExists(hasTestTag("wheel"), timeoutMillis = 5000)
                                assertEquals(320, activity.get().window.decorView.height)
                                assertEquals(scale, activity.get().resources.configuration.fontScale, .001f)
                                if (folded) {
                                    val grid = tag("grid").fetchSemanticsNode().boundsInRoot
                                    val wheel = tag("wheel").fetchSemanticsNode().boundsInRoot
                                    assertTrue("The hinge separates the grid and wheel", grid.right <= 320 && wheel.left >= 320)
                                }
                                val menu = onAllNodesWithTag("game-menu", useUnmergedTree = true)
                                    .fetchSemanticsNodes().singleOrNull()?.boundsInRoot
                                val count = SemanticsMatcher("word counter") { node ->
                                    node.config.getOrNull(SemanticsProperties.Text).orEmpty()
                                        .any { it.text.matches(Regex("[0-9]+/[0-9]+")) }
                                }
                                val text = if (route == "bloom") hasTestTag("stage") or hasTestTag("score") else
                                    hasText("Wordwisp") or count or
                                    hasText("Daily", substring = true) or hasText("Кроссворд дня", substring = true) or
                                    hasText("Medium", substring = true) or hasText("Средний", substring = true) or
                                    hasText("Custom grid") or hasText("Своя сетка")
                                val hud = text or hasTestTag("hp")
                                val nodes = onAllNodes(hud and hasAnyAncestor(hasTestTag("game")), useUnmergedTree = true)
                                val found = nodes.fetchSemanticsNodes()
                                val prefix = "$language $route 640×320 @${scale}x, separating hinge=$folded"
                                if (route == "bloom") {
                                    if (found.size != 3) problems += "$prefix missing HP, stage or score"
                                } else if (!found.any(hasText("Wordwisp")::matches) || !found.any(count::matches)) {
                                    problems += "$prefix missing title or word counter"
                                }
                                for ((index, node) in found.withIndex()) {
                                    val bounds = node.boundsInRoot
                                    if (menu?.overlaps(bounds) == true) problems += "$prefix menu overlaps HUD at $bounds"
                                    if (bounds.width <= 0 || bounds.height <= 0 ||
                                        bounds.width + 1 < node.size.width || bounds.height + 1 < node.size.height) {
                                        problems += "$prefix clipped HUD bounds $bounds for ${node.size}"
                                    }
                                    if (node.config.contains(SemanticsActions.GetTextLayoutResult)) {
                                        val layouts = mutableListOf<TextLayoutResult>()
                                        nodes[index].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                                        val layout = layouts.single()
                                        val input = layout.layoutInput
                                        val measurer = TextMeasurer(input.fontFamilyResolver, input.defaultLocaleList,
                                            input.density, input.layoutDirection)
                                        val full = measurer.measure(input.text, input.style, softWrap = false, maxLines = 1).size
                                        if (layout.size.width + 1 < full.width || layout.size.height + 1 < full.height) {
                                            problems += "$prefix '${input.text}' gets ${layout.size}, needs $full"
                                        }
                                    }
                                }
                            }
                        }
                    }
                    WindowInfoTracker.reset()
                }
            }
        } finally {
            WindowInfoTracker.reset()
            RuntimeEnvironment.setQualifiers(qualifiers)
            RuntimeEnvironment.setFontScale(fontScale)
        }
        return problems
    }

    private fun installVerticalHinge() {
        val hinge = object : FoldingFeature {
            override val bounds get() = Rect(320, 0, 320, 320)
            override val isSeparating = true
            override val occlusionType = FoldingFeature.OcclusionType.NONE
            override val orientation = FoldingFeature.Orientation.VERTICAL
            override val state = FoldingFeature.State.FLAT
        }
        val info = flowOf(WindowLayoutInfo(listOf(hinge)))
        WindowInfoTracker.overrideDecorator(object : WindowInfoTrackerDecorator {
            override fun decorate(tracker: WindowInfoTracker): WindowInfoTracker = object : WindowInfoTracker by tracker {
                override fun windowLayoutInfo(activity: Activity) = info
                override fun windowLayoutInfo(context: Context) = info
            }
        })
    }

    private fun ComposeUiTest.tag(value: String) = onNodeWithTag(value, useUnmergedTree = true)
    private fun ComposeUiTest.exists(value: String) =
        onAllNodesWithTag(value, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
}
