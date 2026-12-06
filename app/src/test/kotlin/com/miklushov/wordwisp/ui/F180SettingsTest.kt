package com.miklushov.wordwisp.ui

import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F180SettingsTest {
    @Test fun darkSettingsTitleHasVisibleContrastInTheFullApp() = f101Window(F101Window(390, 844, 1f, "en")) { prefs ->
        check(prefs.edit().putString("theme", "dark").putBoolean("tutorial-done", true).commit())
        val engine = requireNotNull(activity).assets.readEngine("en")
        setContent { App(engine, prefs, { launchDate }) }
        waitUntil("Home", 10_000) { motionTagExists("home-screen") }
        f101Tap("settings")
        val title = onNode(hasText("Settings") and hasAnyAncestor(hasTestTag("settings-screen")), useUnmergedTree = true)
        val pixels = title.captureToImage().toPixelMap()
        val background = pixels[0, 0].luminance()
        val foreground = (0 until pixels.height).maxOf { y -> (0 until pixels.width).maxOf { x -> pixels[x, y].luminance() } }
        val contrast = (foreground + .05f) / (background + .05f)
        println("F180 full App dark title contrast = $contrast")
        assertTrue("Dark Settings title contrast is $contrast", contrast >= 4.5f)
    }

    @Test fun russianBottomTilesKeepWordsIntactAt320DpAnd200Percent() = f101Window(F101Window(320, 720, 2f, "ru")) { prefs ->
        check(prefs.edit().putBoolean("tutorial-done", true).commit())
        val engine = requireNotNull(activity).assets.readEngine("ru")
        setContent { App(engine, prefs, { launchDate }) }
        waitUntil("Home", 10_000) { motionTagExists("home-screen") }
        f101Tap("settings")
        val labels = mapOf("setting:howto" to "Как играть", "about" to "Об игре", "licences" to "Лицензии")
        val linesByLabel = labels.mapValues { (tag, text) ->
            motionTag(tag).performScrollTo()
            val layouts = mutableListOf<TextLayoutResult>()
            onNode(hasText(text) and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            check(layout.layoutInput.density.fontScale == 2f)
            (0 until layout.lineCount).map { i ->
                text.substring(layout.getLineStart(i), layout.getLineEnd(i, visibleEnd = true))
            }
        }
        for ((tag, lines) in linesByLabel) {
            assertTrue("$tag wraps within a word; bottom labels are $linesByLabel",
                lines.joinToString(" ") == labels.getValue(tag))
        }
    }
}
