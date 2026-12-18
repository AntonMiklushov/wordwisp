@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
package com.miklushov.wordwisp.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.Tier
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class YoSwitchTest {
    @Test fun russianSwitchAndLanguageTileCannotToggleEachOther() =
        f101Window(F101Window(320, 640, 2f, "ru")) { prefs ->
            val store = ProgressStore(prefs, "ru")
            store.saveYo(true)
            setContent { Session(prefs) }
            f101Tap("settings")
            val tile = motionTag("setting:language").performScrollTo()
            val yo = motionTag("setting:yo").assertIsDisplayed()
            yo.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
                .assertContentDescriptionEquals("Буква Ё").assertIsOn()
            val node = yo.fetchSemanticsNode()
            val touch = node.touchBoundsInRoot
            val minimum = with(density) { 48.dp.toPx() }
            assertTrue("Ё touch bounds $touch", touch.width >= minimum && touch.height >= minimum)
            val bounds = node.boundsInRoot
            assertEquals(bounds, bounds.intersect(tile.fetchSemanticsNode().boundsInRoot))

            yo.performTouchInput { click() }
            waitForIdle()
            assertEquals("ru", prefs.gameLanguage())
            assertEquals(false, store.yo())
            yo.assertIsOff()

            tile.performTouchInput { click(Offset(width / 4f, center.y)) }
            waitForIdle()
            assertEquals("en", prefs.gameLanguage())
            assertEquals(false, store.yo())
            yo.assertDoesNotExist()
        }

    @Test fun switchingYoChangesOnlyNewEndlessBoards() = f101Window(F101Window(360, 780, 1f, "ru")) { prefs ->
        val mounted = Mounted()
        setContent { mounted.watch(); Session(prefs) }
        f101OpenEndless(Tier.MEDIUM)
        await34("game-menu")
        f101Tap("game-menu")
        f101Tap("menu-home")
        val key = "ru:level:$first"
        val started = requireNotNull(prefs.getString(key, null))

        f101Tap("settings")
        motionTag("setting:yo").assertIsOff().performTouchInput { click() }
        motionTag("setting:yo").assertIsOn()
        assertEquals(started, prefs.getString(key, null))
        f101Tap("home")
        f101OpenEndless(Tier.HARD)
        await34("game-menu")
        runOnIdle { assertEquals(yoRu.endless(Tier.HARD, 0, 1L), mounted.level()) }
        assertEquals(started, prefs.getString(key, null))
    }
}
