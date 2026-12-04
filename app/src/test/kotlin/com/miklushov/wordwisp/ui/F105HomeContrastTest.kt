package com.miklushov.wordwisp.ui

import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F105HomeContrastTest {
    @Test fun lightEndlessLevelNumberMeetsNormalTextContrast() = f101Window { prefs ->
        check(prefs.edit().putString("theme", "light").commit())
        f101App(prefs)
        val pixels = onNodeWithText("level 1", useUnmergedTree = true)
            .assertIsDisplayed().captureToImage().toPixelMap()
        var darkest = 1f
        var lightest = 0f
        for (y in 0 until pixels.height) for (x in 0 until pixels.width) {
            val luminance = pixels[x, y].luminance()
            darkest = minOf(darkest, luminance)
            lightest = maxOf(lightest, luminance)
        }
        val ratio = (lightest + .05f) / (darkest + .05f)
        assertTrue("Endless level number has at most $ratio:1 against its tile (requires 4.5:1)",
            ratio >= 4.5f)
    }
}
