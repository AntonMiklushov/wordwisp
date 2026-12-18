package com.miklushov.wordwisp.ui

import android.content.SharedPreferences
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.ShareCode
import com.miklushov.wordwisp.engine.Tier
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], instrumentedPackages = ["com.miklushov.wordwisp.ui"], shadows = [F200ClickPlayer::class])
class F201DismissalOracleTest {
    private val stone = Placed("stone", 0, 0, 0)
    private val note = Placed("note", 0, 3, 1)
    private val level = Level(Tier.MEDIUM, "stone", "stone", listOf(stone, note),
        emptyList(), emptyList(), 0.0, 0, 0)
    private val empty = Offset(8f, 8f)

    @Test fun menuReleaseBeforeOtherFingerGivesOneClick() = board {
        tap("cell:0:0")
        val menu = point("game-menu")
        expectOneClick(empty, menu, Beat.Tap) {
            down(0, menu)
            down(1, empty)
            up(0)
            up(1)
        }
        waitUntil("game menu opens", 5_000) { motionTagExists("menu-restart") }
    }

    @Test fun emptySpaceWithSecondFingerOnDisabledSubmitStillGivesBack() = board(tapMode = true) {
        tap("cell:0:0")
        motionTag("submit").assertIsNotEnabled()
        val submit = point("submit")
        expectOneClick(empty, submit) {
            down(0, empty)
            down(1, submit)
            up(0)
            up(1)
        }
    }

    @Test fun emptySpaceWithSecondFingerOnUsedWheelLetterStillGivesBack() = board(tapMode = true) {
        tap("letter:0")
        tap("letter:1")
        motionTag("letter:0").assertIsSelected()
        motionTag("letter:1").assertIsSelected()
        tap("cell:0:0")
        val used = point("letter:0")
        expectOneClick(empty, used) {
            down(0, empty)
            down(1, used)
            up(0)
            up(1)
        }
    }

    @Test fun disabledSubmitDismissalGivesBack() = board(tapMode = true) {
        tap("cell:0:0")
        motionTag("submit").assertIsNotEnabled()
        val submit = point("submit")
        expectOneClick(submit) { click(submit) }
    }

    @Test fun usedWheelLetterDismissalGivesBack() = board(tapMode = true) {
        tap("letter:0")
        tap("letter:1")
        motionTag("letter:0").assertIsSelected()
        motionTag("letter:1").assertIsSelected()
        tap("cell:0:0")
        val used = point("letter:0")
        expectOneClick(used) { click(used) }
    }

    @Test fun emptyPlayAreaDismissalGivesBackOnCustomGrid() = board(custom = true) {
        tap("cell:0:0")
        val gap = motionTag("wheel").fetchSemanticsNode().boundsInRoot.topLeft + Offset(8f, 8f)
        expectOneClick(gap) { click(gap) }
    }

    @Test fun emptyPlayAreaDismissalGivesBackAfterBonusChip() = board {
        tap("bonus words")
        tap("bonus-word")
        val gap = motionTag("wheel").fetchSemanticsNode().boundsInRoot.topLeft + Offset(8f, 8f)
        expectOneClick(gap) { click(gap) }
    }

    @Test fun hintPickOnRevealedCellDismissesBonusDefinitionWithBack() = board(hintedCell = true) {
        openBonusDefinitionWhilePicking()
        val revealed = point("cell:3:3")
        expectOneClick(revealed) { click(revealed) }
        motionTag("cell:2:3").assertHasClickAction()
    }

    @Test fun hintPickInGridGapDismissesCustomBonusDefinitionWithBack() = board(custom = true) {
        openBonusDefinitionWhilePicking()
        val gap = Offset(point("cell:0:0").x, point("cell:3:3").y)
        expectOneClick(gap) { click(gap) }
        motionTag("cell:2:3").assertHasClickAction()
    }

    private fun ComposeUiTest.openBonusDefinitionWhilePicking() {
        tap("hint")
        tap("bonus words")
        tap("bonus-word")
        motionTag("cell:2:3").assertHasClickAction()
    }

    private fun board(
        tapMode: Boolean = false,
        custom: Boolean = false,
        hintedCell: Boolean = false,
        verify: AndroidComposeUiTest<ComponentActivity>.() -> Unit,
    ) = f101Window { prefs ->
        val route = if (custom) {
            val shape = (stone.cells() + note.cells()).toSet()
            "custom:${ShareCode.encode(shape, 0, "en")}"
        } else "endless:MEDIUM:0"
        val store = ProgressStore(prefs)
        store.rememberLevel(route, level)
        val hinted = if (hintedCell) setOf(note.cells().last()) else emptySet()
        store.saveProgress(route, GameProgress(stone.cells().toSet() + hinted, hinted = hinted,
            bonus = listOf("TONE")), route, 0)
        launch(prefs, tapMode)
        waitUntil("board ready", 10_000) { motionTagExists("wheel") }
        verify()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.launch(prefs: SharedPreferences, tapMode: Boolean) {
        check(prefs.edit().putBoolean("sound", true).putBoolean("tapMode", tapMode).commit())
        val engine = requireNotNull(activity).assets.readEngine("en")
        setContent { App(engine, prefs, { launchDate }, { 1796256000000L }, { 0L }, { null }) }
    }

    private fun ComposeUiTest.tap(tag: String) {
        motionTag(tag).assertIsDisplayed().performTouchInput { click() }
        waitForIdle()
    }

    private fun ComposeUiTest.point(tag: String) =
        motionTag(tag).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center

    private fun ComposeUiTest.expectOneClick(first: Offset, second: Offset = first, beat: Beat = Beat.Close, gesture: TouchInjectionScope.() -> Unit) {
        waitUntil("definition displayed", 5_000) { motionTagExists("definition-text") }
        waitForIdle()
        val card = motionTag("definition").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val points = listOf(first, second)
        assertTrue("Every touch must start outside the definition card: $card vs $points",
            points.none(card::contains))
        F200ClickPlayer.requests.clear()
        onRoot().performTouchInput(gesture)
        waitUntil("definition dismissed", 5_000) { !motionTagExists("definition") }
        mainClock.advanceTimeBy(500)
        waitForIdle()
        assertEquals("Feedback requests for the dismissal", listOf(beat to 0), F200ClickPlayer.requests.toList())
    }
}
