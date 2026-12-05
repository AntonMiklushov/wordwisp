package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Insets
import android.view.Display
import android.view.View
import android.view.WindowInsets
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.MainActivity
import com.miklushov.wordwisp.PROGRESS_PREFS
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.engine.BloomKind
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Cell
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDisplayManager

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F110DefinitionTest {
    private val level = Level(Tier.MEDIUM, "stone", "stone",
        listOf(Placed("stone", 0, 0, 0), Placed("tone", 0, 1, 1), Placed("net", 0, 3, 1)),
        emptyList(), emptyList(), 0.0, 0, 0)
    private val stone = level.words[0]
    private val tone = level.words[1]
    private val net = level.words[2]

    @Test fun oneLetterMissingAndThenSolvedByHints() = f101Window(F101Window(390, 1200, 1f, "en")) {
        val tone = Placed("tone", -3, 4, 1)
        val level = level.copy(words = listOf(stone, tone, net))
        val progress = mutableStateOf(GameProgress(stone.cells().toSet()))
        setContent {
            PlayGame(level, Modifier.fillMaxSize(), progress) { _, _, _ -> error("Fixture uses hints only") }
        }
        val crossing = node(tone.cells().last())
        val hints = tone.cells().dropLast(1).reversed()
        val hidden = hints.last()
        for (cell in hints.dropLast(1)) {
            f101Tap("hint")
            node(cell).performTouchInput { click() }
        }
        assertEquals(hints.dropLast(1).toSet(), runOnIdle { progress.value.hinted })
        assertEquals(listOf(hidden), tone.cells() - runOnIdle { progress.value.revealed })
        node(hidden).assertTextEquals("").assertHasNoClickAction()
        val before = node(hidden).captureToImage().toPixelMap().buffer.copyOf()
        node(hints.first()).performTouchInput { click() }
        motionTag("definition").assertDoesNotExist()
        crossing.performTouchInput { click() }
        waitForDefinition("stone")
        for (unmerged in listOf(false, true)) {
            val strings = onAllNodes(SemanticsMatcher("any node") { true }, useUnmergedTree = unmerged)
                .fetchSemanticsNodes().flatMap { f101Labels(it) + listOfNotNull(it.config.getOrNull(SemanticsProperties.PaneTitle)) }
            assertTrue("Unfound tone leaked in semantics: $strings", strings.none { Regex("""\btone\b""", RegexOption.IGNORE_CASE).containsMatchIn(it) })
        }
        val blank = screen(node(hidden))
        val card = screen(motionTag("definition"))
        assertFalse("The concealed cell $blank must remain exposed for pixel comparison (card $card)", card.overlaps(blank))
        assertArrayEquals(before, node(hidden).captureToImage().toPixelMap().buffer)
        motionTag("hint").performTouchInput { click() }
        node(hidden).performTouchInput { click() }
        assertEquals(hints.toSet(), runOnIdle { progress.value.hinted })
        assertTrue(runOnIdle { progress.value.revealed.containsAll(tone.cells()) && !progress.value.revealed.containsAll(net.cells()) })
        motionTag("definition").assertDoesNotExist()
        node(hidden).performTouchInput { click() }
        waitForDefinition("tone")
    }

    @Test fun traceRetainsAllLettersWithCardOpenAndDuringExit() = f101Window {
        val progress = mutableStateOf(GameProgress(stone.cells().toSet()))
        val submitted = mutableListOf<String>()
        setContent {
            PlayGame(level, Modifier.fillMaxSize(), progress) { word, _, respond ->
                submitted += word
                respond(Trace.None)
            }
        }
        repeat(2) { closing ->
            node(stone.cells().first()).performTouchInput { click() }
            waitForDefinition("stone")
            mainClock.autoAdvance = false
            try {
                if (closing == 1) {
                    motionTag("definition").performTouchInput { click() }
                    mainClock.advanceTimeByFrame()
                    motionTag("definition").assertExists("Fixture must still be in its exit animation")
                }
                motionTrace("net")
            } finally {
                mainClock.autoAdvance = true
            }
            waitForIdle()
            motionTag("definition").assertDoesNotExist()
        }
        assertEquals(listOf("NET", "NET"), runOnIdle { submitted.map(String::uppercase) })
    }

    @Test fun resultCellOffersDefinitionAsClickLabel() = f101Window { prefs ->
        val store = ProgressStore(prefs)
        store.rememberLevel("endless:MEDIUM:0", level)
        f101App(prefs)
        f101Tap("mode:endless")
        await("wheel")
        level.words.forEach { motionTrace(it.word); waitForIdle() }
        await("result")
        val cell = node(stone.cells().first()).assertIsDisplayed().assertTextEquals("S")
        cell.performTouchInput { click() }
        waitForDefinition("stone")
        motionTag("definition").performClick()
        val actions = cell.fetchSemanticsNode().config
        assertEquals("A readable solved result cell's primary click must announce definition",
            "definition", actions.getOrNull(SemanticsActions.OnClick)?.label)
    }

    @Test fun smallCellUsesTheAvailable48DpTouchTarget() = f101Window {
        val progress = mutableStateOf(GameProgress(stone.cells().toSet()))
        setContent { PlayGame(level, Modifier.fillMaxSize(), progress) { _, _, respond -> respond(Trace.None) } }
        val end = node(stone.cells().first()).assertHasClickAction()
        val target = end.fetchSemanticsNode().touchBoundsInRoot
        val drawn = screen(end)
        val room = screen(onRoot())
        assertTrue("Fixture needs available space at the outside edge: drawn=$drawn, room=$room",
            drawn.width < 48f && room.left <= drawn.center.x - 24f)
        end.performTouchInput { click() }
        waitForDefinition("stone")
        motionTag("definition").performClick()
        val offCell = Offset(drawn.center.x - 23f, drawn.center.y)
        assertFalse(drawn.contains(offCell))
        onRoot().performTouchInput { click(offCell - room.topLeft) }
        assertTrue("Small solved cell should respond within its 48dp target: touch=$offCell actual=$target",
            motionTagExists("definition"))
    }

    @Test fun cardAt200PercentFitsRealTaskAfterSystemBarsAndCanClose() =
        f101Window(F101Window(224, 250, 2f, "en")) {
            val host = requireNotNull(activity)
            val progress = mutableStateOf(GameProgress((stone.cells() + tone.cells()).toSet()))
            lateinit var view: View
            runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
            setContent {
                val current = LocalView.current
                SideEffect { view = current }
                Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                    PlayGame(level, Modifier.fillMaxSize().testTag("game"), progress, onHome = {}) { _, _, respond -> respond(Trace.None) }
                }
            }
            await("game")
            runOnUiThread {
                view.dispatchApplyWindowInsets(WindowInsets.Builder()
                    .setInsets(WindowInsets.Type.statusBars(), Insets.of(0, 24, 0, 0))
                    .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, 24))
                    .setVisible(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars(), true).build())
            }
            val safe = screen(motionTag("game"))
            assertEquals(Rect(0f, 24f, 224f, 226f), safe)
            assertEquals(2f, density.fontScale, .001f)
            val cross = node(tone.cells().first()).assertIsDisplayed().assertHasClickAction()
            val words = (stone.cells() + tone.cells()).distinct().map { screen(node(it)) }
            val wheel = screen(motionTag("wheel").assertIsDisplayed())
            cross.performTouchInput { click() }
            waitForDefinition("stone")
            onNodeWithText("tone", useUnmergedTree = true).assertExists("Fixture opens both solved words")
            val card = motionTag("definition")
            val bounds = screen(card)
            val heading = onNodeWithText("stone", useUnmergedTree = true)
            val visibleHeading = heading.isDisplayed()
            card.performSemanticsAction(SemanticsActions.Dismiss) { assertTrue(it()) }
            motionTag("definition").assertDoesNotExist()
            assertTrue("Card $bounds must fit inside $safe and clear wheel $wheel and words $words",
                bounds.left >= safe.left && bounds.top >= safe.top && bounds.right <= safe.right &&
                    bounds.bottom <= safe.bottom && !bounds.overlaps(wheel) && words.none(bounds::overlaps))
            assertTrue("The opened card must show a readable heading at 200% (card=$bounds)", visibleHeading)
        }


    @Test
    @Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
    fun rotationAndActivityRecreationDiscardOldGeometryAndAllowReopening() = runEmptyComposeUiTest {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)
        check(prefs.edit().clear().putString(LANGUAGE_KEY, "en")
            .putBoolean("sound", false).putBoolean("haptics", false).commit())
        val store = ProgressStore(prefs)
        val route = "endless:MEDIUM:0"
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            await("mode:endless")
            store.rememberLevel(route, level)
            f101Tap("mode:endless")
            await("wheel")
            motionTrace("stone")
            val cell = node(stone.cells().first()).assertTextEquals("S")
            cell.performTouchInput { click() }
            waitForDefinition("stone")
            val portrait = screen(motionTag("game"))
            assertTrue("Fixture starts in a portrait layout: $portrait", portrait.height > portrait.width)
            runOnUiThread {
                ShadowDisplayManager.changeDisplay(Display.DEFAULT_DISPLAY, "w844dp-h390dp-land-mdpi")
                controller.configurationChange(Configuration(controller.get().resources.configuration).apply {
                    orientation = Configuration.ORIENTATION_LANDSCAPE
                    screenWidthDp = 844
                    screenHeightDp = 390
                })
                controller.get().window.setLayout(844, 390)
                assertEquals(Configuration.ORIENTATION_LANDSCAPE, controller.get().resources.configuration.orientation)
            }
            await("wheel")
            val landscape = screen(motionTag("game"))
            assertTrue("Fixture must give the board real landscape bounds: $landscape", landscape.width > landscape.height)
            assertEquals(stone.cells().toSet(), store.progress(route, level).revealed)
            motionTag("definition").assertDoesNotExist()
            cell.assertTextEquals("S").performTouchInput { click() }
            waitForDefinition("stone")
            val previous = controller.get()
            runOnUiThread { controller.recreate() }
            assertNotSame(previous, controller.get())
            await("wheel")
            assertEquals(stone.cells().toSet(), store.progress(route, level).revealed)
            motionTag("definition").assertDoesNotExist()
            cell.assertTextEquals("S").performTouchInput { click() }
            waitForDefinition("stone")
        }
    }

    @Test
    @Config(sdk = [35], shadows = [F111DefinitionReadShadow::class])
    fun tappingRetainedBloomWordDuringCameraMoveOpensAUsableCard() =
        f101Window(F101Window(390, 1_400, 1f, "en"), effectContext = F111ReadGate.ReadJob) {
            val beforeSolve = GameProgress((stone.cells() + tone.cells()).toSet())
            val afterSolve = beforeSolve.copy(revealed = beforeSolve.revealed + net.cells())
            val next = level.copy(wheel = "stonea", root = "stonea",
                words = level.words + Placed("east", 3, 1, 1), step = 1)
            val current = mutableStateOf(level)
            val progress = mutableStateOf(beforeSolve)
            val restart = mutableStateOf(0)
            val submission = mutableListOf<String>()
            setContent {
                PlayGame(current.value, Modifier.fillMaxSize(), progress, hud = {}, restartKey = restart.value) { word, _, respond ->
                    submission += word
                    respond(Trace.Grid(2))
                }
            }
            val anchor = node(stone.cells().first()).assertTextEquals("S")
            val card = motionTag("definition")
            val wheel = motionTag("wheel")
            fun bounds(node: SemanticsNodeInteraction) = node.fetchSemanticsNode().boundsInRoot
            fun protectedBounds() = stone.cells().map { bounds(node(it)) } + bounds(wheel)
            val initial = protectedBounds()
            val original = initial.first().center

            // Mount the next stage directly to measure the resting geometry without triggering a camera move.
            runOnIdle {
                current.value = next
                progress.value = afterSolve
                restart.value++
            }
            val atRest = protectedBounds()
            anchor.performTouchInput { click() }
            waitForDefinition("stone")
            val cardSize = bounds(card.assertIsDisplayed()).size
            val window = bounds(onRoot())
            val path = initial + atRest
            val freeHeight = maxOf(path.minOf { it.top } - window.top, window.bottom - path.maxOf { it.bottom })
            val margin = with(density) { 16.dp.toPx() }
            assertTrue("Fixture needs a free band along the camera path: card=$cardSize, window=$window, free height=$freeHeight",
                cardSize.width > 0f && cardSize.height > 0f &&
                    cardSize.width + margin <= window.width && cardSize.height + margin <= freeHeight)

            runOnIdle {
                current.value = level
                progress.value = beforeSolve
                restart.value++
            }
            assertEquals("Fixture reset to the original geometry", initial, protectedBounds())
            card.assertDoesNotExist()
            val gate = F111ReadGate()
            F111DefinitionReadShadow.gate = gate
            mainClock.autoAdvance = false
            try {
                motionTrace("net")
                assertEquals(listOf("NET"), submission.map(String::uppercase))
                assertTrue(progress.value.revealed.containsAll(net.cells()))
                runOnUiThread { current.value = next }
                val shifts = mutableSetOf<Offset>()
                repeat(50) {
                    if (shifts.size < 2) {
                        mainClock.advanceTimeByFrame()
                        val at = bounds(anchor).center
                        if ((at - original).getDistance() >= 2f && at != atRest.first().center) shifts += at
                    }
                }
                assertEquals("Fixture must sample two distinct moving positions of the retained cell", 2, shifts.size)
                anchor.assertTextEquals("S").assertHasClickAction().performTouchInput { click() }
                awaitHeldRead(gate)
                card.assertDoesNotExist()
                assertNotEquals("Release the read while the camera is still moving", atRest, protectedBounds())
                releaseRead(gate)
                val visibleMovingPositions = mutableSetOf<Offset>()
                var shown = false
                repeat(81) { frame ->
                    if (frame > 0) mainClock.advanceTimeByFrame()
                    val protected = protectedBounds()
                    if (protected != atRest) {
                        if (card.isDisplayed()) {
                            shown = true
                            visibleMovingPositions += protected.first().center
                            val cardBounds = bounds(card)
                            val overlap = protected.firstOrNull(cardBounds::overlaps)
                            assertNull("W1 during move: frame $frame card $cardBounds overlaps $overlap", overlap)
                        } else {
                            assertFalse("W1 during move: the card disappeared at frame $frame", shown)
                        }
                    }
                }
                assertEquals("The word and wheel must reach the measured resting bounds", atRest, protectedBounds())
                mainClock.advanceTimeByFrame()
                assertEquals("The measured resting bounds must remain stable", atRest, protectedBounds())
                card.assertExists("W1 at rest: the card tapped during camera movement must still be open")
                val restingCard = bounds(card.assertIsDisplayed())
                assertTrue("W1 at rest: card $restingCard overlaps the word or wheel at $atRest",
                    atRest.none(restingCard::overlaps))
                assertTrue("Fixture must capture real camera movement after the card appears: $visibleMovingPositions",
                    visibleMovingPositions.size >= 2)
            } finally {
                gate.release.countDown()
                F111DefinitionReadShadow.gate = null
                mainClock.autoAdvance = true
            }
            waitForDefinition("stone")
        }

    @Test fun bloomCanOpenBonusAndRetainedWordAfterCameraRefits() = f101Window { prefs ->
        val engine = requireNotNull(activity).assets.readEngine("en")
        val (seed, bonus) = (1L..500L).firstNotNullOf { seed ->
            val stage = engine.bloomStart(seed)
            if (engine.bloomNext(seed, stage).kind != BloomKind.GROW) return@firstNotNullOf null
            val word = listOf("ate", "eat", "tea", "ear", "era", "are", "ten", "net", "tone", "one", "not",
                "rat", "tar", "art", "cat", "act", "dog", "god", "now", "won", "own", "sad", "and", "sand")
                .firstOrNull { BloomRun.start(engine, seed, seed).submit(engine, it, seed).second.trace == Trace.Bonus }
            word?.let { seed to it }
        }
        val first = BloomRun.start(engine, seed, seed)
        setContent { App(engine, prefs, { launchDate }, now = { seed }, monotonic = { seed }, bootCount = { 1 }) }
        f101Tap("mode:bloom")
        await("wheel")
        val store = ProgressStore(prefs)
        fun saved() = runBlocking { store.bloom()?.run }
        fun trace(word: String, expected: BloomRun) {
            motionTrace(word)
            waitUntil("Bloom persists input $word", 5_000) { saved() == expected }
            waitForIdle()
        }
        var run = first.submit(engine, bonus, seed).first
        trace(bonus, run)
        f101Tap("bonus words")
        onNode(hasTestTag("bonus-word") and hasText(bonus.uppercase()), useUnmergedTree = true)
            .assertIsDisplayed().assertHasClickAction().performTouchInput { click() }
        waitForDefinition(bonus)
        val solved = first.stage.words.first()
        run = run.submit(engine, solved.word, seed).first
        trace(solved.word, run)
        val anchor = solved.cells().first { at -> first.stage.words.count { at in it.cells() } == 1 }
        node(anchor).assertHasClickAction().performTouchInput { click() }
        waitForDefinition(solved.word)
        val old = screen(node(anchor))
        for (word in first.stage.words.drop(1)) {
            run = run.submit(engine, word.word, seed).first
            trace(word.word, run)
        }
        assertEquals(first.stage.stage + 1, run.stage.stage)
        assertEquals(BloomKind.GROW, run.stage.kind)
        assertTrue(solved in run.stage.words)
        assertNotEquals("The camera must have visibly refit the retained cell", old, screen(node(anchor)))
        motionTag("definition").assertDoesNotExist()
        val newAnchor = solved.cells().first { at ->
            run.solved.count { at in run.stage.words[it].cells() } == 1
        }
        node(newAnchor).assertHasClickAction().performTouchInput { click() }
        waitForDefinition(solved.word)
    }

    private fun ComposeUiTest.node(cell: Cell) = motionTag("cell:${cell.r}:${cell.c}")

    private fun ComposeUiTest.await(tag: String) =
        waitUntilAtLeastOneExists(hasTestTag(tag), 5_000, useUnmergedTree = true)
}

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.waitForDefinition(heading: String) {
    waitUntilAtLeastOneExists(hasTestTag("definition-word") and hasText(heading), 5_000, useUnmergedTree = true)
    waitUntilAtLeastOneExists(hasTestTag("definition-text"), 5_000, useUnmergedTree = true)
}

private fun screen(node: SemanticsNodeInteraction): Rect {
    val semantics = node.fetchSemanticsNode()
    val origin = semantics.layoutInfo.coordinates.localToScreen(Offset.Zero)
    return Rect(origin.x, origin.y, origin.x + semantics.size.width, origin.y + semantics.size.height)
}
