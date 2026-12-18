package com.miklushov.wordwisp.ui

import com.miklushov.wordwisp.engine.Tier
import android.content.Context
import android.media.AudioTrack
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.*
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAudioTrack
import org.robolectric.shadows.ShadowPausedSystemClock
import org.robolectric.shadows.ShadowSystem

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
class F60SessionVerifyTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)
    private val bloomPrefs get() = app.getSharedPreferences("wordwisp-bloom", Context.MODE_PRIVATE)
    private val today = launchDate.plusDays(1)
    private val store get() = ProgressStore(prefs, "en", bloomPrefs)

    @Before fun setup() {
        setWall(today.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
        check(Settings.Global.putInt(app.contentResolver, Settings.Global.BOOT_COUNT, 42))
        check(prefs.edit().putBoolean("yo", false).putString(LANGUAGE_KEY, "en").putBoolean("tutorial-done", true)
            .putBoolean("sound", false).putBoolean("haptics", false).putLong(ENDLESS_SALT_KEY, 60L).commit())
    }

    @Test fun restartDoesNotShowLoadingForAnyFrame() = runEmptyComposeUiTest {
        ActivityScenario.launch(MainActivity::class.java).use {
            await("home-screen")
            seedBloom()
            tap("mode:bloom")
            await("hp")
            tap("game-menu")
            await("menu-restart")
            mainClock.autoAdvance = false
            try {
                motionTag("menu-restart").performClick()
                var loadingFrames = 0
                repeat(45) {
                    mainClock.advanceTimeByFrame()
                    if (motionTagExists("loading")) loadingFrames++
                }
                assertEquals("Bloom Start over should transition between boards without Loading", 0, loadingFrames)
            } finally {
                mainClock.autoAdvance = true
            }
            await("hp")
        }
    }

    @Test fun restartStillRunsIfHpExpiresDuringTheMenuExit() = actionDuringExpiry("menu-restart", "hp")
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun homeStillRunsIfHpExpiresDuringTheMenuExit() = runEmptyComposeUiTest {
        ActivityScenario.launch(MainActivity::class.java).use {
            val fixture = openBloomMenuNearExpiry()
            val tile = motionTag("menu-continue").fetchSemanticsNode().boundsInRoot
            val root = onRoot()
            val x = (tile.left + tile.width / 4).toInt()
            val y = (tile.top + tile.height / 4).toInt()
            fun pixel(): Color = root.captureToImage().toPixelMap()[x, y]
            fun distance(a: Color, b: Color) =
                kotlin.math.abs(a.red - b.red) + kotlin.math.abs(a.green - b.green) + kotlin.math.abs(a.blue - b.blue)
            val open = pixel()
            val frames = mutableListOf<Color>()
            val snapshots = mutableListOf<Boolean>()
            mainClock.autoAdvance = false
            try {
                motionTag("menu-home").performClick()
                repeat(18) { frame ->
                    mainClock.advanceTimeByFrame()
                    snapshots += motionTagExists("page-snapshot")
                    frames += pixel()
                    if (frame == 3) {
                        assertTrue("The page snapshot must still be fading when HP expires", snapshots.last())
                        SystemClock.sleep(40_000)
                    }
                }
            } finally {
                mainClock.autoAdvance = true
            }
            await("home-screen")
            val settled = pixel()
            val fullChange = distance(open, settled)
            assertTrue("The sample must distinguish the sheet from Home", fullChange > .08f)
            assertTrue("The outgoing picture must keep the sheet in the first frame and fade it before disappearing. " +
                "Snapshot frames=$snapshots, color distance from open=${frames.map { distance(it, open) }}",
                snapshots.first() && distance(frames.first(), open) < fullChange * .35f &&
                    frames.zip(snapshots).any { (color, snapshot) ->
                        snapshot && distance(color, open) > fullChange * .25f &&
                            distance(color, settled) > fullChange * .15f
                    } && !snapshots.last())
            assertEquals("The off-page run is settled when Bloom next opens", emptyList<BloomScore>(), store.bloomScores())
            reopenExpiredBloom(fixture)
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            await("home-screen")
            assertEquals("Cold start must not duplicate the score recorded by reopening",
                listOf(BloomScore(175, today.toString())), store.bloomScores())
        }
    }

    @Test fun coldStartRecordsBloomExpiryAfterMainMenuExactlyOnce() = runEmptyComposeUiTest {
        val fixture = ActivityScenario.launch(MainActivity::class.java).use {
            val live = openBloomMenuNearExpiry()
            tap("menu-home")
            await("home-screen")
            SystemClock.sleep(40_000)
            assertEquals(emptyList<BloomScore>(), store.bloomScores())
            live
        }
        repeat(2) {
            ActivityScenario.launch(MainActivity::class.java).use {
                await("home-screen")
                assertEquals(listOf(BloomScore(fixture.run.score, today.toString())), store.bloomScores())
                assertNull("Cold start consumes the old run", runBlocking { store.bloom() })
            }
        }
    }

    @Test fun bloomAccountsForTimeOnHomeAndRecordsExpiryOnReopen() = runEmptyComposeUiTest {
        ActivityScenario.launch(MainActivity::class.java).use {
            val fixture = openBloomMenuNearExpiry()
            tap("menu-home")
            await("home-screen")
            SystemClock.sleep(10_000)
            tap("mode:bloom")
            await("hp")
            val hp = motionTag("hp").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
            assertTrue("The first 10 seconds off-page must reduce HP from 10% to about 7%, got $hp", hp in 0.05f..0.08f)
            tap("game-menu")
            tap("menu-home")
            await("home-screen")
            SystemClock.sleep(30_000)
            assertEquals(emptyList<BloomScore>(), store.bloomScores())
            reopenExpiredBloom(fixture)
        }
    }

    private fun ComposeUiTest.openBloomMenuNearExpiry(): BloomSave {
        await("home-screen")
        val fixture = save(hp = .10)
        checkNotNull(runBlocking { store.saveBloom(fixture, false, null) })
        tap("mode:bloom")
        await("hp")
        tap("game-menu")
        return fixture
    }

    private fun ComposeUiTest.reopenExpiredBloom(fixture: BloomSave) {
        tap("mode:bloom")
        await("bloom-result")
        val ended = requireNotNull(runBlocking { store.bloom() }?.run)
        assertEquals(fixture.run.seed, ended.seed)
        assertNotNull("The original run expired off-page", ended.ended)
        assertEquals(listOf(BloomScore(fixture.run.score, today.toString())), store.bloomScores())
    }

    private fun actionDuringExpiry(action: String, target: String) = runAndroidComposeUiTest<ComponentActivity> {
        val engine = app.assets.readEngine("en")
        val fixture = save(hp = .10)
        checkNotNull(runBlocking { store.saveBloom(fixture, false, null) })
        val mono = mutableLongStateOf(fixture.stamp.mono)
        setContent {
            App(engine, prefs, { today }, { fixture.stamp.wall }, { mono.longValue }, { fixture.stamp.boot })
        }
        tap("mode:bloom")
        await("hp")
        val outgoingHp = motionTag("hp").fetchSemanticsNode().id
        tap("game-menu")
        mainClock.autoAdvance = false
        try {
            motionTag(action).performClick()
            mainClock.advanceTimeBy(48)
            motionTag("menu-continue").assertExists()
            runOnUiThread { mono.longValue += 40_000 }
            mainClock.advanceTimeBy(48)
            waitUntil(timeoutMillis = 5_000) { store.bloomScores().isNotEmpty() }
            mainClock.advanceTimeBy(80)
        } finally {
            mainClock.autoAdvance = true
        }
        if (target == "hp") {
            waitUntil("A fresh Bloom run is saved and displayed", timeoutMillis = 10_000) {
                val run = runBlocking { store.bloom() }?.run
                run != null && run.seed != fixture.run.seed && run.ended == null &&
                    onAllNodesWithTag("hp", useUnmergedTree = true).fetchSemanticsNodes().any { it.id != outgoingHp }
            }
            assertNotEquals(fixture.run.seed, runBlocking { store.bloom()?.run?.seed })
        } else {
            waitUntil(timeoutMillis = 10_000) {
                motionTagExists(target) || motionTagExists("bloom-result")
            }
        }
        motionTag(target).assertExists("The accepted $action should finish even if HP hits zero during its exit")
        assertEquals(listOf(BloomScore(175, today.toString())), store.bloomScores())
    }

    @Test
    @Config(shadows = [F60AudioTrackShadow::class])
    fun openingTheMenuAfterResumePlaysSoundWhileTheNewBankPrepares() = runEmptyComposeUiTest {
        check(prefs.edit().putBoolean("sound", true).commit())
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            tap("daily")
            await("wheel")
            waitUntil(timeoutMillis = 10_000) {
                motionTag("shuffle").performClick()
                F60AudioTrackShadow.plays.get() > 0
            }
            val preparing = CountDownLatch(1)
            val release = CountDownLatch(1)
            try {
                activity.moveToState(Lifecycle.State.CREATED)
                F60AudioTrackShadow.preparation = preparing to release
                activity.moveToState(Lifecycle.State.RESUMED)
                waitUntil(timeoutMillis = 10_000) { preparing.count == 0L }
                val previous = F60AudioTrackShadow.plays.get()
                tap("game-menu")
                await("menu-continue")
                assertTrue("The first menu open after resume dropped its sound while rebuilding AudioTracks",
                    F60AudioTrackShadow.plays.get() > previous)
            } finally {
                F60AudioTrackShadow.preparation = null
                release.countDown()
            }
        }
    }

    @Test fun closingDuringEntranceStillAnimatesTheSheetOut() = runEmptyComposeUiTest {
        ActivityScenario.launch(MainActivity::class.java).use {
            tap("daily")
            await("wheel")
            mainClock.autoAdvance = false
            try {
                motionTag("game-menu").performClick()
                mainClock.advanceTimeBy(64)
                motionTag("menu-continue").assertExists()
                motionTag("menu-continue").performClick()
                mainClock.advanceTimeByFrame()
                assertTrue("Dismissing an entering sheet should leave it visible during its exit",
                    motionTagExists("menu-continue"))
                mainClock.advanceTimeBy(240)
                motionTag("menu-continue").assertDoesNotExist()
            } finally {
                mainClock.autoAdvance = true
            }
        }
    }

    @Test fun anExpiredRunIsInStatsBeforeReenteringBloom() = runEmptyComposeUiTest {
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            await("home-screen")
            seedBloom(hp = .10)
            tap("mode:bloom")
            await("hp")
            tap("game-menu")
            tap("menu-home")
            await("home-screen")
            SystemClock.sleep(40_000)
            tap("stats")
            await("stats-screen")
            val scoresInStats = store.bloomScores()
            activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            await("home-screen")
            tap("mode:bloom")
            await("bloom-result")
            val expected = listOf(BloomScore(175, today.toString()))
            assertEquals("Reopening records the expired run exactly once", expected, store.bloomScores())
            assertEquals("Stats opened after off-screen HP expiry should already include the run",
                expected, scoresInStats)
        }
    }

    @Test fun coldStartDoesNotLoseAnImplicitReturningLanguage() = runEmptyComposeUiTest {
        check(prefs.edit().remove(LANGUAGE_KEY).putString("active-board", "bloom").commit())
        ActivityScenario.launch(MainActivity::class.java).use {
            waitUntil(timeoutMillis = 10_000) { motionTagExists("home-screen") || motionTagExists("language-picker") }
            motionTag("home-screen").assertExists("A returning English player should land on Home")
        }
    }

    @Test fun coldStartReturnsWhileAnOlderBloomWriteIsStillPending() {
        val prepared = save()
        val writing = CountDownLatch(1)
        val entered = CountDownLatch(1)
        val returned = CountDownLatch(1)
        val release = CountDownLatch(1)
        val writer = FutureTask {
            runBlocking {
                store.saveBloom(prepared, false) {
                    writing.countDown()
                    check(release.await(10, SECONDS))
                }
            }
        }
        val observation = FutureTask {
            try {
                check(entered.await(10, SECONDS))
                returned.await(1, SECONDS)
            } finally {
                release.countDown()
            }
        }
        Thread(writer, "f60-pending-bloom-write").start()
        Thread(observation, "f60-startup-observer").start()
        try {
            check(writing.await(10, SECONDS))
            val controller = Robolectric.buildActivity(MainActivity::class.java)
            entered.countDown()
            controller.create()
            returned.countDown()
            controller.destroy()
            assertTrue("onCreate waited over one second for an older Bloom write",
                observation.get(10, SECONDS))
        } finally {
            release.countDown()
            writer.get(10, SECONDS)
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun englishHudAt320dp() = checkHud("en")
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun russianHudAt320dp() = checkHud("ru")

    private fun checkHud(language: String) {
        val qualifiers = RuntimeEnvironment.getQualifiers()
        val fontScale = RuntimeEnvironment.getFontScale()
        val problems = mutableListOf<String>()
        val board = app.assets.readEngine(language).daily(Tier.MEDIUM, 1)
        val shape = board.words.flatMap(Placed::cells).toSet()
        val custom = "custom:${ShareCode.encode(shape, seed = 60, language = language)}"
        val gameStore = ProgressStore(prefs, language, bloomPrefs)
        check(prefs.edit().putString(LANGUAGE_KEY, language).commit())
        gameStore.rememberLevel(custom, board)
        gameStore.rememberLevel("endless:MEDIUM:0", board)
        val routes = listOf("daily" to "daily:1", "endless" to "endless:MEDIUM:0",
            "custom" to custom, "bloom" to "bloom")
        try {
            RuntimeEnvironment.setQualifiers("en-rUS-w320dp-h640dp-port-notnight-mdpi")
            for (scale in listOf(1.3f, 2f)) {
                RuntimeEnvironment.setFontScale(scale)
                runEmptyComposeUiTest {
                    for ((mode, route) in routes) {
                        gameStore.openBoard(route)
                        restoreActivityWithSeededRoute().use { activity ->
                            await("wheel")
                            assertEquals(320, activity.get().window.decorView.width)
                            assertEquals(scale, activity.get().resources.configuration.fontScale, .001f)
                            if (mode == "bloom") await("hp")
                            val issue = hudIssues(mode)
                            problems += issue.map { "$language 320dp at ${scale}x $mode: $it" }
                        }
                    }
                }
            }
        } finally {
            RuntimeEnvironment.setQualifiers(qualifiers)
            RuntimeEnvironment.setFontScale(fontScale)
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    private fun ComposeUiTest.hudIssues(mode: String): List<String> {
        val menu = motionTag("game-menu").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val count = hasText("0/", substring = true)
        val hud = if (mode == "bloom") hasTestTag("hp") or hasTestTag("stage") or hasTestTag("score")
        else count
        val matches = onAllNodes(hud and hasAnyAncestor(hasTestTag("game")), useUnmergedTree = true)
        val nodes = matches.fetchSemanticsNodes()
        if (mode == "bloom") {
            assertEquals("Bloom HUD should contain HP, stage and score", 3, nodes.size)
        } else {
            assertTrue("Expected a word counter in the $mode HUD", nodes.any(count::matches))
        }
        return buildList {
            if (onAllNodes(gameCaption, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()) {
                add("unexpected in-game caption")
            }
            for ((index, node) in nodes.withIndex()) {
                val bounds = node.boundsInRoot
                val layouts = mutableListOf<TextLayoutResult>()
                if (node.config.contains(SemanticsActions.GetTextLayoutResult)) {
                    matches[index].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                }
                val label = layouts.firstOrNull()?.layoutInput?.text?.text ?: "HP bar"
                if (menu.overlaps(bounds)) add("$label overlaps menu: $bounds vs $menu")
                if (bounds.width + 1 < node.size.width || bounds.height + 1 < node.size.height ||
                    bounds.width <= 0 || bounds.height <= 0) add("$label is clipped: $bounds / ${node.size}")
                for (layout in layouts) {
                    val input = layout.layoutInput
                    val measure = TextMeasurer(input.fontFamilyResolver, input.defaultLocaleList,
                        input.density, input.layoutDirection)
                    val intrinsic = measure.measure(input.text, input.style, softWrap = false, maxLines = 1).size
                    if (layout.size.width + 1 < intrinsic.width || layout.size.height + 1 < intrinsic.height) {
                        add("'$label' receives ${layout.size} but needs $intrinsic")
                    }
                }
            }
        }
    }

    @Test fun solvedDailyStillOpensResultAfterColdStartInBothLanguages() = runEmptyComposeUiTest {
        for (language in listOf("en", "ru")) {
            check(prefs.edit().putString(LANGUAGE_KEY, language).commit())
            val gameStore = ProgressStore(prefs, language, bloomPrefs)
            val board = app.assets.readEngine(language).daily(Tier.MEDIUM, 1)
            ActivityScenario.launch(MainActivity::class.java).use {
                tap("daily")
                await("wheel")
                board.words.forEach {
                    motionTrace(it.word)
                    waitForIdle()
                }
                await("result")
            }
            val result = requireNotNull(gameStore.result(dailyKey(1, Tier.MEDIUM)))
            val history = gameStore.history()
            val progress = gameStore.progress(dailyKey(1, Tier.MEDIUM), board)
            assertEquals(1, history.first.completed)
            ActivityScenario.launch(MainActivity::class.java).use {
                await("home-screen")
                tap("daily")
                await("result")
                assertEquals(result, gameStore.result(dailyKey(1, Tier.MEDIUM)))
                assertEquals(history, gameStore.history())
                assertEquals(progress, gameStore.progress(dailyKey(1, Tier.MEDIUM), board))
            }
        }
    }

    @Test fun coldStartRecordsAtMonotonicDeathAfterDeepSleep() = runEmptyComposeUiTest {
        val zone = ZoneId.systemDefault()
        val midnight = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        setWall(midnight - 4_000)
        val fixture = save(hp = .02, wall = midnight - 4_000)
        checkNotNull(runBlocking { store.saveBloom(fixture, false, null) })
        val uptime = SystemClock.uptimeMillis()
        val elapsed = SystemClock.elapsedRealtime()
        ShadowPausedSystemClock::class.java.getDeclaredMethod("deepSleep", Long::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(null, 20_000L)
        assertEquals(uptime, SystemClock.uptimeMillis())
        assertEquals(20_000, SystemClock.elapsedRealtime() - elapsed)
        // In the paused clock shadow, deep sleep advances only elapsedRealtime.
        val observed = Stamp(ShadowSystem.currentTimeMillis(), SystemClock.elapsedRealtime(), app.bootCount())
        assertTrue("The wall clock is still on the previous day", observed.wall < midnight)
        assertEquals(42, observed.boot)
        assertEquals(midnight + 2_000, fixture.run.advance(fixture.time(observed)).ended)
        val expected = listOf(BloomScore(175, today.plusDays(1).toString()))
        repeat(2) {
            Robolectric.buildActivity(MainActivity::class.java).create().use {
                assertEquals("The midnight score is settled by onCreate and recorded once", expected, store.bloomScores())
            }
        }
    }

    private fun save(hp: Double = .5, wall: Long = ShadowSystem.currentTimeMillis()): BloomSave {
        val run = BloomRun.start(app.assets.readEngine("en"), seed = 60L, now = wall)
        return BloomSave(run.copy(hp = hp, score = 175),
            Stamp(wall, SystemClock.elapsedRealtime(), app.bootCount()))
    }

    private fun seedBloom(hp: Double = .5) {
        val fixture = save(hp)
        checkNotNull(runBlocking { store.saveBloom(fixture, false, null) })
    }

    private fun setWall(value: Long) {
        check(SystemClock.setCurrentTimeMillis(value))
    }

    private fun ComposeUiTest.await(tag: String) {
        waitUntilAtLeastOneExists(hasTestTag(tag), timeoutMillis = 10_000, useUnmergedTree = true)
    }

    private fun ComposeUiTest.tap(tag: String) {
        await(tag)
        waitForIdle()
        motionTag(tag).performClick()
        waitForIdle()
    }
}

@Implements(AudioTrack::class)
class F60AudioTrackShadow : ShadowAudioTrack() {
    @Suppress("UNUSED_PARAMETER", "FunctionName")
    @Implementation
    protected fun native_write_short(data: ShortArray, offset: Int, size: Int, format: Int, blocking: Boolean): Int {
        preparation?.let { (preparing, release) ->
            preparing.countDown()
            check(release.await(15, SECONDS))
        }
        return size
    }

    @Implementation
    override fun play() {
        super.play()
        plays.incrementAndGet()
    }

    companion object {
        val plays = AtomicInteger()
        @Volatile var preparation: Pair<CountDownLatch, CountDownLatch>? = null
    }
}
