package com.miklushov.wordwisp.ui

import android.content.Context
import android.graphics.Insets
import android.view.WindowInsets
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.WindowInsets as ComposeInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeVisibilityOracleTest {
    @Test
    @Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
    fun english390x844() = checkHome("en", 390, 844)

    @Test
    @Config(qualifiers = "ru-rRU-w390dp-h844dp-port-notnight-mdpi")
    fun russian390x844() = checkHome("ru", 390, 844)

    @Test
    @Config(qualifiers = "en-rUS-w360dp-h640dp-port-notnight-mdpi")
    fun english360x640() = checkHome("en", 360, 640)

    @Test
    @Config(qualifiers = "ru-rRU-w360dp-h640dp-port-notnight-mdpi")
    fun russian360x640() = checkHome("ru", 360, 640)

    private fun checkHome(language: String, width: Int, height: Int) = runAndroidComposeUiTest<ComponentActivity> {
        val host = requireNotNull(activity)
        runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
        val prefs = host.getSharedPreferences("home-visibility", Context.MODE_PRIVATE)
        check(prefs.edit().putBoolean("yo", false).putString("game-language", language).commit())
        val engine = host.assets.readEngine(language)
        val systemBar = 24
        var navInset = 0
        setContent {
            val view = LocalView.current
            val bottom = ComposeInsets.navigationBars.getBottom(LocalDensity.current)
            SideEffect {
                navInset = bottom
                if (bottom != systemBar) view.dispatchApplyWindowInsets(WindowInsets.Builder()
                    .setInsets(WindowInsets.Type.statusBars(), Insets.of(0, systemBar, 0, 0))
                    .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, systemBar))
                    .setVisible(WindowInsets.Type.systemBars(), true).build())
            }
            App(engine, prefs, today = { launchDate.plusDays(149) })
        }
        waitUntilAtLeastOneExists(hasTestTag("stats"), useUnmergedTree = true)
        mainClock.advanceTimeBy(1_000)
        runOnIdle {
            assertEquals(width, host.window.decorView.width)
            assertEquals(height, host.window.decorView.height)
            assertEquals(systemBar, navInset)
        }

        val actions = hasClickAction() and hasAnyAncestor(hasTestTag("home-screen"))
        val targets = onAllNodes(actions, useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue("Home has playable actions", targets.isNotEmpty())
        val problems = mutableListOf<String>()
        fun fullyVisible(node: SemanticsNode): Boolean {
            val pos = node.positionInWindow
            val bounds = node.boundsInWindow
            return pos.x >= 0 && pos.y >= systemBar && pos.x + node.size.width <= width &&
                pos.y + node.size.height <= height - systemBar &&
                bounds.width >= node.size.width && bounds.height >= node.size.height
        }
        for (node in targets) {
            val tag = node.config[SemanticsProperties.TestTag]
            if (height == 844 && tag in listOf("archive", "stats", "settings") && !fullyVisible(node)) {
                problems += "$tag is clipped on entry: y=${node.positionInWindow.y} to ${node.positionInWindow.y + node.size.height}, safe bottom=${height - systemBar}"
            }
        }
        for (node in targets) {
            val tag = node.config[SemanticsProperties.TestTag]
            val target = onNodeWithTag(tag, useUnmergedTree = true)
            if (!fullyVisible(target.fetchSemanticsNode())) target.performScrollTo()
            if (!fullyVisible(target.fetchSemanticsNode())) problems += "$tag is clipped after scrolling"
            val text = hasAnyAncestor(hasTestTag(tag)) and SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)
            val labels = onAllNodes(text, useUnmergedTree = true)
            val nodes = labels.fetchSemanticsNodes()
            assertTrue("$tag has no text label", nodes.isNotEmpty())
            for ((i, label) in nodes.withIndex()) {
                val layouts = mutableListOf<TextLayoutResult>()
                labels[i].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                for (layout in layouts) {
                    if (!fullyVisible(label) || layout.hasVisualOverflow) problems += "$tag clips ${layout.layoutInput.text}"
                }
            }
        }
        assertTrue("$language ${width}x$height\n${problems.joinToString("\n")}", problems.isEmpty())
    }
}
