package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Insets
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import androidx.activity.ComponentActivity
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.MainActivity
import com.miklushov.wordwisp.PROGRESS_PREFS
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F158OverlayTest {
    private val stamp = Stamp(1000L, 1000L, 42)
    private val originalSeed = 60L
    private val route = "endless:MEDIUM:0"

    @Test fun backFromBonusDefinitionReturnsToTheList() = f101Window { prefs ->
        val host = requireNotNull(activity)
        val engine = host.assets.readEngine("en")
        val store = ProgressStore(prefs)
        val level = Level(Tier.MEDIUM, "stone", "stone",
            listOf(Placed("note", 0, 0, 0), Placed("net", 0, 0, 1)),
            emptyList(), emptyList(), 0.0, 0, 0)
        store.rememberLevel(route, level)
        setContent { App(engine, prefs, { launchDate }) }
        f101Tap("mode:endless")
        await("wheel")
        motionTrace("tone")
        f101Tap("bonus words")
        val word = onNodeWithText("TONE", useUnmergedTree = true)
        word.assertHasClickAction().performTouchInput { click() }
        await("definition")
        runOnUiThread { host.onBackPressedDispatcher.onBackPressed() }
        waitForIdle()
        motionTag("definition").assertDoesNotExist()
        assertEquals(route, store.activeRoute())
        word.assertIsDisplayed()
    }

    // Recreation must discard the old card geometry and allow reopening the bonus definition.
    @Test fun recreatedBonusCardCanBeOpenedAgain() = runEmptyComposeUiTest {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)
        check(prefs.edit().clear().putString(LANGUAGE_KEY, "en").currentTestInstall().commit())
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            await("mode:endless")
            ProgressStore(prefs).rememberLevel(route, Level(Tier.MEDIUM, "stone", "stone",
                listOf(Placed("note", 0, 0, 0), Placed("net", 0, 0, 1)),
                emptyList(), emptyList(), 0.0, 0, 0))
            f101Tap("mode:endless")
            await("wheel")
            motionTrace("tone")
            f101Tap("bonus words")
            f101Tap("bonus-word")
            waitForDefinition("tone")
            runOnUiThread { controller.recreate() }
            await("wheel")
            motionTag("definition").assertDoesNotExist()
            if (!motionTagExists("bonus-word")) f101Tap("bonus words")
            f101Tap("bonus-word")
            waitForDefinition("tone")
        }
    }

    // A failed Play again save must not strand the player on a disabled result or an error page.
    @Test fun failedSaveKeepsResult() = f101Window { prefs ->
        val engine = requireNotNull(activity).assets.readEngine("en")
        val ended = BloomRun.start(engine, originalSeed, stamp.wall).advance(stamp.wall + 300_000)
        checkNotNull(runBlocking { ProgressStore(prefs).saveBloom(BloomSave(ended, stamp), false, null) })
        val rejected = AtomicInteger()
        val once = object : SharedPreferences by prefs {
            override fun edit(): SharedPreferences.Editor {
                val edit = prefs.edit()
                return object : SharedPreferences.Editor by edit {
                    override fun remove(key: String) = apply { edit.remove(key) }
                    override fun commit() = edit.commit() && !rejected.compareAndSet(0, 1)
                }
            }
        }
        val store = ProgressStore(once)
        setContent { BloomScreen(engine, store, { stamp.wall }, { stamp.mono }, { stamp.boot }, {}, {}) }
        await("bloom-result")
        f101Tap("bloom-again")
        waitUntil("Rejected the fresh run", 5_000) { rejected.get() == 1 }
        mainClock.advanceTimeBy(1_000)
        motionTag("bloom-result").assertIsDisplayed()
        motionTag("bloom-unavailable").assertDoesNotExist()
        assertEquals(originalSeed, runBlocking { store.bloom() }?.run?.seed)
        f101Tap("bloom-again")
        await("wheel")
        assertNotEquals(originalSeed, runBlocking { checkNotNull(store.bloom()).run.seed })
    }

    // Play again must leave intermediate frames between the result and the next wheel.
    @Test fun playAgainFadesTheResult() = replay(1f)

    // With animations removed, Play again must still fade the result over several frames.
    @Test fun playAgainFadesTheResultWithAnimationsRemoved() = replay(0f)

    @Test fun backDuringReplayFadeMustNotDiscardTheFreshRun() = replay(1f, backDuringFade = true)

    private fun replay(scale: Float, backDuringFade: Boolean = false) = f101Window(motionScale = scale) { prefs ->
        val store = ProgressStore(prefs)
        val engine = requireNotNull(activity).assets.readEngine("en")
        val ended = BloomRun.start(engine, originalSeed, stamp.wall).advance(stamp.wall + 300_000)
        check(ended.ended != null)
        store.openBoard("bloom")
        checkNotNull(runBlocking { store.saveBloom(BloomSave(ended, stamp), false, null) })
        setContent { App(engine, prefs, { launchDate }, { stamp.wall }, { stamp.mono }, { stamp.boot }) }
        await("bloom-result")
        fun alpha(): Float {
            val page = onAllNodes(hasTestTag("bloom-result"), useUnmergedTree = true)
                .fetchSemanticsNodes().singleOrNull() ?: return 0f
            return runOnUiThread { page.computeEffectiveAlpha() }
        }
        assertEquals(1f, alpha(), .001f)
        mainClock.autoAdvance = false
        try {
            motionTag("bloom-again").performClick()
            mainClock.advanceTimeByFrame()
            val first = alpha()
            waitUntil("Fresh run saved", 10_000) {
                // The run comes back from its own thread through the stopped clock: serve it without passing time.
                mainClock.advanceTimeBy(0, ignoreFrameDuration = true)
                runBlocking { store.bloom() }?.run?.seed?.let { it != originalSeed } == true
            }
            if (backDuringFade) {
                repeat(20) {
                    mainClock.advanceTimeByFrame()
                    val opacity = alpha()
                    if (opacity > 0f && opacity < 1f) {
                        runOnUiThread { requireNotNull(activity).onBackPressedDispatcher.onBackPressed() }
                        mainClock.advanceTimeBy(800)
                        motionTag("wheel").assertExists("Back at alpha=$opacity lost the fresh board, home=${motionTagExists("home-screen")}, saved=${runBlocking { store.bloom() }?.run?.seed}")
                        return@f101Window
                    }
                }
                fail("No intermediate fade frame")
            }
            val frames = listOf(first) + List(20) {
                mainClock.advanceTimeByFrame()
                alpha()
            }
            assertTrue("Expected a gradual result fade, alpha=$frames",
                frames.filter { it > 0f && it < 1f }.distinct().size >= 2 &&
                    frames.zipWithNext().all { (a, b) -> b <= a })
            motionTag("bloom-result").assertDoesNotExist()
        } finally {
            mainClock.autoAdvance = true
        }
        await("wheel")
    }

    @Test fun bloomKeepsDrainingAndRecordsExpiryOnceWhileMenuOpen() = f101Window { prefs ->
        val mono = mutableLongStateOf(stamp.mono)
        val store = bloom(prefs, mono, hp = .10)
        fun hp() = motionTag("hp").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
        val before = hp()
        runOnUiThread { mono.longValue += 9_000 }
        waitUntil("HP drains under the mounted menu", 5_000) { hp() < before }
        motionTag("menu-continue").assertIsDisplayed()
        runOnUiThread { mono.longValue += 31_000 }
        waitUntil("HP expiry is recorded under the mounted menu", 5_000) { store.bloomScores().isNotEmpty() }
        motionTag("menu-continue").assertIsDisplayed()
        f101Tap("menu-continue")
        await("bloom-result")
        assertEquals(listOf(175), store.bloomScores().map { it.score })
    }

    @Test fun bloomRecordsExpiryOnceWhileMenuFades() = f101Window { prefs ->
        val mono = mutableLongStateOf(stamp.mono)
        val store = bloom(prefs, mono, hp = .10)
        mainClock.autoAdvance = false
        try {
            motionTag("menu-continue").performClick()
            mainClock.advanceTimeBy(48)
            motionTag("menu-continue").assertExists()
            runOnUiThread { mono.longValue += 40_000 }
            mainClock.advanceTimeBy(48)
            waitUntil("HP expiry recorded before the fade ends", 5_000) { store.bloomScores().isNotEmpty() }
            motionTag("menu-continue").assertExists()
        } finally {
            mainClock.autoAdvance = true
        }
        await("bloom-result")
        assertEquals(listOf(175), store.bloomScores().map { it.score })
    }

    @Test fun stoppingWhileTheMenuIsOpenRecordsAnExpiredRunOnce() = runEmptyComposeUiTest {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences("f158-stop", android.content.Context.MODE_PRIVATE)
        val engine = app.assets.readEngine("en")
        val store = ProgressStore(prefs)
        val run = BloomRun.start(engine, originalSeed, stamp.wall).copy(hp = .10, score = 175)
        val mono = mutableLongStateOf(stamp.mono)
        checkNotNull(runBlocking { store.saveBloom(BloomSave(run, stamp), false, null) })
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { host ->
                host.setContent {
                    BloomScreen(engine, store, { stamp.wall }, { mono.longValue }, { stamp.boot }, {}, {})
                }
            }
            await("hp")
            f101Tap("game-menu")
            scenario.onActivity { mono.longValue += 40_000 }
            scenario.moveToState(Lifecycle.State.CREATED)
            waitUntil("App stop records the expired run", 5_000) { store.bloomScores().isNotEmpty() }
            scenario.moveToState(Lifecycle.State.RESUMED)
            waitForIdle()
            assertEquals(listOf(175), store.bloomScores().map { it.score })
        }
    }

    @Test fun bloomRejectsKeyboardAndDpadFocusDuringMenuAndExit() = f101Window { prefs ->
        bloom(prefs, mutableLongStateOf(stamp.mono))
        val host = requireNotNull(activity)
        val covered = listOf("shuffle", "bonus words", "game-menu")
        fun checkFocus() {
            repeat(8) {
                for (key in listOf(KeyEvent.KEYCODE_TAB, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT)) {
                    runOnUiThread {
                        host.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
                        host.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
                    }
                    for (tag in covered) {
                        val node = motionTag(tag).fetchSemanticsNode()
                        assertFalse("Key $key sent focus behind the menu to $tag",
                            node.config.getOrNull(SemanticsProperties.Focused) == true)
                    }
                }
            }
        }
        checkFocus()
        mainClock.autoAdvance = false
        try {
            runOnUiThread { host.onBackPressedDispatcher.onBackPressed() }
            mainClock.advanceTimeBy(48)
            motionTag("menu-continue").assertExists()
            checkFocus()
        } finally {
            mainClock.autoAdvance = true
        }
    }

    @Test fun failedScoreWriteCannotBeFollowedByReplacingTheOldRun() = f101Window { prefs ->
        val rejected = AtomicInteger()
        val failures = object : SharedPreferences by prefs {
            override fun edit(): SharedPreferences.Editor {
                val edit = prefs.edit()
                return object : SharedPreferences.Editor by edit {
                    var score = false

                    override fun remove(key: String): SharedPreferences.Editor = apply { edit.remove(key) }

                    override fun putString(key: String, value: String?): SharedPreferences.Editor {
                        if (key == "bloom-top" && value != null) score = true
                        edit.putString(key, value)
                        return this
                    }

                    override fun commit(): Boolean {
                        if (!score) return edit.commit()
                        rejected.incrementAndGet()
                        return false
                    }
                }
            }
        }
        val store = bloom(failures, mutableLongStateOf(stamp.mono))
        f101Tap("menu-restart")
        waitUntil("Injected score commit failure", 5_000) { rejected.get() > 0 }
        // Allow a fresh HP bearing board to appear or the app to explicitly report a write failure.
        waitUntil("Restart settles after rejected score write", 5_000) {
            runBlocking { store.bloom() }?.run?.seed != originalSeed || motionTagExists("bloom-unavailable")
        }
        val saved = runBlocking { store.bloom() }?.run
        assertTrue("Score commit was rejected, but saved seed is ${saved?.seed} and scores are ${store.bloomScores()}",
            saved?.seed == originalSeed || store.bloomScores().count { it.score == 175 } == 1)
    }

    @Test fun englishNormalFrames() = render(F101Window(390, 844, 1f, "en"))
    @Test fun russianNormalFrames() = render(F101Window(390, 844, 1f, "ru"))
    @Test fun englishLargeTextFrames() = render(F101Window(320, 640, 2f, "en"))
    @Test fun russianLargeTextFrames() = render(F101Window(320, 640, 2f, "ru"))

    private fun render(window: F101Window) = f101Window(window) { prefs ->
        val host = requireNotNull(activity)
        val engine = host.assets.readEngine(window.language)
        val store = ProgressStore(prefs, window.language)
        val run = BloomRun.start(engine, originalSeed, stamp.wall)
        checkNotNull(runBlocking { store.saveBloom(BloomSave(run, stamp), false, null) })
        lateinit var view: View
        runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
        setContent {
            val current = LocalView.current
            SideEffect { view = current }
            App(engine, prefs, { launchDate }, { stamp.wall }, { stamp.mono }, { stamp.boot })
        }
        waitForIdle()
        runOnUiThread {
            val status = WindowInsets.Type.statusBars()
            val navigation = WindowInsets.Type.navigationBars()
            view.dispatchApplyWindowInsets(WindowInsets.Builder()
                .setInsets(status, Insets.of(0, 28, 0, 0))
                .setInsets(navigation, Insets.of(0, 0, 0, 24))
                .setVisible(status or navigation, true).build())
        }
        val tag = "${window.language}-${window.width}x${window.height}-${window.font}"
        val f158 = generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { it.name == "f158" }
        fun frame(mode: String, phase: String) {
            val image = runOnUiThread {
                Bitmap.createBitmap(window.width, window.height, Bitmap.Config.ARGB_8888).also {
                    host.window.decorView.draw(android.graphics.Canvas(it))
                }
            }
            assertEquals(window.width, image.width)
            assertEquals(window.height, image.height)
            if (f158 != null) {
                val dir = File(f158, "frames")
                check(dir.isDirectory || dir.mkdirs())
                File(dir, "$tag-$mode-$phase.png").outputStream().use {
                    check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            }
        }
        fun exitFrame(mode: String, panel: SemanticsMatcher) {
            mainClock.autoAdvance = false
            try {
                runOnUiThread { host.onBackPressedDispatcher.onBackPressed() }
                repeat(16) {
                    mainClock.advanceTimeByFrame()
                    val node = onAllNodes(panel, useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()
                    if (node != null && runOnUiThread { node.computeEffectiveAlpha() in .15f..0.85f }) {
                        frame(mode, "exit")
                        return
                    }
                }
                error("No partially faded $mode overlay was available to render")
            } finally {
                mainClock.autoAdvance = true
            }
        }
        for (mode in listOf("endless", "bloom")) {
            f101Tap("mode:$mode")
            await("wheel")
            frame(mode, "board")
            mainClock.autoAdvance = false
            try {
                motionTag("game-menu").performClick()
                mainClock.advanceTimeBy(80)
                frame(mode, "enter")
            } finally {
                mainClock.autoAdvance = true
            }
            waitForIdle()
            frame(mode, "open")
            for (action in listOf("menu-home", "menu-restart", "menu-continue")) {
                val bounds = f101Target(action, scroll = false)
                assertTrue("$action must be inside the system bars: $bounds",
                    bounds.top >= 28f && bounds.bottom <= window.height - 24f)
            }
            exitFrame(mode, hasTestTag("menu-continue"))
            waitForIdle()
            motionTag("menu-continue").assertDoesNotExist()
            if (mode == "endless") {
                f101Tap("bonus words")
                frame("bonus", "open")
                val caption = if (window.language == "ru") "Бонусные слова" else "Bonus words"
                exitFrame("bonus", hasText(caption))
                waitForIdle()
            }
            runOnUiThread { host.onBackPressedDispatcher.onBackPressed() }
            await("home-screen")
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.bloom(
        prefs: SharedPreferences, mono: androidx.compose.runtime.MutableLongState, hp: Double = .5,
    ): ProgressStore {
        val host = requireNotNull(activity)
        val store = ProgressStore(prefs)
        val engine = host.assets.readEngine("en")
        val run = BloomRun.start(engine, originalSeed, stamp.wall).copy(hp = hp, score = 175)
        checkNotNull(runBlocking { store.saveBloom(BloomSave(run, stamp), false, null) })
        setContent { App(engine, prefs, { launchDate }, { stamp.wall }, { mono.longValue }, { stamp.boot }) }
        f101Tap("mode:bloom")
        await("hp")
        f101Tap("game-menu")
        return store
    }

    private fun ComposeUiTest.await(tag: String) {
        waitUntilAtLeastOneExists(hasTestTag(tag), 10_000, useUnmergedTree = true)
        waitForIdle()
    }
}
