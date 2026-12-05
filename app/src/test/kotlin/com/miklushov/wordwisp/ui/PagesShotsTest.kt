package com.miklushov.wordwisp.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PagesShotsTest {
    private data class Window(val width: Int, val height: Int, val scale: Float)

    @Test fun pageStates() {
        val path = System.getProperty("wordwisp.pagesShotsDir")
        assumeNotNull(path)
        val directory = File(requireNotNull(path))
        check(directory.isDirectory || directory.mkdirs()) { "Cannot create $directory" }
        val languages = listOf("en", "ru")
        val engines = languages.associateWith(RuntimeEnvironment.getApplication().assets::readEngine)
        val qualifiers = RuntimeEnvironment.getQualifiers()
        val fontScale = RuntimeEnvironment.getFontScale()
        val date = launchDate.plusDays(6)
        val largeWindows = listOf(320, 360).flatMap { width ->
            listOf(1.5f, 2f).map { scale -> Window(width, 720, scale) }
        }
        try {
            for (window in listOf(Window(411, 844, 1f), Window(360, 720, 1.3f)) + largeWindows) {
                for (theme in listOf("light", "dark")) {
                    val night = if (theme == "dark") "night" else "notnight"
                    RuntimeEnvironment.setQualifiers("en-rUS-w${window.width}dp-h${window.height}dp-port-$night-mdpi")
                    RuntimeEnvironment.setFontScale(window.scale)
                    for (page in listOf("settings", "archive")) runAndroidComposeUiTest<ComponentActivity> {
                        val host = requireNotNull(activity)
                        runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
                        val prefs = languages.associateWith { language ->
                            host.getSharedPreferences("page-shots-$page-$language", Context.MODE_PRIVATE).also {
                                check(it.edit().clear().currentTestInstall().putString(LANGUAGE_KEY, language).commit())
                                val store = ProgressStore(it, language)
                                store.saveSettings(GameSettings(tapMode = false, sound = true, haptics = true, theme = theme))
                                if (page == "archive") {
                                    for (day in listOf(5, 4, 2, 0)) store.markPlayed(day)
                                    for (day in listOf(5, 0)) {
                                        store.finish("daily:$day", null, date, GameProgress(emptySet()), 60_000L)
                                    }
                                }
                                store.openBoard(page)
                            }
                        }
                        val selected = mutableStateOf(languages.first())
                        setContent {
                            key(selected.value) {
                                App(prefs.getValue(selected.value), today = { date }) {
                                    Result.success(engines.getValue(it))
                                }
                            }
                        }
                        runOnIdle {
                            assertEquals(window.scale, host.resources.configuration.fontScale, .001f)
                        }
                        for (language in languages) {
                            runOnIdle { selected.value = language }
                            onNodeWithTag("$page-screen").assertIsDisplayed()
                            if (page == "settings") {
                                onNodeWithTag("setting:sound").assertIsOn()
                                onNodeWithTag("setting:haptics").assertIsOn()
                            }
                            val state = if (page == "settings") "on" else "mixed"
                            val name = "$page-$state-$language-$theme-${window.width}dp-${window.scale}x"
                            shot(directory, name, window)
                            if (window.scale >= 1.5f && verifyTileLabels(page)) {
                                shot(directory, "$name-end", window)
                            }
                        }
                    }
                }
            }
        } finally {
            RuntimeEnvironment.setQualifiers(qualifiers)
            RuntimeEnvironment.setFontScale(fontScale)
        }
    }

    private fun ComposeUiTest.verifyTileLabels(page: String): Boolean {
        val tags = if (page == "settings") {
            listOf("tapMode", "sound", "haptics", "theme", "language", "howto").map { "setting:$it" } +
                listOf("about", "licences")
        } else (6 downTo 1).map { "archive:$it" }
        val last = onAllNodesWithTag(tags.last(), useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()
        val canScroll = last == null || last.boundsInRoot.height < last.size.height - 1
        val grid = if (page == "archive") onNode(
            hasAnyAncestor(hasTestTag("archive-screen")) and SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollBy),
            useUnmergedTree = true,
        ) else null
        for (tag in tags) {
            val tile = onNodeWithTag(tag, useUnmergedTree = true)
            if (grid != null) grid.performScrollToNode(hasTestTag(tag)) else tile.performScrollTo()
            tile.assertIsDisplayed()
            val labels = onAllNodes(hasAnyAncestor(hasTestTag(tag)) and
                SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
            val nodes = labels.fetchSemanticsNodes()
            assertTrue("No labels in $tag", nodes.isNotEmpty())
            for (index in nodes.indices) {
                val label = nodes[index]
                val layouts = mutableListOf<TextLayoutResult>()
                labels[index].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                for (layout in layouts) {
                    val text = layout.layoutInput.text.text
                    assertTrue("$tag clips '$text'", !layout.hasVisualOverflow)
                    assertEquals("$tag cuts off '$text' in the viewport",
                        label.size.height.toFloat(), label.boundsInRoot.height, 1f)
                    for (line in 1 until layout.lineCount) {
                        val start = layout.getLineStart(line)
                        val neighbors = listOfNotNull(text.getOrNull(start - 1), text.getOrNull(start))
                        assertTrue("$tag breaks '$text' inside a word", neighbors.any { it.isWhitespace() || it == '-' })
                    }
                }
            }
        }
        return canScroll
    }

    private fun ComposeUiTest.shot(directory: File, name: String, window: Window) {
        val image = onRoot().captureToImage().asAndroidBitmap()
        assertEquals(window.width, image.width)
        assertEquals(window.height, image.height)
        val shot = File(directory, "$name.png")
        shot.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        println("PNG ${shot.absolutePath}")
    }
}
