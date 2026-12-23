package com.miklushov.wordwisp.ui

import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.activity.ComponentActivity
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.round
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.engine.Cell
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F111DefinitionWindowTest {
    private val stone = Placed("stone", 0, 0, 0)
    private val tone = Placed("tone", 0, 1, 1)
    private val net = Placed("net", 0, 3, 1)
    private val level = Level(Tier.MEDIUM, "stone", "stone", listOf(stone, tone, net),
        emptyList(), emptyList(), 0.0, 0, 0)

    @Test
    @Config(sdk = [35], shadows = [F111DefinitionReadShadow::class])
    fun crossingCardStaysClearOfBothWordsDuringRefit() =
        bloomCrossing(F101Window(390, 1_400, 1f, "en"))

    @Test
    @Config(sdk = [35], shadows = [F111DefinitionReadShadow::class])
    fun crossingCardWaitsForTheReadEvenAfterTheCameraRests() =
        bloomCrossing(F101Window(390, 1_400, 1f, "en"), releaseAtRest = true)

    @Test
    @Config(sdk = [35], shadows = [F111DefinitionReadShadow::class])
    fun crossingCardStaysClearOfBothWordsAtRestInSmallLargeTextWindow() =
        bloomCrossing(F101Window(320, 568, 2f, "en"))

    @Test
    @Config(sdk = [35], shadows = [F111DefinitionReadShadow::class])
    fun completedCardKeepsItsLayoutFromItsFirstFrameThroughBloomRefit() =
        f101Window(F101Window(390, 1_400, 1f, "en"), effectContext = F111ReadGate.ReadJob) {
            val crossing = startBloomRefit(mutableStateOf(390))
            val card = motionTag("definition")
            val gate = F111ReadGate()
            F111DefinitionReadShadow.gate = gate
            try {
                cell(stone.cells().first()).performTouchInput { click() }
                awaitHeldRead(gate)
                val shownWhileHeld = card.isDisplayed()
                val atRelease = bounds(crossing).center
                releaseRead(gate)

                val layouts = mutableSetOf<IntRect>()
                val movingWhileOpen = mutableSetOf<Offset>()
                var unfinishedFrame = false
                var shown = false
                repeat(55) {
                    if (card.isDisplayed()) {
                        shown = true
                        unfinishedFrame = unfinishedFrame || !motionTag("definition-text").isDisplayed()
                        val node = card.fetchSemanticsNode()
                        // Ignore the card's centre-scale animation when measuring its layout.
                        val origin = node.boundsInRoot.center - Offset(node.size.width / 2f, node.size.height / 2f)
                        layouts += IntRect(origin.round(), node.size)
                        movingWhileOpen += bounds(crossing).center
                    } else {
                        assertFalse("The card disappeared again after opening", shown)
                    }
                    mainClock.advanceTimeByFrame()
                }
                motionTag("definition-text").assertTextEquals("A stone is a hard, solid piece of earth")
                val atRest = bounds(crossing).center
                mainClock.advanceTimeByFrame()
                assertEquals("The camera has reached its resting layout", atRest, bounds(crossing).center)
                assertTrue("Fixture opens during a real refit: tap $atRelease, shown $movingWhileOpen, rest $atRest",
                    movingWhileOpen.count { it != atRest } >= 2 && atRest in movingWhileOpen)
                assertTrue("W1: card visible during held read=$shownWhileHeld, unfinished visible frame=$unfinishedFrame, laid-out bounds=$layouts",
                    !shownWhileHeld && !unfinishedFrame && layouts.size == 1)
            } finally {
                gate.release.countDown()
                F111DefinitionReadShadow.gate = null
                mainClock.autoAdvance = true
            }
        }

    private fun AndroidComposeUiTest<ComponentActivity>.startBloomRefit(width: State<Int>): SemanticsNodeInteraction {
        val next = level.copy(root = "stonea", wheel = "stonea",
            words = level.words + Placed("east", 3, 1, 1), step = 1)
        val current = mutableStateOf(level)
        val progress = mutableStateOf(GameProgress((stone.cells() + tone.cells()).toSet()))
        setContent {
            Box(Modifier.width(width.value.dp)) {
                PlayGame(current.value, Modifier.fillMaxSize(), progress, hud = {}) { word, _, respond ->
                    assertEquals("NET", word.uppercase())
                    respond(Trace.Grid(2))
                }
            }
        }
        val crossing = cell(tone.cells().first()).assertHasClickAction()
        val initial = bounds(crossing).center
        mainClock.autoAdvance = false
        motionTrace("net")
        assertTrue(progress.value.revealed.containsAll(net.cells()))
        runOnUiThread { current.value = next }
        mainClock.advanceTimeUntil(1_500) { (bounds(crossing).center - initial).getDistance() > 3f }
        return crossing
    }

    private fun bloomCrossing(window: F101Window, releaseAtRest: Boolean = false) =
        f101Window(window, effectContext = F111ReadGate.ReadJob) {
            val retained = (stone.cells() + tone.cells()).toSet()
            val width = mutableStateOf(window.width)
            val card = motionTag("definition")
            val rendered = mutableListOf<Triple<Rect, List<Rect>, Rect>>()
            val crossing = startBloomRefit(width)
            val gate = F111ReadGate()
            F111DefinitionReadShadow.gate = gate
            try {
                crossing.performTouchInput { click() }
                awaitHeldRead(gate)
                val moving = bounds(crossing)
                card.assertDoesNotExist()
                if (releaseAtRest) {
                    repeat(49) {
                        mainClock.advanceTimeByFrame()
                        card.assertDoesNotExist()
                    }
                    val resting = bounds(crossing)
                    assertNotEquals("The camera moved while the read was held", moving, resting)
                    mainClock.advanceTimeByFrame()
                    assertEquals("Release at rest", resting, bounds(crossing))
                }
                releaseRead(gate)
                repeat(49) {
                    mainClock.advanceTimeByFrame()
                    if (card.isDisplayed()) {
                        rendered += Triple(bounds(card), retained.map { bounds(cell(it)) }, bounds(motionTag("wheel")))
                    } else {
                        assertTrue("The card disappeared after opening", rendered.isEmpty())
                    }
                }
            } finally {
                gate.release.countDown()
                F111DefinitionReadShadow.gate = null
                mainClock.autoAdvance = true
            }
            waitForDefinition("stone")
            onNode(hasTestTag("definition-word") and hasText("tone"), useUnmergedTree = true).assertExists()
            val rest = retained.map { bounds(cell(it)) }
            val wheel = bounds(motionTag("wheel"))
            val settled = bounds(card)
            assertTrue("At rest card $settled overlaps word cells $rest or wheel $wheel", (rest + wheel).none(settled::overlaps))
            val room = bounds(onRoot())
            assertTrue("Card $settled must fit in $room", settled.left >= room.left && settled.right <= room.right &&
                settled.top >= room.top && settled.bottom <= room.bottom)
            if (window.font == 1f && !releaseAtRest) {
                val pathTop = (rendered.flatMap { it.second } + rest).minOf { it.top }
                assertTrue("Fixture needs usable space above the whole path", pathTop - room.top >= 150f)
                assertTrue("Fixture needs multiple moving frames with the card open", rendered.map { it.second }.distinct().size > 2)
                for ((shown, cells, ring) in rendered) {
                    assertTrue("Card $shown overlaps moving cells $cells or wheel $ring", (cells + ring).none(shown::overlaps))
                }
            }
            crossing.performTouchInput { click() }
            card.assertDoesNotExist()
            crossing.performTouchInput { click() }
            waitForDefinition("stone")
            val other = (net.cells().drop(1) + net.cells().first()).map { cell(it) }
                .first { !bounds(card).contains(bounds(it).center) }
            other.performTouchInput { click() }
            waitForDefinition("net")
            onNode(hasTestTag("definition-word") and hasText("tone"), useUnmergedTree = true).assertDoesNotExist()
            runOnIdle { width.value -= 48 }
            card.assertDoesNotExist()
        }

    @Test fun readableResultGridStaysAvailableAt200PercentText() =
        f101Window(F101Window(390, 844, 2f, "en")) { prefs ->
            val store = ProgressStore(prefs)
            store.rememberLevel("endless:MEDIUM:0", level)
            f101App(prefs)
            f101Tap("mode:endless")
            val before = bounds(cell(stone.cells().first()))
            assertTrue("Fixture letters have room: $before", before.width >= 20 && before.height >= 20)
            solve()
            assertThumbActions()
            val scrollBody = onNode(
                hasAnyAncestor(hasTestTag("result")) and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange),
                useUnmergedTree = true,
            )
            val body = bounds(scrollBody)
            assertTrue("A 132 dp grid has room in the result's scroll body $body",
                body.height >= 132f && body.width >= 6 * 32f)
            val resultCell = cell(stone.cells().first())
            resultCell.assertExists("W5: the readable 5×4 grid is missing from the result body $body at 200% text")
                .assertIsDisplayed().assertTextEquals("S")
            assertEquals("definition", resultCell.fetchSemanticsNode().config[SemanticsActions.OnClick].label)
            resultCell.performClick()
            waitForDefinition("stone")
        }

    @Test fun resultGridPrimaryClickCoexistsWithBonusScrollAndNext() =
        f101Window(F101Window(390, 568, 1f, "en")) { prefs ->
            val route = "endless:MEDIUM:0"
            val store = ProgressStore(prefs)
            store.rememberLevel(route, level, route)
            val bonus = ("ACT CAT ART RAT TAR ATE EAT TEA NET TEN SET SAT SEA SEE SEEN EAST SEAT EATS " +
                "TAN ANT TANS ANTS OAT OATS TEAS TAS EON EONS ONE ONES NOT NOTE NOTES SENT TENS NEST " +
                "SON SONS NOSE NOSES NOSEY NOISY SOON SOOT TOOL TOOLS STOOL STEAL STEALS LEAST LAST SALT").split(" ")
            val solved = level.words.flatMap(Placed::cells).toSet()
            store.finish(route, null, launchDate, GameProgress(solved, bonus = bonus), 1_000)
            val engine = requireNotNull(activity).assets.readEngine("en")
            setContent { App(engine, prefs, { launchDate }) }
            waitUntilAtLeastOneExists(hasTestTag("result"), 5_000, useUnmergedTree = true)
            assertThumbActions()
            val next = motionTag("next")
            val before = bounds(next)
            val resultCell = cell(stone.cells().first()).assertIsDisplayed()
            assertEquals("definition", resultCell.fetchSemanticsNode().config[SemanticsActions.OnClick].label)
            resultCell.performClick()
            waitForDefinition("stone")
            motionTag("definition").performSemanticsAction(SemanticsActions.Dismiss) { assertTrue(it()) }
            motionTag("result-bonus").assertIsDisplayed()
            fun page() = motionTag("page-dots").fetchSemanticsNode().config[SemanticsProperties.StateDescription]
            assertTrue("The bonus words open on their first page", page().startsWith("1/"))
            onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange) and
                !hasTestTag("page-dots"), useUnmergedTree = true).performTouchInput { swipeLeft() }
            waitForIdle()
            assertTrue("The bonus words should page after using a solved cell", page().startsWith("2/"))
            assertEquals("Next stays pinned while the words page", before, bounds(next))
            next.performTouchInput { click() }
            waitUntilAtLeastOneExists(hasTestTag("wheel"), 5_000, useUnmergedTree = true)
        }

    @Suppress("DEPRECATION")
    @Test fun dismissFromFocusedResultCardReturnsAccessibilityFocusToCell() = f101Window { prefs ->
        val host = requireNotNull(activity)
        val service = shadowOf(requireNotNull(host.getSystemService(AccessibilityManager::class.java)))
        service.setEnabled(true)
        service.setTouchExplorationEnabled(true)
        ProgressStore(prefs).rememberLevel("endless:MEDIUM:0", level)
        f101App(prefs)
        f101Tap("mode:endless")
        solve()
        assertThumbActions()
        val resultCell = cell(stone.cells().first()).assertIsDisplayed().fetchSemanticsNode()
        assertEquals("definition", resultCell.config[SemanticsActions.OnClick].label)
        val provider = runOnUiThread { checkNotNull((resultCell.root as ViewRootForTest).view.accessibilityNodeProvider) }
        runOnUiThread {
            assertTrue(provider.performAction(resultCell.id, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null))
            assertTrue(provider.performAction(resultCell.id, AccessibilityNodeInfo.ACTION_CLICK, null))
        }
        waitForDefinition("stone")
        val card = motionTag("definition")
        val opened = card.fetchSemanticsNode()
        runOnUiThread {
            assertTrue("TalkBack must be able to move focus into the card",
                provider.performAction(opened.id, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null))
            assertTrue(provider.createAccessibilityNodeInfo(opened.id)?.isAccessibilityFocused == true)
        }
        card.performSemanticsAction(SemanticsActions.Dismiss) { assertTrue(it()) }
        card.assertDoesNotExist()
        assertTrue("W7: accessibility focus should return from the dismissed card to the result cell",
            runOnUiThread { provider.createAccessibilityNodeInfo(resultCell.id)?.isAccessibilityFocused == true })
    }

    private fun ComposeUiTest.solve() {
        level.words.forEach { motionTrace(it.word); waitForIdle() }
        waitUntilAtLeastOneExists(hasTestTag("result"), 5_000, useUnmergedTree = true)
    }

    private fun ComposeUiTest.assertThumbActions() {
        val page = bounds(motionTag("result"))
        for (tag in listOf("home", "next")) {
            val button = bounds(motionTag(tag).assertIsDisplayed().assertHasClickAction())
            assertTrue("$tag is in the result thumb zone: $button in $page", button.center.y > page.bottom - page.height / 3)
        }
    }

    private fun ComposeUiTest.cell(at: Cell) = motionTag("cell:${at.r}:${at.c}")
    private fun bounds(node: SemanticsNodeInteraction): Rect = node.fetchSemanticsNode().boundsInRoot
}
