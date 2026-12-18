package com.miklushov.wordwisp.ui

import android.content.Intent
import android.content.SharedPreferences
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], instrumentedPackages = ["com.miklushov.wordwisp.ui"], shadows = [F200ClickPlayer::class])
class F200OneTapOracleTest {
    private val stone = Placed("stone", 0, 0, 0)
    private val note = Placed("note", 0, 3, 1)
    private val level = Level(Tier.MEDIUM, "stone", "stone", listOf(stone, note),
        emptyList(), emptyList(), 0.0, 0, 0)
    private val endless = "endless:MEDIUM:0"
    private val daily = dailyKey(0, Tier.MEDIUM)
    private val wall = 1796256000000L

    @Test fun bloomResultBack() = bloomResult("back") { await("home-screen") }

    @Test fun successfulHintReleasesDismissalCallbackOnDisposal() {
        lateinit var callback: WeakReference<(Beat, Int) -> Unit>
        f101Window { prefs ->
            val store = ProgressStore(prefs)
            store.rememberLevel(endless, level)
            store.saveProgress(endless, GameProgress(stone.cells().toSet()), endless, 0)
            val engine = requireNotNull(activity).assets.readEngine("en")
            setContent {
                val feedback = rememberFeedback(GameSettings(sound = true))
                callback = WeakReference(feedback)
                CompositionLocalProvider(LocalFeedback provides feedback) { App(engine, prefs, { launchDate }) }
            }
            await("wheel")
            openBoardCard()
            oneRequest("Hint", Beat.On) { tap("hint") }
            awaitClosedCard()
        }
        // The test window itself can retain composition state until teardown.
        repeat(5) {
            System.gc()
            if (callback.get() == null) return
        }
        fail("Disposed page feedback still reachable after successful Hint")
    }

    @Test fun shuffleDuringMotionAddsOneTapToTheFullRattle() = board(
        puzzle = level.copy(wheel = "keystone", root = "keystone")
    ) {
        mainClock.autoAdvance = false
        try {
            F200ClickPlayer.requests.clear()
            tap("shuffle")
            mainClock.advanceTimeBy(80)
            motionTag("shuffle").assertIsEnabled()
            tap("shuffle")
            mainClock.advanceTimeBy(800)
            val cues = F200ClickPlayer.requests.map { it.first }
            assertEquals("Full rattle in pitch order", (0..7).map { Beat.Shuffle to it },
                F200ClickPlayer.requests.filter { it.first == Beat.Shuffle })
            assertEquals("Second press during rattle: $cues", listOf(Beat.Tap), cues.filter { it != Beat.Shuffle })
        } finally { mainClock.autoAdvance = true }
    }

    @Test
    @Config(sdk = [35], shadows = [F200ClickPlayer::class, F106AssetOpenShadow::class])
    fun bonusChipAnswersBeforeBackCancelsLookup() = interruptedLookup(pause = false)

    @Test
    @Config(sdk = [35], shadows = [F200ClickPlayer::class, F106AssetOpenShadow::class])
    fun bonusChipAnswersWhileVisibleOnPause() = interruptedLookup(pause = true)

    private fun interruptedLookup(pause: Boolean) = board(listOf("TONE")) {
        tap("bonus words")
        await("bonus-word")
        waitForIdle()
        pendingChip("bonus-word", if (pause) listOf(Beat.Tap) else listOf(Beat.Tap, Beat.Close)) {
            if (pause) runOnUiThread {
                (requireNotNull(activity).lifecycle as LifecycleRegistry).handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            } else back()
        }
        if (pause) {
            runOnUiThread {
                (requireNotNull(activity).lifecycle as LifecycleRegistry).handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
            }
            waitForIdle()
            assertEquals(listOf(Beat.Tap), F200ClickPlayer.requests.map { it.first })
        } else motionTag("definition").assertDoesNotExist()
    }

    private fun ComposeUiTest.pendingChip(tag: String, expected: List<Beat>, interrupt: () -> Unit) {
        val gate = CountDownLatch(1)
        F106AssetOpenShadow.opens.clear()
        F106AssetOpenShadow.gate = gate
        F200ClickPlayer.requests.clear()
        mainClock.autoAdvance = false
        try {
            tap(tag)
            val press = F200ClickPlayer.requests.map { it.first }
            waitUntil("Lookup started", 5_000) {
                mainClock.advanceTimeByFrame()
                F106AssetOpenShadow.opens.isNotEmpty()
            }
            interrupt()
            mainClock.advanceTimeBy(320)
            assertEquals("Before lookup returns", expected, F200ClickPlayer.requests.map { it.first })
            assertEquals("At press before lookup or interruption", listOf(Beat.Tap), press)
        } finally {
            gate.countDown()
            F106AssetOpenShadow.gate = null
            mainClock.autoAdvance = true
        }
        waitForIdle()
        assertEquals("No late verdict for a cancelled card", expected, F200ClickPlayer.requests.map { it.first })
    }

    @Test fun hintCancel() = board {
        tap("hint")
        motionTag("hint").assertIsSelected()
        oneRequest("Stop picking", Beat.Off) { tap("hint") }
        motionTag("hint").assertIsNotSelected()
    }

    @Test fun sameWordClosesCard() = game("same word", beat = Beat.Close) { tap("cell:0:0") }
    @Test fun tapCardClosesIt() = game("card", beat = Beat.Close) { tap("definition") }
    @Test fun openBonusList() = board { oneRequest("bonus list") { tap("bonus words") } }
    @Test fun bonusPanelDismissal() = board {
        tap("bonus words")
        val empty = onNodeWithText("No bonus words yet", useUnmergedTree = true).assertIsDisplayed()
        oneRequest("bonus panel", Beat.Close) { empty.performTouchInput { click() } }
        empty.assertDoesNotExist()
    }

    @Test fun definedBonusOpensOnce() = board(listOf("TONE")) {
        tap("bonus words")
        oneRequest("defined bonus") { tap("bonus-word"); awaitCard() }
    }

    // A grid card must release Back before recomposition.
    @Test fun twoBacksLeaveGameCardAndGame() = board {
        openBoardCard()
        backsToHome(2)
    }

    // A result bonus chip has no list to reopen.
    @Test fun twoBacksLeaveResultCardAndResult() = puzzleResult(daily) {
        tap("result-bonus-word")
        awaitCard()
        backsToHome(2)
    }

    // A Bloom definition must let the next Back reach the result page.
    @Test fun twoBacksLeaveBloomCardAndBloom() = bloomResult("doubleBack") { backsToHome(2) }

    // During a live Bloom run a solved grid word must not trap the second Back.
    @Test fun twoBacksLeaveLiveBloomCardAndGame() = f101Window { prefs ->
        val engine = requireNotNull(activity).assets.readEngine("en")
        val run = BloomRun.start(engine, 60, wall)
        val solved = run.stage.words.first()
        val saved = run.submit(engine, solved.word, wall).first
        val store = ProgressStore(prefs)
        store.openBoard("bloom")
        checkNotNull(runBlocking { store.saveBloom(BloomSave(saved, Stamp(wall, 0, null)), false, null) })
        launch(prefs)
        await("wheel")
        val cell = solved.cells().first()
        tap("cell:${cell.r}:${cell.c}")
        awaitCard()
        backsToHome(2)
    }

    // A pending list reopen must consume exactly one Back before the game exits.
    @Test fun threeBacksInOneTurnCloseCardListAndGame() = bonusFeedback { _, store ->
        tap("bonus-word")
        awaitCard()
        backsToHome(3, store)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.backsToHome(count: Int, store: ProgressStore? = null) {
        val host = requireNotNull(activity)
        runOnUiThread {
            repeat(count) {
                host.onBackPressedDispatcher.onBackPressed()
                if (store != null && it < count - 1) assertEquals("Left early on Back ${it + 1}", endless, store.activeRoute())
            }
            assertFalse("Back escaped the app", host.isFinishing)
        }
        waitForIdle()
        motionTag("home-screen").assertExists("Back $count did not return Home")
        motionTag("definition").assertDoesNotExist()
        motionTag("bonus-word").assertDoesNotExist()
    }

    private fun ComposeUiTest.openBonusCard() {
        tap("bonus words")
        tap("bonus-word")
        awaitCard()
    }

    // A swallowed or doubly handled Back loses or repeats the player's cue.
    @Test fun eachBonusBackSoundsAndVibratesOnce() = bonusFeedback { haptics, _ ->
        tap("bonus-word")
        awaitCard()
        val host = requireNotNull(activity)
        runOnUiThread {
            val cues = List(3) { index ->
                F200ClickPlayer.requests.clear()
                haptics.clear()
                host.onBackPressedDispatcher.onBackPressed()
                if (index < 2) assertFalse(host.isFinishing)
                F200ClickPlayer.requests.size to haptics.size
            }
            assertEquals("Sound and haptic counts per Back", List(3) { 1 to 1 }, cues)
        }
    }

    // One panel tap must not produce separate list and card dismissal cues.
    @Test fun bonusBackgroundGivesOneCue() = bonusFeedback { haptics, _ ->
        haptics.clear()
        oneRequest("bonus list background", Beat.Close) {
            onNodeWithText("Bonus words", useUnmergedTree = true).performTouchInput { click() }
        }
        assertEquals(1, haptics.size)
        motionTag("bonus-word").assertDoesNotExist()
    }

    private fun bonusFeedback(checkCues: AndroidComposeUiTest<ComponentActivity>.(MutableList<Int>, ProgressStore) -> Unit) =
        f101Window { prefs ->
            val store = ProgressStore(prefs)
            store.rememberLevel(endless, level)
            store.saveProgress(endless, GameProgress(emptySet(), bonus = listOf("TONE")), endless, 0)
            check(prefs.edit().putBoolean("sound", true).putBoolean("haptics", true).commit())
            val host = requireNotNull(activity)
            val engine = host.assets.readEngine("en")
            val haptics = mutableListOf<Int>()
            val view = object : View(host) {
                override fun performHapticFeedback(effect: Int) = haptics.add(effect)
            }
            setContent {
                CompositionLocalProvider(LocalView provides view) { App(engine, prefs, { launchDate }) }
            }
            await("wheel")
            tap("bonus words")
            waitForIdle()
            checkCues(haptics, store)
        }

    // A card tap closes it without resurrecting its source panel.
    @Test fun closingBonusCardByTouchLeavesListClosed() = closeBonus(false)

    // An outside tap must not be mistaken for system Back.
    @Test fun outsideBonusCardTapLeavesListClosed() = closeBonus(true)

    private fun closeBonus(outside: Boolean) = board(listOf("TONE")) {
        openBonusCard()
        oneRequest("dismiss bonus card", Beat.Close) {
            if (outside) motionTag("game").performTouchInput { click(Offset(8f, 8f)) }
            else tap("definition")
        }
        motionTag("definition").assertDoesNotExist()
        motionTag("bonus-word").assertDoesNotExist()
        motionTag("wheel").assertIsDisplayed()
    }

    // A chip still drawn during list exit must no longer accept a tap.
    @Test fun fadingChipCannotOpenACard() = board(listOf("TONE")) {
        tap("bonus words")
        waitForIdle()
        mainClock.autoAdvance = false
        try {
            back()
            mainClock.advanceTimeBy(48)
            motionTag("bonus-word").assertIsDisplayed().performTouchInput { click() }
        } finally {
            mainClock.autoAdvance = true
        }
        waitForIdle()
        motionTag("bonus-word").assertDoesNotExist()
        motionTag("definition").assertDoesNotExist()
        motionTag("wheel").assertIsDisplayed()
    }

    @Test fun menuContinue() = menuChoice("menu-continue", Beat.Close)
    @Test fun menuHome() = menuChoice("menu-home", Beat.Close)
    @Test fun menuRestart() = menuChoice("menu-restart", Beat.Tap)
    @Test fun menuBack() = menuChoice("back", Beat.Close)
    @Test fun menuOutside() = menuChoice("outside", Beat.Close)

    private fun menuChoice(action: String, beat: Beat) = board {
        tap("game-menu")
        await("menu-continue")
        oneRequest(action, beat) {
            when (action) {
                "back" -> back()
                "outside" -> onRoot().performTouchInput { click(Offset(8f, 8f)) }
                else -> tap(action)
            }
        }
        motionTag("menu-continue").assertDoesNotExist()
    }

    @Test fun tapModeOn() = setting("tapMode", Beat.On)
    @Test fun tapModeOff() = setting("tapMode", Beat.Off)
    @Test fun soundOn() = setting("sound", Beat.On)
    @Test fun soundOff() = setting("sound", Beat.Off)
    @Test fun hapticsOn() = setting("haptics", Beat.On)
    @Test fun hapticsOff() = setting("haptics", Beat.Off)
    @Test fun themeCycle() = setting("theme", Beat.Tap)
    @Test fun languageChange() = setting("language", Beat.Tap)
    @Test fun tutorialClose() = setting("tutorial-close", Beat.Close)
    @Test fun chaosPrompt() = setting("chaos", Beat.Tap)
    @Test fun chaosCancel() = setting("chaos-cancel", Beat.Close)
    @Test fun chaosOn() = setting("chaos-on", Beat.On)
    @Test fun chaosOff() = setting("chaos", Beat.Off)

    private fun setting(name: String, beat: Beat) = f101Window { prefs ->
        if (name in listOf("sound", "tapMode", "haptics", "chaos")) check(prefs.edit().putBoolean(name, beat == Beat.Off).commit())
        val engine = requireNotNull(activity).assets.readEngine("en")
        val beats = mutableListOf<Beat>()
        setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalFeedback provides { b, _ -> beats.add(b) }) {
                App(engine, prefs, { launchDate })
            }
        }
        tap("settings")
        await("settings-screen")
        if (name.startsWith("chaos") && !BuildConfig.CHAOS) {
            motionTag("setting:chaos").assertIsNotEnabled()
            return@f101Window
        }
        if (name.startsWith("chaos-")) tap("setting:chaos")
        if (name == "tutorial-close") motionTag("setting:howto").performScrollTo().performClick()
        val tag = if ('-' in name) name else "setting:$name"
        await(tag)
        waitForIdle()
        beats.clear()
        tap(tag)
        mainClock.advanceTimeBy(500)
        waitForIdle()
        assertEquals(tag, listOf(beat), beats)
    }

    @Test fun gameMenuWithCard() = game("game menu with card") {
        tap("game-menu")
        await("menu-restart")
    }

    @Test fun hintWithCard() = game("hint with card", beat = Beat.On) {
        val (r, c) = note.cells().last()
        val cell = motionTag("cell:$r:$c")
        cell.assert(!hasClickAction())
        tap("hint")
        cell.assertHasClickAction()
    }

    @Test fun shuffleWithCard() = board {
        fun letters() = level.wheel.indices.map { slot ->
            motionTag("letter:$slot").fetchSemanticsNode().config[SemanticsProperties.Text].single().text
        }
        fun shuffle(): List<Pair<Beat, Int>> {
            val before = letters()
            val requests = recordRequests { tap("shuffle") }
            assertNotEquals("Shuffle changes the displayed letter order", before, letters())
            return requests
        }

        motionTag("definition").assertDoesNotExist()
        val withoutCard = shuffle()
        assertTrue("Shuffle without a card emits its rattle: $withoutCard",
            withoutCard.any { it.first == Beat.Shuffle })
        openBoardCard()
        val withCard = shuffle()
        awaitClosedCard()
        assertEquals("A definition card adds no request to Shuffle", withoutCard, withCard)
    }

    @Test fun gameBackWithCard() = game("system Back with card", beat = Beat.Close) {
        back()
        motionTag("wheel").assertIsDisplayed()
    }

    @Test fun gameBackWithoutCard() = game("system Back without card", openCard = false, beat = Beat.Close) {
        back()
        await("home-screen")
    }

    @Test fun emptySpaceWithCard() = game("empty space with card", beat = Beat.Close) {
        val board = motionTag("game")
        val point = Offset(8f, 8f)
        val origin = board.fetchSemanticsNode().boundsInRoot.topLeft
        assertFalse("The empty-space tap must be outside the card",
            motionTag("definition").fetchSemanticsNode().boundsInRoot.contains(origin + point))
        board.performTouchInput { click(point) }
        motionTag("wheel").assertIsDisplayed()
        motionTag("menu-restart").assertDoesNotExist()
    }

    @Test fun resultChipOpensOnce() = puzzleResult(daily, "result-bonus-word") {}

    @Test
    @Config(sdk = [35], shadows = [F200ClickPlayer::class, F106AssetOpenShadow::class])
    fun accessibleHomeFollowsChipBeforeLookupReturns() = puzzleResult(daily) {
        pendingChip("result-bonus-word", listOf(Beat.Tap, Beat.Close)) {
            motionTag("home").performSemanticsAction(SemanticsActions.OnClick)
        }
        await("home-screen")
    }

    @Test
    @Config(sdk = [35], shadows = [F200ClickPlayer::class, F106AssetOpenShadow::class])
    fun repeatClosesPendingChipByTouch() = repeatChip(accessible = false)

    @Test
    @Config(sdk = [35], shadows = [F200ClickPlayer::class, F106AssetOpenShadow::class])
    fun repeatClosesPendingChipByAccessibility() = repeatChip(accessible = true)

    private fun repeatChip(accessible: Boolean) = puzzleResult(daily) {
        val tag = "result-bonus-word"
        pendingChip(tag, listOf(Beat.Tap, Beat.Close)) {
            if (accessible) motionTag(tag).performSemanticsAction(SemanticsActions.OnClick) else tap(tag)
        }
        awaitClosedCard()
    }

    @Test fun resultGridOpensOnce() = puzzleResult(daily, "cell:0:0") {}
    @Test fun unfoundChipOpensOnce() = bloomResult("unfound-word") {}

    @Test fun dailyHomeWithCard() = puzzleResult(daily, "home") { await("home-screen") }

    @Test fun dailyShareWithCard() = puzzleResult(daily, "share") { assertChooser() }

    @Test fun endlessNextWithCard() = puzzleResult(endless, "next") { await("wheel") }

    @Test fun bloomHomeWithCard() = bloomResult("home") { await("home-screen") }

    @Test fun bloomShareWithCard() = bloomResult("share") { assertChooser() }

    @Test fun bloomPlayAgainWithCard() = bloomResult("bloom-again") { await("wheel") }

    @Test fun firstTapOnOpen() = firstTap(restart = false)

    @Test fun firstTapAfterStopStart() = firstTap(restart = true)

    private fun game(
        label: String, openCard: Boolean = true, beat: Beat = Beat.Tap,
        gesture: AndroidComposeUiTest<ComponentActivity>.() -> Unit,
    ) = board {
        if (openCard) openBoardCard() else motionTag("definition").assertDoesNotExist()
        oneRequest(label, beat) {
            gesture()
            awaitClosedCard()
        }
    }

    private fun board(
        bonus: List<String> = emptyList(), puzzle: Level = level, verify: AndroidComposeUiTest<ComponentActivity>.() -> Unit,
    ) = f101Window { prefs ->
        val store = ProgressStore(prefs)
        store.rememberLevel(endless, puzzle)
        store.saveProgress(endless, GameProgress(stone.cells().toSet(), bonus = bonus), endless, 0)
        launch(prefs)
        await("wheel")
        verify()
    }

    private fun ComposeUiTest.openBoardCard() {
        tap("cell:0:0")
        awaitCard()
    }

    private fun puzzleResult(
        route: String, action: String? = null, activated: AndroidComposeUiTest<ComponentActivity>.() -> Unit,
    ) = f101Window { prefs ->
        val store = ProgressStore(prefs)
        val isDaily = route == daily
        store.rememberLevel(route, level, route)
        // A cancelled lookup for NOS (missing in English) must never add a late Dead.
        val bonus = if (action == null) "NOS" else "TONE"
        store.finish(route, 0.takeIf { isDaily }, launchDate,
            GameProgress((stone.cells() + note.cells()).toSet(), bonus = listOf(bonus)), 1_000)
        launch(prefs)
        await("result")
        if (action == null) return@f101Window activated()
        if (action == "result-bonus-word" || action == "cell:0:0") {
            oneRequest(action) { tap(action); awaitCard() }
            return@f101Window
        }
        tap("result-bonus-word")
        awaitCard()
        resultAction(if (isDaily) "Daily" else "Endless", action, activated)
    }

    private fun bloomResult(
        action: String, activated: AndroidComposeUiTest<ComponentActivity>.() -> Unit,
    ) = f101Window { prefs ->
        val host = requireNotNull(activity)
        val engine = host.assets.readEngine("en")
        val defined = host.assets.open("definitions.bin").let(::GZIPInputStream).bufferedReader().useLines { rows ->
            rows.map { it.split('\t', limit = 3) }
                .filter { it.size == 3 && it[1] != "=" }.map { it[0] }.toSet()
        }
        val start = (0L..100L).asSequence().map { BloomRun.start(engine, it, wall) }
            .first { run -> run.stage.words.any { it.word in defined } }
        val word = start.stage.words.first { it.word in defined }.word
        val finished = start.advance(wall + 300_000)
        assertNotNull("Bloom fixture is expired", finished.ended)
        val store = ProgressStore(prefs)
        store.openBoard("bloom")
        assertNotNull(runBlocking { store.saveBloom(BloomSave(finished, Stamp(wall, 0, null)), false, null) })
        launch(prefs)
        await("bloom-result")
        val chip = onNode(hasTestTag("unfound-word") and hasText(word, ignoreCase = true), useUnmergedTree = true)
            .performScrollTo().assertIsDisplayed()
        if (action == "unfound-word") {
            oneRequest(action) { chip.performTouchInput { click() }; awaitCard() }
            return@f101Window
        }
        chip.performTouchInput { click() }
        awaitCard()
        if (action == "doubleBack") return@f101Window activated()
        if (action == "back") {
            tap("definition")
            awaitClosedCard()
            oneRequest("Bloom result Back", Beat.Close) { back(); activated() }
        } else resultAction("Bloom", action, activated)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.resultAction(
        page: String, action: String, activated: AndroidComposeUiTest<ComponentActivity>.() -> Unit,
    ) = oneRequest("$page $action with card", if (action == "home") Beat.Close else Beat.Tap) {
        tap(action)
        activated()
        awaitClosedCard()
    }

    private fun firstTap(restart: Boolean) = f101Window { prefs ->
        launch(prefs)
        await("home-screen")
        if (restart) runOnUiThread {
            val lifecycle = requireNotNull(activity).lifecycle as LifecycleRegistry
            lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_START)
            lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        oneRequest(if (restart) "first tap after stop/start" else "first tap on open") {
            tap("settings")
            await("settings-screen")
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.launch(prefs: SharedPreferences) {
        check(prefs.edit().putBoolean("sound", true).commit())
        val engine = requireNotNull(activity).assets.readEngine("en")
        setContent { App(engine, prefs, { launchDate }, { wall }, { 0L }, { null }) }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.back() =
        runOnUiThread { requireNotNull(activity).onBackPressedDispatcher.onBackPressed() }

    private fun AndroidComposeUiTest<ComponentActivity>.assertChooser() {
        assertEquals(Intent.ACTION_CHOOSER, shadowOf(requireNotNull(activity)).nextStartedActivity?.action)
    }

    private fun ComposeUiTest.tap(tag: String) =
        motionTag(tag).assertIsDisplayed().assertHasClickAction().performTouchInput { click() }

    private fun ComposeUiTest.await(tag: String) = waitUntil("visible $tag", 10_000) { motionTagExists(tag) }

    private fun ComposeUiTest.awaitCard() {
        await("definition-text")
        waitForIdle()
        motionTag("definition").assertIsDisplayed()
    }

    private fun ComposeUiTest.awaitClosedCard() =
        waitUntil("definition card closes", 5_000) { !motionTagExists("definition") }

    private fun ComposeUiTest.oneRequest(label: String, beat: Beat = Beat.Tap, gesture: () -> Unit) {
        val requests = recordRequests(gesture)
        assertEquals("$label feedback requests $requests", 1, requests.size)
        assertEquals("$label feedback beat", beat, requests.single().first)
    }

    private fun ComposeUiTest.recordRequests(gesture: () -> Unit): List<Pair<Beat, Int>> {
        F200ClickPlayer.requests.clear()
        gesture()
        mainClock.advanceTimeBy(500)
        waitForIdle()
        return F200ClickPlayer.requests.toList()
    }
}

// A single trace sees every player before queuing or synthesizing any audio.
@Implements(className = "com.miklushov.wordwisp.ui.ClickPlayer", isInAndroidSdk = false)
internal class F200ClickPlayer {
    @Implementation fun play(beat: Beat, index: Int) {
        requests += beat to index
    }

    companion object {
        val requests = ConcurrentLinkedQueue<Pair<Beat, Int>>()
    }
}
