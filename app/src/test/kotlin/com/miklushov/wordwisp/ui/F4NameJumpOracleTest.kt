package com.miklushov.wordwisp.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** Prevents: the new difficulty name is drawn in one place while it fades in and then jumps to another (S6). */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F4NameJumpOracleTest {
    @Test fun heldDragNeverMovesTheNewNameAfterDrawingIt() = f101Window(F101Window(320, 640, 2f, "ru")) { prefs ->
        f101App(prefs)
        val control = motionTag("difficulty")
        control.performScrollTo()
        val names = listOf("Лёгкий", "Средний", "Сложный", "Эксперт")
        val failures = mutableListOf<String>()
        for (from in 0..3) for (to in 0..3) if (from != to) {
            control.performSemanticsAction(SemanticsActions.SetProgress) { it(from.toFloat()) }
            waitForIdle()
            control.performScrollTo()
            // The new name's place inside the control, so that page scrolling does not count.
            fun place() = onAllNodes(hasText(names[to]) and hasAnyAncestor(hasTestTag("difficulty")), useUnmergedTree = true)
                .fetchSemanticsNodes().singleOrNull()?.let { it.positionInRoot - control.fetchSemanticsNode().positionInRoot }
            mainClock.autoAdvance = false
            fun x(stop: Int, width: Int) = 24f + stop * (width - 48f) / 3
            control.performTouchInput { down(Offset(x(from, width), center.y)); moveTo(Offset(x(to, width), center.y)) }
            val seen = List(30) { mainClock.advanceTimeByFrame(); place() }.filterNotNull().distinct()
            mainClock.autoAdvance = true
            control.performTouchInput { up() }
            waitForIdle()
            if (seen.size != 1) failures += "${names[from]} -> ${names[to]}: $seen"
        }
        assertTrue(failures.joinToString("\n", "The new name moved while shown:\n"), failures.isEmpty())
    }
}
