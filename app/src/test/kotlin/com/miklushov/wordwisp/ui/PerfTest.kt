package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.AndroidComposeUiTestEnvironment
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import com.miklushov.wordwisp.ENDLESS_SALT_KEY
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.MainActivity
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.engine.BloomRules
import com.miklushov.wordwisp.engine.BloomStage
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.launchDate
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PerfTest {
    private val start = 1_000_000L
    @Volatile private var now = start

    @Test fun liveBloomDoesNotWritePreferencesBetweenWords() = withApp { engine, _, _ ->
        open("mode:bloom", "hp")
        // Force an event save so a separate Bloom file can be discovered by its contents.
        motionTrace(engine.bloomStart(start).words.first().word)
        waitUntil("the accepted word awarded points", 5_000) {
            motionTag("score").fetchSemanticsNode().config[SemanticsProperties.Text].single().text != "0"
        }
        mainClock.advanceTimeBy(1_000)
        val files = bloomPreferences()
        assertTrue("Fixture needs a persisted Bloom run", files.isNotEmpty())
        val changes = AtomicInteger()
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (isBloomKey(key)) changes.incrementAndGet()
        }
        files.forEach { it.registerOnSharedPreferenceChangeListener(listener) }
        try {
            val before = hp()
            repeat(625) { bloomFrame() }
            assertTrue("Bloom must still be draining during the write probe", before - hp() > .02)
            assertEquals("Bloom preference changes during 10 s without input", 0, changes.get())
        } finally {
            files.forEach { it.unregisterOnSharedPreferenceChangeListener(listener) }
        }
    }

    @Test fun liveBloomDrainDoesNotKeepTheFrameClockBusy() = withApp { _, _, _ ->
        open("mode:bloom", "hp")
        mainClock.advanceTimeBy(1_000)
        val infos = Recomposer.runningRecomposers.value
        check(infos.isNotEmpty())
        val changes = infos.sumOf { it.changeCount }
        val before = hp()
        var busy = 0
        repeat(625) {
            if (infos.any { it.hasPendingWork }) busy++
            bloomFrame()
        }
        val applied = infos.sumOf { it.changeCount } - changes
        assertTrue("Bloom must still be draining during the frame probe", before - hp() > .02)
        // One applied change and up to two pending-work samples per 250 ms update, plus one boundary update.
        assertTrue("Bloom over 10 s applied $applied change cycles and had $busy busy frame samples (limits 41 and 82)",
            applied <= 41 && busy <= 82)
    }

    @Test fun stoppedBloomSchedulesNoTicksAndCatchesUpOnResume() {
        val dispatcher = DelayCountingDispatcher()
        withApp(effectContext = dispatcher) { _, _, scenario ->
            open("mode:bloom", "hp")
            val resumedBaseline = dispatcher.delays.get()
            repeat(63) { bloomFrame() }
            assertTrue("Bloom must schedule delays while resumed", dispatcher.delays.get() > resumedBaseline)
            val before = hp()
            scenario.moveToState(Lifecycle.State.CREATED)
            val baseline = dispatcher.delays.get()
            now += 10_000
            mainClock.advanceTimeBy(10_000)
            val stopped = dispatcher.delays.get() - baseline
            assertEquals("New scheduled delays over 10 s after onStop", 0, stopped)
            scenario.moveToState(Lifecycle.State.RESUMED)
            mainClock.autoAdvance = true
            val expected = .5 - BloomRules.drainPerSecond(1) * (now - start) / 1_000
            waitUntil("the resumed HUD charges elapsed time", 5_000) { abs(hp() - expected) < .0001 }
            assertTrue("The background interval must drain HP after resume", before - hp() > .02)
        }
    }

    @Test fun bloomHeartbeatsFireOnlyAtThresholdCrossings() = withApp(haptics = true) { _, _, _ ->
        open("mode:bloom", "hp")
        now += 88_500
        mainClock.advanceTimeBy(1_000)
        waitUntil("HP is just above 20%", 5_000) { hp() in 0.20..0.21 }
        val crossings = listOf(.20, .10, .05).map {
            start + ((.5 - it) / BloomRules.drainPerSecond(1) * 1_000).roundToLong()
        }
        val requests = mutableListOf<Long>()
        hapticRequests.set(0)
        repeat(3_750) {
            bloomFrame()
            repeat(hapticRequests.getAndSet(0)) { requests += now }
        }
        assertTrue("The 60 s probe must end below 5% and before death", hp() in 0.001..0.049)
        val atThreshold = crossings.map { crossing -> requests.count { abs(it - crossing) <= 500L } }
        val between = requests.size - atThreshold.sum()
        assertTrue("60 s heartbeat calls at 20/10/5%: $atThreshold, between crossings: $between",
            atThreshold.all { it in 1..2 } && between == 0)
    }

    @Test fun thirtyDragSamplesWithinOneSelectionDoNotRecomposeTheWheel() = withApp { _, _, _ ->
        open(f101Route("tier:EASY"), "wheel")
        val wheel = motionTag("wheel")
        val bounds = wheel.fetchSemanticsNode().boundsInRoot
        val letter = motionTag("letter:0").fetchSemanticsNode().boundsInRoot.center - bounds.topLeft
        val middle = Offset(bounds.width / 2, bounds.height / 2)
        wheel.performTouchInput { down(letter) }
        mainClock.autoAdvance = false
        mainClock.advanceTimeBy(800)
        val infos = Recomposer.runningRecomposers.value
        check(infos.isNotEmpty())
        val before = infos.sumOf { it.changeCount }
        repeat(30) { i ->
            wheel.performTouchInput { moveTo(middle + Offset((i % 10 - 5).toFloat(), (i / 10).toFloat())) }
            mainClock.advanceTimeByFrame()
        }
        val changes = infos.sumOf { it.changeCount } - before
        wheel.performTouchInput { up() }
        assertTrue("30 pointer samples after selecting one letter caused $changes applied change cycles (limit 3)",
            changes <= 3)
    }

    @Test
    @Config(shadows = [BootEngineShadow::class], instrumentedPackages = ["com.miklushov.wordwisp.engine"])
    fun reopeningMainActivityReusesTheProcessEngine() = runEmptyComposeUiTest {
        mainPrefs()
        BootEngineShadow.builds.clear()
        repeat(2) {
            ActivityScenario.launch(MainActivity::class.java).use { await("home-screen") }
        }
        assertEquals("Real English engine constructor calls across two same-process activities",
            1, BootEngineShadow.builds.size)
    }

    @Test
    @Config(shadows = [BootEngineShadow::class], instrumentedPackages = ["com.miklushov.wordwisp.engine"])
    fun mainActivityStartsLoadingEvenOnASettingsLaunch() = runEmptyComposeUiTest {
        check(mainPrefs().edit().putString("active-board", "settings").commit())
        BootEngineShadow.builds.clear()
        restoreActivityWithSeededRoute().use {
            await("settings-screen")
            assertTrue("A saved language should start loading on a settings launch",
                waitFor { BootEngineShadow.builds.isNotEmpty() })
            assertFalse("Engine construction should run off main", BootEngineShadow.builds.first().onMain)
        }
    }

    @Test
    @Config(shadows = [PerfGenerationShadow::class], instrumentedPackages = ["com.miklushov.wordwisp.engine"])
    fun endlessGeneratesTheNextLevelBeforeNextIsPressed() = withApp { _, prefs, _ ->
        PerfGenerationShadow.completed.clear()
        open(f101Route("tier:EASY"), "wheel")
        val prefetched = waitFor { "EASY:1" in PerfGenerationShadow.completed }
        val level = checkNotNull(ProgressStore(prefs).level("endless:EASY:0"))
        solve(level)
        mainClock.autoAdvance = false
        motionTag("next").performClick()
        var loadingFrames = 0
        repeat(16) {
            mainClock.advanceTimeByFrame()
            if (motionTagExists("loading")) loadingFrames++
        }
        mainClock.autoAdvance = true
        await("wheel")
        val generations = PerfGenerationShadow.completed.count { it == "EASY:1" }
        assertTrue("Easy level 2 prefetched while level 1 was playable: $prefetched, " +
            "Loading frames after Next: $loadingFrames, background generations: $generations",
            prefetched && loadingFrames == 0 && generations == 1)
    }

    @Test
    @Config(shadows = [PerfBloomGenerationShadow::class], instrumentedPackages = ["com.miklushov.wordwisp.engine"])
    fun bloomGeneratesTheNextStageBeforeTheClearingWord() = withApp { engine, _, _ ->
        PerfBloomGenerationShadow.completed.clear()
        val stage = engine.bloomStart(start)
        val key = start to stage
        open("mode:bloom", "wheel")
        val prefetched = waitFor { PerfBloomGenerationShadow.completed.any { it.key == key && it.offMain } }
        val before = stageLabel()
        for (word in stage.words) motionTrace(word.word)
        waitUntil("clearing the grid advances the stage", 5_000) { stageLabel() != before }
        val generations = PerfBloomGenerationShadow.completed.count { it.key == key }
        assertTrue("Bloom stage 2 must finish generating in the background before any word is traced",
            prefetched)
        assertEquals("Bloom must reuse the generated stage", 1, generations)
    }

    @Test fun bloomRunIsStoredOutsideMainPreferences() = withApp { engine, prefs, _ ->
        open("mode:bloom", "wheel")
        motionTrace(engine.bloomStart(start).words.first().word)
        waitUntil("the accepted word awarded points", 5_000) {
            motionTag("score").fetchSemanticsNode().config[SemanticsProperties.Text].single().text != "0"
        }
        assertTrue("The accepted word should persist the run", bloomPreferences().isNotEmpty())
        assertEquals("Bloom keys in the main Wordwisp preferences", emptySet<String>(),
            prefs.all.keys.filter(::isBloomKey).toSet())
    }

    @Test fun solvingDailyKeepsItsStoredLevelAndResult() = withApp { engine, prefs, _ ->
        val board = engine.daily(Tier.MEDIUM, 0)
        open("daily", "wheel")
        val levelKey = prefs.all.keys.single { it.startsWith("level:daily:") }
        val stored = requireNotNull(prefs.getString(levelKey, null))
        solve(board)
        assertTrue("The solved Daily must keep its result", prefs.contains(levelKey.replaceFirst("level:", "result:")))
        assertEquals("The solved Daily keeps its stored puzzle", stored, prefs.getString(levelKey, null))
        motionTag("home").performClick()
        open("daily", "result")
        assertEquals("Reopening a Daily retains the same puzzle", stored, prefs.getString(levelKey, null))
    }

    private val hapticRequests = AtomicInteger()

    private fun withApp(haptics: Boolean = false, effectContext: CoroutineContext = EmptyCoroutineContext,
        test: ComposeUiTest.(Engine, SharedPreferences, ActivityScenario<ComponentActivity>) -> Unit,
    ) = AndroidComposeUiTestEnvironment<ComponentActivity>(ComposeUiTestConfig(effectContext = effectContext)) { null }.runTest {
        val prefs = mainPrefs(haptics)
        val engine = RuntimeEnvironment.getApplication().motionEngine()
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { host ->
                WindowCompat.setDecorFitsSystemWindows(host.window, false)
                host.setContent {
                    if (haptics) {
                        val probe = androidx.compose.runtime.remember {
                            object : View(host) {
                                override fun performHapticFeedback(feedbackConstant: Int): Boolean {
                                    hapticRequests.incrementAndGet()
                                    return true
                                }
                                override fun performHapticFeedback(feedbackConstant: Int, flags: Int) =
                                    performHapticFeedback(feedbackConstant)
                            }
                        }
                        CompositionLocalProvider(LocalView provides probe) {
                            App(engine, prefs, { launchDate }, { now }, { now }, { 1 })
                        }
                    } else App(engine, prefs, { launchDate }, { now }, { now }, { 1 })
                }
            }
            await("home-screen")
            test(engine, prefs, scenario)
        }
    }

    private fun mainPrefs(haptics: Boolean = false) =
        RuntimeEnvironment.getApplication().getSharedPreferences("wordwisp", Context.MODE_PRIVATE).also {
            check(it.edit().clear().putString(LANGUAGE_KEY, "en").putBoolean("sound", false)
                .putBoolean("haptics", haptics).putLong(ENDLESS_SALT_KEY, 1L).commit())
        }

    private fun isBloomKey(key: String?) = key?.substringAfterLast(':')?.startsWith("bloom-") == true

    private fun bloomPreferences(): List<SharedPreferences> {
        ReflectionHelpers.callStaticMethod<Unit>(Class.forName("android.app.QueuedWork"), "waitToFinish")
        val app = RuntimeEnvironment.getApplication()
        return File(app.dataDir, "shared_prefs").listFiles().orEmpty().filter { it.extension == "xml" }
            .map { app.getSharedPreferences(it.nameWithoutExtension, Context.MODE_PRIVATE) }
            .filter { prefs -> prefs.all.keys.any(::isBloomKey) }
    }

    private fun ComposeUiTest.bloomFrame() {
        mainClock.autoAdvance = false
        now += 16
        mainClock.advanceTimeByFrame()
        Thread.sleep(1) // Give real IO and Default workers time between virtual frames.
        runOnUiThread { mainClock.scheduler.runCurrent() }
    }

    private fun ComposeUiTest.hp() =
        motionTag("hp").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current.toDouble()

    private fun ComposeUiTest.stageLabel() = motionTag("stage").fetchSemanticsNode().config[SemanticsProperties.Text]

    private fun ComposeUiTest.open(tag: String, target: String) {
        motionTag(tag).performClick()
        await(target)
        waitForIdle()
    }

    private fun ComposeUiTest.await(tag: String) = waitUntil("waiting for $tag", 5_000) { motionTagExists(tag) }

    private fun ComposeUiTest.waitFor(condition: () -> Boolean): Boolean {
        repeat(100) {
            if (condition()) return true
            mainClock.advanceTimeByFrame()
            Thread.sleep(10)
        }
        return condition()
    }

    private fun ComposeUiTest.solve(level: Level) {
        for (word in level.words) {
            if (motionTagExists("result")) break
            if (!level.reveal.containsAll(word.cells())) motionTrace(word.word)
        }
        await("result")
        waitForIdle()
    }
}

// Compose uses a TestDispatcher for its virtual clock. Observe delay calls at that boundary.
@Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")
@OptIn(InternalCoroutinesApi::class)
private class DelayCountingDispatcher : TestDispatcher() {
    private val delegate = StandardTestDispatcher()
    override val scheduler get() = delegate.scheduler
    val delays = AtomicInteger()

    override fun dispatch(context: CoroutineContext, block: Runnable) = delegate.dispatch(context, block)

    override fun scheduleResumeAfterDelay(timeMillis: Long, continuation: CancellableContinuation<Unit>) {
        // Skip Compose frame-clock delays scheduled on the unwrapped dispatcher.
        if (continuation.context[ContinuationInterceptor] !== this) delays.incrementAndGet()
        super.scheduleResumeAfterDelay(timeMillis, continuation)
    }
}

@Implements(Engine::class, isInAndroidSdk = false)
class PerfGenerationShadow {
    @RealObject private lateinit var engine: Engine

    @Implementation
    protected fun endless(tier: Tier, index: Int, salt: Long, chaotic: Boolean): Level =
        Shadow.directlyOn<Level, Engine>(engine, Engine::class.java, "endless",
            ClassParameter.from(Tier::class.java, tier), ClassParameter.from(Int::class.javaPrimitiveType!!, index),
            ClassParameter.from(Long::class.javaPrimitiveType!!, salt),
            ClassParameter.from(Boolean::class.javaPrimitiveType!!, chaotic))
            .also { if (Looper.myLooper() != Looper.getMainLooper()) completed.add("${tier.name}:$index") }

    companion object {
        val completed = ConcurrentLinkedQueue<String>()
    }
}

@Implements(className = "com.miklushov.wordwisp.engine.Bloom", isInAndroidSdk = false)
class PerfBloomGenerationShadow {
    @RealObject private lateinit var bloom: Any

    @Implementation
    protected fun next(seed: Long, previous: BloomStage): BloomStage =
        Shadow.directlyOn<BloomStage, Any>(bloom, bloom.javaClass, "next",
            ClassParameter.from(Long::class.javaPrimitiveType!!, seed), ClassParameter.from(BloomStage::class.java, previous))
            .also { completed.add(Generation(seed to previous, Looper.myLooper() != Looper.getMainLooper())) }

    data class Generation(val key: Pair<Long, BloomStage>, val offMain: Boolean)

    companion object {
        val completed = ConcurrentLinkedQueue<Generation>()
    }
}
