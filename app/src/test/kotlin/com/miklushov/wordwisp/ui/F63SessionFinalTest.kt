package com.miklushov.wordwisp.ui

import android.app.Activity
import android.content.Context
import android.graphics.Rect
import android.media.AudioTrack
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowInfoTrackerDecorator
import androidx.window.layout.WindowLayoutInfo
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.ShareCode
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.flowOf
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
import org.robolectric.annotation.RealObject
import org.robolectric.shadows.ShadowAudioTrack

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
class F63SessionFinalTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)
    private val bloom get() = app.getSharedPreferences("wordwisp-bloom", Context.MODE_PRIVATE)
    private val store get() = ProgressStore(prefs, "en", bloom)

    @Before fun returningPlayer() {
        check(prefs.edit().putString(LANGUAGE_KEY, "en").putBoolean("tutorial-done", true)
            .putBoolean("sound", false).putBoolean("haptics", false).commit())
    }

    @Test fun coldStartInfersRussianFromRussianOnlyLegacyData() = runEmptyComposeUiTest {
        check(prefs.edit().remove(LANGUAGE_KEY).commit())
        val russian = ProgressStore(prefs, "ru", bloom)
        val board = app.assets.readEngine("ru").daily(1)
        russian.rememberLevel("daily:1", board)
        russian.saveProgress("daily:1", GameProgress(board.reveal.toSet()), "daily:1", 6200)

        ActivityScenario.launch(MainActivity::class.java).use {
            waitUntil("Russian Home or language picker", 5000) {
                exists("home-screen") || exists("language-picker")
            }
            assertEquals("Russian progress identifies a returning Russian player",
                listOf(true, false, "ru"), listOf(exists("home-screen"), exists("language-picker"),
                    prefs.getString(LANGUAGE_KEY, null)))
            assertFalse(prefs.contains("ru:progress:daily:1"))
            assertNotNull(russian.level("daily:1"))
        }
    }

    @Test fun coldStartConsumesAnEndedConfirmationWithoutRecordingAnAlreadyRecordedRunAgain() =
        runEmptyComposeUiTest {
            val active = bloomSave()
            val ended = active.copy(run = active.run.copy(hp = 0.0, ended = active.run.at))
            runBlocking { checkNotNull(store.saveBloom(ended, true, null)) }
            val original = bloom.all
            check(bloom.edit().putString("bloom-confirmed", bloom.getString("bloom-run", null)).commit())

            ActivityScenario.launch(MainActivity::class.java).use {
                waitUntilAtLeastOneExists(hasTestTag("home-screen"), timeoutMillis = 5000)
                assertEquals("Finished Bloom data stays and its transient confirmation is consumed",
                    original, bloom.all)
            }
        }

    @Test fun coldStartDropsAnUnreadableBloomCheckpointAndKeepsScores() = runEmptyComposeUiTest {
        val savedTop = """[[180,"2026-12-01"]]"""
        check(bloom.edit().putString("bloom-top", savedTop)
            .putString("bloom-run", "{}").putString("bloom-confirmed", "[").commit())
        ActivityScenario.launch(MainActivity::class.java).use {
            waitUntilAtLeastOneExists(hasTestTag("home-screen"), timeoutMillis = 5000)
            assertEquals("Unreadable session checkpoints are discarded on close",
                mapOf("bloom-top" to savedTop), bloom.all)
        }
    }

    @Test fun coldHomeIsUsableWhileAnOlderBloomWriteIsPending() = runEmptyComposeUiTest {
        val writeStarted = CountDownLatch(1)
        val releaseWrite = CountDownLatch(1)
        val prepared = bloomSave()
        val writer = FutureTask {
            runBlocking {
                store.saveBloom(prepared, false) {
                    writeStarted.countDown()
                    check(releaseWrite.await(15, SECONDS))
                }
            }
        }
        Thread(writer, "f63-bloom-writer").start()
        try {
            check(writeStarted.await(5, SECONDS))
            ActivityScenario.launch(MainActivity::class.java).use {
                waitUntilAtLeastOneExists(hasTestTag("home-screen"), timeoutMillis = 3000)
                assertFalse("The previous Bloom write is still pending", writer.isDone)
                releaseWrite.countDown()
                waitUntil("Abandoned Bloom is recorded once", 5000) {
                    store.bloomScores().map(BloomScore::score) == listOf(180) &&
                        !bloom.contains("bloom-run") && !bloom.contains("bloom-confirmed")
                }
            }
        } finally {
            releaseWrite.countDown()
            writer.get(5, SECONDS)
        }
    }

    @Test fun reducedMotionStillFadesTheSheetOut() =
        runAndroidComposeUiTest<ComponentActivity>(ComposeUiTestConfig(effectContext = object : MotionDurationScale {
            override val scaleFactor = 0f
        })) {
            val engine = app.assets.readEngine("en")
            setContent { App(engine, prefs, { launchDate.plusDays(1) }) }
            onNodeWithTag("daily", useUnmergedTree = true).performClick()
            waitUntilAtLeastOneExists(hasTestTag("game-menu"), timeoutMillis = 5000)
            tag("game-menu").performClick()
            tag("menu-continue").assertIsDisplayed()
            mainClock.autoAdvance = false
            tag("menu-continue").performClick()
            mainClock.advanceTimeBy(64)
            tag("menu-continue").assertExists("Reduced motion should fade out across several frames")
            mainClock.advanceTimeBy(300)
            tag("menu-continue").assertDoesNotExist()
        }

    @Test
    @Config(shadows = [F63AudioPreparationShadow::class])
    fun onStopReleasesAudioAlreadyAllocatedByAnInFlightPreparation() = runEmptyComposeUiTest {
        check(prefs.edit().putBoolean("sound", true).commit())
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            try {
                waitUntil("Audio preparation reaches its second write", 5000) {
                    F63AudioPreparationShadow.secondWrite.count == 0L
                }
                val track = checkNotNull(F63AudioPreparationShadow.firstTrack)
                assertEquals(AudioTrack.STATE_INITIALIZED, track.state)
                activity.moveToState(Lifecycle.State.CREATED)
                assertEquals("An AudioTrack from the in-flight bank is still allocated after ON_STOP",
                    AudioTrack.STATE_UNINITIALIZED, track.state)
            } finally {
                F63AudioPreparationShadow.releaseWrite.countDown()
            }
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun landscapeHudFitsEnglish() = landscapeHud("en")

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun landscapeHudFitsRussian() = landscapeHud("ru")

    private fun landscapeHud(language: String) {
        val problems = mutableListOf<String>()
        val engine = app.assets.readEngine(language)
        val board = engine.daily(1)
        val boardStore = ProgressStore(prefs, language, bloom)
        val shape = board.words.flatMap(Placed::cells).toSet()
        val custom = "custom:${ShareCode.encode(shape, seed = 63, language = language)}"
        boardStore.rememberLevel(custom, board)
        boardStore.rememberLevel("endless:MEDIUM:0", board)
        check(prefs.edit().putString(LANGUAGE_KEY, language).commit())
        val routes = listOf("daily:1", "archive:0", "endless:MEDIUM:0", custom, "bloom")
        val qualifiers = RuntimeEnvironment.getQualifiers()
        val fontScale = RuntimeEnvironment.getFontScale()
        try {
            RuntimeEnvironment.setQualifiers("en-rUS-w640dp-h320dp-land-notnight-mdpi")
            for (scale in listOf(1.3f, 2f)) {
                RuntimeEnvironment.setFontScale(scale)
                for (folded in listOf(false, true)) {
                    if (folded) installVerticalHinge()
                    runEmptyComposeUiTest {
                        for (route in routes) {
                            boardStore.openBoard(route)
                            Robolectric.buildActivity(MainActivity::class.java).setup(Bundle()).use { activity ->
                                waitUntilAtLeastOneExists(hasTestTag("wheel"), timeoutMillis = 5000)
                                assertEquals(320, activity.get().window.decorView.height)
                                assertEquals(scale, activity.get().resources.configuration.fontScale, .001f)
                                if (folded) {
                                    val grid = tag("grid").fetchSemanticsNode().boundsInRoot
                                    val wheel = tag("wheel").fetchSemanticsNode().boundsInRoot
                                    assertTrue("The hinge separates the grid and wheel", grid.right <= 320 && wheel.left >= 320)
                                }
                                val menu = onAllNodesWithTag("game-menu", useUnmergedTree = true)
                                    .fetchSemanticsNodes().singleOrNull()?.boundsInRoot
                                val count = SemanticsMatcher("word counter") { node ->
                                    node.config.getOrNull(SemanticsProperties.Text).orEmpty()
                                        .any { it.text.matches(Regex("[0-9]+/[0-9]+")) }
                                }
                                val text = if (route == "bloom") hasTestTag("stage") or hasTestTag("score") else
                                    hasText("Wordwisp") or count or
                                    hasText("Daily", substring = true) or hasText("Кроссворд дня", substring = true) or
                                    hasText("Medium", substring = true) or hasText("Средний", substring = true) or
                                    hasText("Custom grid") or hasText("Своя сетка")
                                val hud = text or hasTestTag("hp")
                                val nodes = onAllNodes(hud and hasAnyAncestor(hasTestTag("game")), useUnmergedTree = true)
                                val found = nodes.fetchSemanticsNodes()
                                val prefix = "$language $route 640×320 @${scale}x, separating hinge=$folded"
                                if (route == "bloom") {
                                    if (found.size != 3) problems += "$prefix missing HP, stage or score"
                                } else if (!found.any(hasText("Wordwisp")::matches) || !found.any(count::matches)) {
                                    problems += "$prefix missing title or word counter"
                                }
                                for ((index, node) in found.withIndex()) {
                                    val bounds = node.boundsInRoot
                                    if (menu?.overlaps(bounds) == true) problems += "$prefix menu overlaps HUD at $bounds"
                                    if (bounds.width <= 0 || bounds.height <= 0 ||
                                        bounds.width + 1 < node.size.width || bounds.height + 1 < node.size.height) {
                                        problems += "$prefix clipped HUD bounds $bounds for ${node.size}"
                                    }
                                    if (node.config.contains(SemanticsActions.GetTextLayoutResult)) {
                                        val layouts = mutableListOf<TextLayoutResult>()
                                        nodes[index].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                                        val layout = layouts.single()
                                        val input = layout.layoutInput
                                        val measurer = TextMeasurer(input.fontFamilyResolver, input.defaultLocaleList,
                                            input.density, input.layoutDirection)
                                        val full = measurer.measure(input.text, input.style, softWrap = false, maxLines = 1).size
                                        if (layout.size.width + 1 < full.width || layout.size.height + 1 < full.height) {
                                            problems += "$prefix '${input.text}' gets ${layout.size}, needs $full"
                                        }
                                    }
                                }
                            }
                        }
                    }
                    WindowInfoTracker.reset()
                }
            }
        } finally {
            WindowInfoTracker.reset()
            RuntimeEnvironment.setQualifiers(qualifiers)
            RuntimeEnvironment.setFontScale(fontScale)
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    private fun installVerticalHinge() {
        val hinge = object : FoldingFeature {
            override val bounds get() = Rect(320, 0, 320, 320)
            override val isSeparating = true
            override val occlusionType = FoldingFeature.OcclusionType.NONE
            override val orientation = FoldingFeature.Orientation.VERTICAL
            override val state = FoldingFeature.State.FLAT
        }
        val info = flowOf(WindowLayoutInfo(listOf(hinge)))
        WindowInfoTracker.overrideDecorator(object : WindowInfoTrackerDecorator {
            override fun decorate(tracker: WindowInfoTracker): WindowInfoTracker = object : WindowInfoTracker by tracker {
                override fun windowLayoutInfo(activity: Activity) = info
                override fun windowLayoutInfo(context: Context) = info
            }
        })
    }

    private fun bloomSave(): BloomSave {
        val wall = System.currentTimeMillis()
        val run = BloomRun.start(app.assets.readEngine("en"), 63L, wall).copy(score = 180)
        return BloomSave(run, Stamp(wall, SystemClock.elapsedRealtime(), null))
    }

    private fun ComposeUiTest.tag(value: String) = onNodeWithTag(value, useUnmergedTree = true)
    private fun ComposeUiTest.exists(value: String) =
        onAllNodesWithTag(value, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
}

@Implements(AudioTrack::class)
class F63AudioPreparationShadow : ShadowAudioTrack() {
    @RealObject private lateinit var track: AudioTrack

    @Suppress("UNUSED_PARAMETER", "FunctionName")
    @Implementation
    protected fun native_write_short(data: ShortArray, offset: Int, size: Int, format: Int, blocking: Boolean): Int {
        when (writes.incrementAndGet()) {
            1 -> firstTrack = track
            2 -> {
                secondWrite.countDown()
                check(releaseWrite.await(15, SECONDS))
            }
        }
        return size
    }

    companion object {
        private val writes = AtomicInteger()
        val secondWrite = CountDownLatch(1)
        val releaseWrite = CountDownLatch(1)
        @Volatile var firstTrack: AudioTrack? = null
    }
}
