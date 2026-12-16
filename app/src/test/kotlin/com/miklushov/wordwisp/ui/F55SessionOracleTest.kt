package com.miklushov.wordwisp.ui

import com.miklushov.wordwisp.engine.Tier
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.media.AudioTrack
import android.os.Bundle
import android.os.Looper
import android.os.Parcel
import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.*
import java.time.Duration
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadows.ShadowAudioTrack
import org.robolectric.shadows.ShadowSystem
import org.robolectric.shadows.ShadowSystemClock

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi", shadows = [F55AudioTrackShadow::class])
class F55SessionOracleTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)
    private val bloomPrefs get() = app.getSharedPreferences("wordwisp-bloom", Context.MODE_PRIVATE)
    private val today = launchDate.plusDays(1)
    private val dayKey = dailyKey(1, Tier.MEDIUM)
    private val endless = "endless:MEDIUM:0"
    private val board = Level(Tier.MEDIUM, "stare", "stare",
        listOf(Placed("stare", 0, 0, 0), Placed("seat", 0, 0, 1)),
        emptyList(), emptyList(), 0.0, 0, 0)
    private val code = ShareCode.encode(board.words.flatMap(Placed::cells).toSet(), seed = 55)
    private val custom = "custom:$code"
    private val progress = GameProgress(board.words.first().cells().toSet() + Cell(1, 0),
        hinted = setOf(Cell(1, 0)), bonus = listOf("EAST", "ARSE"),
        inputDate = today, dailyEligible = true)
    private val savedMillis = 73_000L

    @Before fun freshInstall() {
        SystemClock.setCurrentTimeMillis(today.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
        check(prefs.edit().clear().putString(LANGUAGE_KEY, "en").putBoolean("tutorial-done", true)
            .putLong(ENDLESS_SALT_KEY, 55).putBoolean("sound", false).putBoolean("haptics", false).commit())
        check(bloomPrefs.edit().clear().commit())
        F55AudioTrackShadow.plays.clear()
    }

    @Test fun dailyMenuPreservesAndRestarts() = puzzleMenu(dayKey, "daily")
    @Test fun archiveMenuPreservesAndRestarts() = puzzleMenu(dailyKey(0, Tier.MEDIUM), "archive", "archive:1")
    @Test fun endlessMenuPreservesAndRestarts() = puzzleMenu(endless, "tier:MEDIUM")
    @Test fun customMenuPreservesAndRestarts() = puzzleMenu(custom, "mode:custom", "play-custom")

    @Test fun russianGameMenuHasLocalizedTalkBackLabel() = runEmptyComposeUiTest {
        check(prefs.edit().putString(LANGUAGE_KEY, "ru").commit())
        ActivityScenario.launch(MainActivity::class.java).use {
            tap("daily")
            await("wheel")
            tag("game-menu").assertExists("Russian Daily is missing game-menu").assert(hasContentDescription("Меню"))
        }
    }

    private fun puzzleMenu(key: String, vararg entry: String) = runEmptyComposeUiTest {
        val store = store()
        store.rememberLevel(key, board)
        if (key == endless) store.rememberLevel("endless:MEDIUM:1", board)
        if (key == custom) store.saveEditorFill(board to code)
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            await("home-screen")
            // Seed after onCreate, as if the player had already played and returned Home.
            store.saveProgress(key, progress, key, savedMillis)
            store.closeBoard()
            entry.forEach { tap(f101Route(it)) }
            await("wheel")
            assertCells(progress.revealed)
            val original = boardOnScreen()
            val payload = prefs.getString("level:$key", null)

            openMenu()
            tapScrim()
            closedMenu()
            assertEquals("Scrim preserves the board", original, boardOnScreen())
            openMenu()
            back(activity)
            closedMenu()
            assertEquals("Back closes the sheet and retains the board", original, boardOnScreen())
            openMenu()
            tap("menu-continue")
            closedMenu()
            assertEquals("Continue preserves the board and shown progress", original, boardOnScreen())
            assertEquals("Continue preserves saved hints and bonuses", progress, store.progress(key, board))

            openMenu()
            tap("menu-home")
            await("home-screen")
            entry.forEach { tap(f101Route(it)) }
            await("wheel")
            assertEquals("Reopening from Home preserves the board and shown progress", original, boardOnScreen())
            assertEquals("Reopening from Home preserves saved hints and bonuses", progress, store.progress(key, board))
            assertTrue("The old timer survives Home and reopening", store.elapsed(key) >= savedMillis)

            openMenu()
            val restartedAt = SystemClock.uptimeMillis()
            tap("menu-restart")
            closedMenu()
            val restarted = boardOnScreen()
            assertEquals("Restart retains the same grid", original.keys, restarted.keys)
            fun letters(nodes: Map<String, String>) = nodes.filterKeys { it.startsWith("letter:") }.values.sorted()
            assertEquals("Restart retains the same wheel letters", letters(original), letters(restarted))
            val retained = if (key.startsWith("daily:")) progress.hinted else emptySet()
            assertCells(retained)
            assertEquals("Restart keeps the exact board definition", payload, prefs.getString("level:$key", null))
            assertEquals("Only the chosen Daily letter survives restart",
                GameProgress(retained, retained), store.progress(key, board))
            if (key.startsWith("daily:")) {
                tag("hint").assertIsNotEnabled()
                tag("hints-left").assertTextEquals("0")
            } else {
                repeat(2) { f101RevealHint() }
                assertEquals("Restart must not cap Custom or Endless hints", 2, store.progress(key, board).hinted.size)
            }
            activity.moveToState(Lifecycle.State.CREATED)
            val elapsed = store.elapsed(key)
            assertTrue("Restart resets elapsed time, actual $elapsed ms",
                elapsed < savedMillis && elapsed in 0..(SystemClock.uptimeMillis() - restartedAt))
        }
    }

    // Regression guard: tutorial uses its own exit control.
    @Test fun tutorialHasNoGameMenu() = runEmptyComposeUiTest {
        ActivityScenario.launch(MainActivity::class.java).use {
            tap("settings")
            tap("setting:howto")
            await("tutorial-close")
            tag("game-menu").assertDoesNotExist()
        }
    }

    @Test fun bloomMenuKeepsDrainingAndCanReturnToSameRun() = runEmptyComposeUiTest {
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            await("home-screen")
            val run = seedBloom("en", 175)
            tap("mode:bloom")
            await("hp")
            assertDisplayedScore(run.score)
            openMenu()
            val initialHp = hp()
            advanceClocks(3_000)
            assertTrue("Bloom HP must drain while its sheet stays open, was $initialHp, now ${hp()}", hp() < initialHp)
            tag("menu-continue").assertIsDisplayed()
            tapScrim()
            closedMenu()
            openMenu()
            back(activity)
            closedMenu()
            openMenu()
            tap("menu-continue")
            closedMenu()
            assertDisplayedScore(run.score)

            openMenu()
            tap("menu-home")
            await("home-screen")
            tap("mode:bloom")
            await("hp")
            assertDisplayedScore(run.score)
            assertEquals("Bloom Home and reopening keep the seed", run.seed, savedBloom("en")?.seed)
        }
    }

    @Test fun bloomRestartRecordsOldRunAndStartsANewSeed() = runEmptyComposeUiTest {
        val previous = seedTop("en")
        ActivityScenario.launch(MainActivity::class.java).use {
            await("home-screen")
            val run = seedBloom("en", 175)
            tap("mode:bloom")
            await("hp")
            assertDisplayedScore(run.score)
            openMenu()
            advanceClocks(1_000)
            tap("menu-restart")
            waitUntil("new persisted Bloom seed", 10_000) { savedBloom("en")?.let { it.seed != run.seed } == true }
            closedMenu()
            tag("bloom-result").assertDoesNotExist()
            assertDisplayedScore(0)
            assertEquals("Old Bloom run enters the same best/top-ten history as a normal run end",
                listOf(BloomScore(run.score, today.toString())) + previous.take(9), store().bloomScores())
        }
    }

    @Test fun menuActionsPlaySoundAndHaptics() = runEmptyComposeUiTest {
        check(prefs.edit().putBoolean("sound", true).putBoolean("haptics", true).commit())
        store().rememberLevel(dayKey, board)
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            tap("daily")
            await("wheel")
            val view = composeView(activity)
            // Calibrate on the existing Shuffle feedback, including asynchronous sound preparation.
            runOnIdle { view.performHapticFeedback(-1) }
            waitUntil("Shuffle plays a real AudioTrack in Robolectric", 10_000) {
                tag("shuffle").performClick()
                F55AudioTrackShadow.plays.isNotEmpty()
            }
            runOnIdle {
                assertNotEquals("Shuffle calibrates the haptic probe", -1, shadowOf(view).lastHapticFeedbackPerformed())
            }
            fun feedback(action: String, perform: () -> Unit) {
                val previous = runOnIdle {
                    view.performHapticFeedback(-1)
                    F55AudioTrackShadow.plays.size
                }
                perform()
                runOnIdle {
                    assertNotEquals("$action requests haptic feedback", -1, shadowOf(view).lastHapticFeedbackPerformed())
                }
                waitUntil("$action plays a sound on the audio thread", 5_000) {
                    F55AudioTrackShadow.plays.size > previous
                }
            }
            fun open() = feedback("Open") { openMenu() }
            open()
            feedback("Continue") { tap("menu-continue") }
            open()
            feedback("Scrim") { tapScrim() }
            open()
            feedback("Back") { back(activity) }
            open()
            feedback("Start over") { tap("menu-restart") }
            open()
            feedback("Main menu") { tap("menu-home") }
        }
    }

    @Test fun coldStartKeepsOnlyDailyHintsInBothLanguagesAndLandsHome() = runEmptyComposeUiTest {
        val retained = mutableMapOf<String, GameProgress>()
        ActivityScenario.launch(MainActivity::class.java).use {
            await("home-screen")
            for (language in listOf("en", "ru")) {
                val engine = app.assets.readEngine(language)
                val level = if (language == "en") board else engine.daily(Tier.MEDIUM, 1)
                val store = store(language)
                val partial = if (language == "en") progress else {
                    val hint = setOf(level.words.first().cells().first())
                    GameProgress(hint, hint, bonus = listOf("МИР"))
                }
                for (key in listOf(dayKey, "daily:0", endless, custom, "preview:0")) {
                    store.rememberLevel(key, level)
                    store.saveProgress(key, partial, dayKey, savedMillis)
                    if (key.startsWith("daily:")) {
                        val prefix = if (language == "ru") "ru:" else ""
                        retained["${prefix}progress:$key"] = GameProgress(partial.hinted, partial.hinted)
                    }
                }
            }
            tap("daily")
            await("wheel")
        }
        val stale = unfinishedKeys().toSet()
        assertEquals("The destroyed activity left eleven in-progress keys in each language", 22, stale.size)
        ActivityScenario.launch(MainActivity::class.java).use {
            waitUntil("Home or reopened board", 10_000) { exists("home-screen") || exists("wheel") }
            assertTrue(exists("home-screen"))
            assertEquals(retained, stale.intersect(prefs.all.keys).associateWith {
                GameProgress.decode(requireNotNull(prefs.getString(it, null)))
            })
            tag("wheel").assertDoesNotExist()
        }
    }

    @Test fun coldStartRemovesDailyContinueFromHome() = runEmptyComposeUiTest {
        store().rememberLevel(dayKey, board)
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            tap("daily")
            await("wheel")
            motionTrace("seat")
            back(activity)
            awaitDailyStatus("Continue")
            assertFalse("The old activity was on Home before closing", prefs.contains("active-board"))
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            await("home-screen")
            // The preview initially defaults to Play while its asynchronous data loads.
            val retained = prefs.contains("progress:$dayKey") || store().elapsed(dayKey) > 0
            awaitDailyStatus(if (retained) "Continue" else "Play")
            onNode(hasText("Continue") and hasAnyAncestor(hasTestTag("daily-card")),
                useUnmergedTree = true).assertDoesNotExist()
        }
    }

    @Test fun coldStartDropsBothRunningBloomRunsWithoutChangingHistory() = runEmptyComposeUiTest {
        val expected = mutableMapOf<String, List<BloomScore>>()
        ActivityScenario.launch(MainActivity::class.java).use {
            await("home-screen")
            for ((language, score) in listOf("en" to 175, "ru" to 225)) {
                val prior = seedTop(language)
                seedBloom(language, score)
                expected[language] = prior
            }
            // A confirmed word may reach disk before it is copied to bloom-run.
            seedConfirmed("ru", score = 275, ended = false)
            for ((language, score) in listOf("en" to 175, "ru" to 275)) {
                val running = requireNotNull(savedBloom(language))
                assertEquals("Fixture score for $language", score, running.score)
                assertNull("Fixture is still running for $language", running.ended)
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            await("home-screen")
            val runningKeys = setOf("bloom-run", "ru:bloom-run", "ru:bloom-confirmed")
            val actual = expected.keys.associateWith { store(it).bloomScores() }
            assertEquals("Cold start drops both live snapshots and keeps both histories",
                expected to emptySet<String>(), actual to bloomPrefs.all.keys.intersect(runningKeys))
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            await("home-screen")
            assertEquals("Another cold start keeps both histories unchanged",
                expected, expected.keys.associateWith { store(it).bloomScores() })
        }
    }

    // Regression guard: after the wipe, every value outside the unfinished set must remain identical.
    @Test fun persistentDataSurvivesColdStartExactly() = runEmptyComposeUiTest {
        check(prefs.edit().putString(LANGUAGE_KEY, "ru").putString("theme", "dark")
            .putBoolean("tapMode", true).putBoolean("haptics", true).commit())
        ActivityScenario.launch(MainActivity::class.java).use {
            await("home-screen")
            for (language in listOf("en", "ru")) seedPersistent(language)
        }
        val ignoredKeys = setOf("progress:$dayKey", "elapsed:$dayKey", "active-board",
            "ru:progress:$dayKey", "ru:elapsed:$dayKey", "ru:active-board")
        val original = prefs.all - ignoredKeys
        val originalBloom = bloomPrefs.all.filterKeys { it.endsWith("bloom-top") }
        ActivityScenario.launch(MainActivity::class.java).use {
            waitUntil("Home or reopened board", 10_000) { exists("home-screen") || exists("wheel") }
            assertEquals("Existing game data outside the six unfinished keys", original, prefs.all.filterKeys { it in original })
            assertFalse("All six unfinished keys were removed", prefs.all.keys.any { it in ignoredKeys })
            assertEquals("Bloom records stay identical when ended confirmations are consumed",
                originalBloom, bloomPrefs.all.filterKeys { it.endsWith("bloom-top") })
            assertFalse("Ended confirmations are transient", bloomPrefs.all.keys.any { it.endsWith("bloom-confirmed") })
        }
    }

    // Regression guards: both tests open a board normally, then restore through Android's saved state.
    @Test fun recreationKeepsTheCurrentBoardProgress() = runEmptyComposeUiTest {
        store().rememberLevel(dayKey, board)
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            val before = playAndSave()
            activity.recreate()
            assertRestored(before)
        }
    }

    @Test fun newActivityWithParcelledSavedStateKeepsTheCurrentBoardProgress() = runEmptyComposeUiTest {
        store().rememberLevel(dayKey, board)
        val old = Robolectric.buildActivity(MainActivity::class.java).setup()
        val before = playAndSave()
        val state = Bundle()
        old.pause().stop().saveInstanceState(state).destroy()
        assertFalse("Android actually saved activity state", state.isEmpty)
        val parcel = Parcel.obtain()
        val restored = try {
            parcel.writeBundle(state)
            parcel.setDataPosition(0)
            requireNotNull(parcel.readBundle(MainActivity::class.java.classLoader))
        } finally {
            parcel.recycle()
        }
        Robolectric.buildActivity(MainActivity::class.java).setup(restored).use {
            assertNotSame(old.get(), it.get())
            assertRestored(before)
        }
    }

    // Regression guard: give the stopped ticker enough time to end the run if it is still active.
    @Test fun stoppedBloomDoesNotTickOrRecord() = runEmptyComposeUiTest {
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            await("home-screen")
            seedBloom("en", 175, hp = .085)
            tap("mode:bloom")
            val before = hp()
            advanceClocks(2_000)
            assertTrue("Bloom ticker must be active before ON_STOP", hp() < before)
            activity.moveToState(Lifecycle.State.CREATED)
            val stoppedAt = SystemClock.elapsedRealtime()
            advanceClocks(40_000)
            assertTrue("The platform clock advanced while the activity was stopped",
                SystemClock.elapsedRealtime() - stoppedAt >= 40_000)
            assertEquals("Stopped Bloom must not record a score while offscreen", emptyList<BloomScore>(), store().bloomScores())
            val saved = requireNotNull(savedBloom("en"))
            assertNull("The run must still be active on disk", saved.ended)
            assertNotNull("The elapsed background interval would end an active run", saved.advance(saved.at + 40_000).ended)
        }
    }

    @Test fun noTrackIsPlayingAfterOnStop() = runEmptyComposeUiTest {
        check(prefs.edit().putBoolean("sound", true).commit())
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            tap("mode:bloom")
            await("wheel")
            waitUntil("Bloom Shuffle plays a real AudioTrack before stop", 10_000) {
                tag("shuffle").performClick()
                F55AudioTrackShadow.plays.any { it.playState == AudioTrack.PLAYSTATE_PLAYING }
            }
            activity.moveToState(Lifecycle.State.CREATED)
            assertEquals("AudioTrack instances still playing after ON_STOP", 0,
                F55AudioTrackShadow.plays.distinct().count { it.playState == AudioTrack.PLAYSTATE_PLAYING })
        }
    }

    // Regression guard: allow only the components already in the merged debug manifest.
    @Suppress("DEPRECATION")
    @Test fun manifestDeclaresOnlyExistingBackgroundComponents() {
        val manifest = app.packageManager.getPackageInfo(app.packageName,
            PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS or
                PackageManager.MATCH_DISABLED_COMPONENTS)
        assertEquals(emptySet<String>(), manifest.services.orEmpty().map { it.name }.toSet())
        assertEquals(setOf("androidx.profileinstaller.ProfileInstallReceiver"),
            manifest.receivers.orEmpty().map { it.name }.toSet())
        assertEquals(setOf("androidx.startup.InitializationProvider"),
            manifest.providers.orEmpty().map { it.name }.toSet())
    }

    private fun store(language: String = "en") = ProgressStore(prefs, language, bloomPrefs)
    private fun prefix(language: String) = if (language == "en") "" else "ru:"
    private fun savedBloom(language: String) = runBlocking { store(language).bloom()?.run }
    private fun seedBloom(language: String, score: Int, hp: Double = .5, ended: Boolean = false,
                          target: SharedPreferences = bloomPrefs): BloomRun {
        val wall = ShadowSystem.currentTimeMillis()
        val engine = app.assets.readEngine(language)
        val run = BloomRun.start(engine, seed = 55L, now = wall - 5_000).copy(
            score = score, hp = if (ended) 0.0 else hp, at = wall, ended = wall.takeIf { ended })
        val save = BloomSave(run, Stamp(wall, SystemClock.elapsedRealtime(), app.bootCount()), personalBest = ended)
        checkNotNull(runBlocking { ProgressStore(prefs, language, target).saveBloom(save, false, null) })
        return run
    }

    private fun seedConfirmed(language: String, score: Int, ended: Boolean) {
        val scratch = app.getSharedPreferences("f55-journal-fixture", Context.MODE_PRIVATE)
        seedBloom(language, score, ended = ended, target = scratch)
        val name = prefix(language)
        check(bloomPrefs.edit().putString("${name}bloom-confirmed", scratch.getString("${name}bloom-run", null)).commit())
    }

    private fun seedTop(language: String): List<BloomScore> {
        val scores = (100 downTo 10 step 10).map { BloomScore(it, launchDate.toString()) }
        check(bloomPrefs.edit().putString("${prefix(language)}bloom-top",
            scores.joinToString(prefix = "[", postfix = "]") { "[${it.score},\"${it.date}\"]" }).commit())
        return scores
    }

    private fun seedPersistent(language: String) {
        val store = store(language)
        val name = prefix(language)
        val level = if (language == "en") board else app.assets.readEngine("ru").daily(Tier.MEDIUM, 1)
        val finished = GameProgress(level.words.flatMap(Placed::cells).toSet(),
            hinted = setOf(level.words.first().cells().first()), bonus = listOf(if (language == "en") "EAST" else "МИР"))
        val shape = board.words.flatMap(Placed::cells).toSet()
        store.saveEditorShape(shape)
        store.saveEditorCode(code)
        store.saveEditorFill(level to code)
        store.rememberLevel("endless:MEDIUM:6", level)
        store.rememberLevel("endless:MEDIUM:7", level)
        store.rememberLevel(custom, level)
        store.rememberLevel(dayKey, level)
        val edit = prefs.edit()
        for (tier in Tier.entries) edit.putInt("${name}index:${tier.name}", tier.ordinal + 5)
        check(edit.putStringSet("${name}daily:played", setOf("0", "1", "3"))
            .putStringSet("${name}daily:completed", setOf("0"))
            .putStringSet("${name}daily:clean", setOf("0"))
            .putString("${name}result:daily:0", GameResult(44).encode())
            .putString("${name}progress:daily:0", finished.encode())
            .putString("${name}result:endless:MEDIUM:6", GameResult(61).encode())
            .putString("${name}progress:endless:MEDIUM:6", finished.encode())
            .putString("${name}result:$custom", GameResult(35).encode())
            .putString("${name}progress:$custom", finished.encode()).commit())
        store.saveProgress(dayKey, GameProgress(level.reveal.toSet(), bonus = finished.bonus), dayKey, savedMillis)
        seedTop(language)
        seedBloom(language, 90, ended = true)
        check(bloomPrefs.edit().putString("${name}bloom-confirmed",
            bloomPrefs.getString("${name}bloom-run", null)).commit())
    }

    private fun unfinishedKeys() = prefs.all.keys.filter {
        val key = it.removePrefix("ru:")
        key == "active-board" || key.startsWith("progress:") || key.startsWith("elapsed:")
    }

    private fun ComposeUiTest.playAndSave(): Pair<Map<String, String>, String?> {
        tap("daily")
        await("wheel")
        motionTrace("seat")
        assertTrue("Fixture must include a found word", store().progress(dayKey, board).revealed.isNotEmpty())
        return boardOnScreen() to prefs.getString("progress:$dayKey", null)
    }

    private fun ComposeUiTest.assertRestored(before: Pair<Map<String, String>, String?>) {
        await("wheel")
        assertEquals("Visible wheel and grid including the player's revealed letter", before.first, boardOnScreen())
        assertEquals("Saved board progress payload", before.second, prefs.getString("progress:$dayKey", null))
    }

    private fun ComposeUiTest.tag(name: String) = onNodeWithTag(name, useUnmergedTree = true)
    private fun ComposeUiTest.exists(name: String) =
        onAllNodesWithTag(name, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.await(name: String) =
        waitUntilAtLeastOneExists(hasTestTag(name), timeoutMillis = 10_000, useUnmergedTree = true)

    private fun ComposeUiTest.tap(name: String) {
        await(name)
        val node = tag(name)
        if (hasAnyAncestor(hasScrollAction()).matches(node.fetchSemanticsNode())) {
            node.performScrollTo()
        }
        node.performTouchInput { click() }
        waitForIdle()
    }

    private fun ComposeUiTest.openMenu() {
        val menu = tag("game-menu").assertExists("Playable mode is missing game-menu").assertIsDisplayed()
        menu.assert(hasContentDescription("Menu"))
        val control = menu.fetchSemanticsNode().boundsInRoot
        val wheel = tag("wheel").fetchSemanticsNode().boundsInRoot
        assertTrue("Menu is above and to the right of the wheel", control.center.y < wheel.top && control.center.x > wheel.center.x)
        menu.performTouchInput { click() }
        waitForIdle()
        listOf("menu-continue" to "Continue", "menu-restart" to "Start over", "menu-home" to "Main menu")
            .forEach { (name, label) ->
                val button = hasTestTag(name)
                onNode(hasText(label) and (button or hasAnyAncestor(button)), useUnmergedTree = true).assertIsDisplayed()
            }
    }

    private fun ComposeUiTest.tapScrim() {
        onNode(isRoot() and hasAnyDescendant(hasTestTag("menu-continue")), useUnmergedTree = true)
            .performTouchInput { click(Offset(center.x, height * .12f)) }
        waitForIdle()
    }

    private fun ComposeUiTest.closedMenu() {
        for (button in listOf("menu-continue", "menu-restart", "menu-home")) tag(button).assertDoesNotExist()
        await("wheel")
    }

    private fun ComposeUiTest.back(activity: ActivityScenario<MainActivity>) {
        activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitForIdle()
    }

    private fun composeView(activity: ActivityScenario<MainActivity>): android.view.View {
        lateinit var view: android.view.View
        activity.onActivity { host ->
            val root = host.findViewById<android.view.ViewGroup>(android.R.id.content)
            view = (root.getChildAt(0) as android.view.ViewGroup).getChildAt(0)
        }
        return view
    }

    private fun ComposeUiTest.awaitDailyStatus(status: String) =
        waitUntilAtLeastOneExists(hasText(status) and hasAnyAncestor(hasTestTag("daily-card")),
            timeoutMillis = 10_000, useUnmergedTree = true)

    private fun ComposeUiTest.boardOnScreen(): Map<String, String> =
        onAllNodes(SemanticsMatcher("grid cells and wheel letters") {
            val name = it.config.getOrNull(SemanticsProperties.TestTag).orEmpty()
            name.startsWith("cell:") || name.startsWith("letter:")
        }, useUnmergedTree = true).fetchSemanticsNodes().associate {
            it.config[SemanticsProperties.TestTag] to
                it.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("") { label -> label.text }
        }.also { cells -> assertTrue("Playable grid and wheel", cells.keys.any { it.startsWith("cell:") } &&
            cells.keys.any { it.startsWith("letter:") }) }

    private fun ComposeUiTest.assertCells(revealed: Set<Cell>) {
        val grid = boardOnScreen().filterKeys { it.startsWith("cell:") }
        assertEquals("Revealed grid cells", revealed.map { "cell:${it.r}:${it.c}" }.toSet(),
            grid.filterValues { it.isNotEmpty() }.keys)
    }

    private fun ComposeUiTest.hp(): Float {
        await("hp")
        return tag("hp").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
    }

    private fun ComposeUiTest.assertDisplayedScore(score: Int) {
        waitUntilAtLeastOneExists(hasTestTag("score") and hasText(score.toString()),
            timeoutMillis = 10_000, useUnmergedTree = true)
    }

    private fun ComposeUiTest.advanceClocks(milliseconds: Long) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(milliseconds))
        shadowOf(Looper.getMainLooper()).idleFor(300, TimeUnit.MILLISECONDS)
        mainClock.advanceTimeBy(320)
        waitForIdle()
    }
}

@Implements(AudioTrack::class)
class F55AudioTrackShadow : ShadowAudioTrack() {
    @RealObject private lateinit var track: AudioTrack

    // Robolectric 4.18.1 has no PCM16 short-array writer. Leave the Java state transitions intact.
    @Suppress("UNUSED_PARAMETER", "FunctionName")
    @Implementation
    protected fun native_write_short(data: ShortArray, offset: Int, size: Int, format: Int, blocking: Boolean) = size

    @Implementation
    override fun play() {
        super.play()
        plays.add(track)
    }

    companion object {
        val plays = java.util.concurrent.CopyOnWriteArrayList<AudioTrack>()
    }
}
