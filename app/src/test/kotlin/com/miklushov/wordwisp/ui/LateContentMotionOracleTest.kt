package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.SharedPreferences
import android.content.res.AssetManager
import android.os.Looper
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.EngineAssets
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.R
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Cell
import com.miklushov.wordwisp.engine.CustomResult
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.ShareCode
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.annotation.ResourcesMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers.ClassParameter

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class LateContentMotionOracleTest {
    @Test
    @Config(sdk = [35], shadows = [NoticesShadow::class])
    @ResourcesMode(ResourcesMode.Mode.BINARY)
    fun licencesText() = f101Window(effectContext = F111ReadGate.ReadJob) { prefs ->
        val gate = WorkerGate()
        NoticesShadow.gate = gate
        try {
            val host = requireNotNull(activity)
            f101App(prefs)
            f101Tap("settings")
            sampleHandoff("Licences", hasText(host.getString(R.string.notices_intro), substring = true),
                loader = hasText(host.getString(R.string.loading)), release = gate::release) {
                onNodeWithTag("licences", useUnmergedTree = true).performClick()
            }
        } finally {
            gate.unblock()
            NoticesShadow.gate = null
        }
    }

    @Test fun contentWaitingForInitialEngine() = f101Window { prefs ->
        val engine = requireNotNull(activity).assets.readEngine("en")
        val result = mutableStateOf<Result<Engine>?>(null)
        sampleHandoff("Startup", hasTestTag("home-screen"),
            release = { runOnUiThread { result.value = Result.success(engine) } }) {
            setContent { App(prefs, today = { launchDate.plusDays(5) }) { result.value } }
        }
    }

    @Test fun bloomBoard() = f101Window(effectContext = F111ReadGate.ReadJob) { prefs ->
        val gate = WorkerGate()
        val engine = requireNotNull(activity).assets.readEngine("en")
        val stamp = Stamp(1_000, 1_000, 1)
        runBlocking {
            val saved = ProgressStore(prefs).saveBloom(BloomSave(BloomRun.start(engine, stamp.wall, stamp.wall), stamp),
                record = false, confirmed = null)
            checkNotNull(saved)
        }
        val delayed = prefs.delayString("bloom-run", gate)
        try {
            setContent {
                App(engine, delayed, today = { launchDate.plusDays(5) },
                    now = { stamp.wall }, monotonic = { stamp.mono }, bootCount = { 1 })
            }
            waitUntilAtLeastOneExists(hasTestTag("home-screen"), 5_000)
            sampleHandoff("Bloom", hasTestTag("game"), release = gate::release, awaitContent = true) {
                onNodeWithTag("mode:bloom", useUnmergedTree = true).performClick()
            }
        } finally {
            gate.unblock()
        }
    }

    @Test fun puzzleBoard() = f101Window(effectContext = F111ReadGate.ReadJob) { prefs ->
        val gate = WorkerGate()
        val engine = requireNotNull(activity).assets.readEngine("en")
        val tier = Tier.MEDIUM
        val store = ProgressStore(prefs)
        val index = store.endlessIndex(tier)
        val key = "endless:${tier.name}:$index"
        store.rememberLevel(key, engine.endless(tier, index))
        // Simulate an uncached board during composition, then deliver it through the real worker path.
        val delayed = prefs.delayString("level:$key", gate, hideOnMain = true)
        try {
            f101App(delayed)
            sampleHandoff("Puzzle", hasTestTag("game"), release = gate::release) {
                onNodeWithTag("mode:endless", useUnmergedTree = true).performClick()
            }
        } finally {
            gate.unblock()
        }
    }

    @Test
    @Config(shadows = [CustomDictionaryShadow::class], instrumentedPackages = ["com.miklushov.wordwisp"])
    fun customBoardWaitingForItsDictionary() = f101Window { prefs ->
        val russian = requireNotNull(activity).assets.readEngine("ru")
        val shape = (0..4).flatMap { listOf(Cell(2, it), Cell(it, 2)) }.toSet()
        val seed = (1..12).first { russian.custom(shape, it) is CustomResult.Filled }
        val board = (russian.custom(shape, seed) as CustomResult.Filled).level
        ProgressStore(prefs).saveEditorFill(board to ShareCode.encode(shape, seed, "ru"))
        val pending = CompletableDeferred<Result<Engine>>()
        val queued = CountDownLatch(1)
        CustomDictionaryShadow.result = object : Deferred<Result<Engine>> by pending {
            override suspend fun await(): Result<Engine> {
                requireNotNull(coroutineContext[Job]).invokeOnCompletion { queued.countDown() }
                return pending.await()
            }
        }
        try {
            f101App(prefs)
            f101Tap("custom")
            val unavailable = requireNotNull(activity).getString(R.string.custom_dictionary_unavailable)
            sampleHandoff("Custom dictionary", hasTestTag("game"), replacement = hasText(unavailable), release = {
                check(pending.complete(Result.success(russian)))
                check(queued.await(10, TimeUnit.SECONDS)) { "The puzzle did not receive the Russian dictionary" }
            }) { onNodeWithTag("play-custom", useUnmergedTree = true).performClick() }
        } finally {
            pending.cancel()
            CustomDictionaryShadow.result = null
        }
    }

    private fun ComposeUiTest.sampleHandoff(
        label: String,
        content: SemanticsMatcher,
        loader: SemanticsMatcher = hasTestTag("loading"),
        replacement: SemanticsMatcher? = null,
        release: () -> Unit,
        awaitContent: Boolean = false,
        start: () -> Unit,
    ) {
        fun frame(): Frame {
            val outgoing = onAllNodes(loader, useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()
            val incoming = onAllNodes(content, useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()
            val other = replacement?.let { onAllNodes(it, useUnmergedTree = true).fetchSemanticsNodes().singleOrNull() }
            return runOnUiThread {
                val page = generateSequence((outgoing ?: incoming)?.parent) { it.parent }
                    .lastOrNull { SemanticsProperties.HideFromAccessibility in it.config }
                Frame(outgoing?.pose(), incoming?.pose(), page?.computeEffectiveAlpha() ?: 1f,
                    other?.computeEffectiveAlpha() ?: 0f)
            }
        }

        mainClock.autoAdvance = false
        try {
            start()
            val held = List(38) { mainClock.advanceTimeByFrame(); frame() }
            val before = held.last()
            assertTrue("$label did not show the loader without the content after 608 ms: $before",
                before.loaderAlpha >= .99f && before.content == null)
            release()
            val handoff = mutableListOf(before)
            fun sample() {
                mainClock.advanceTimeByFrame()
                handoff += frame()
            }
            // The worker can finish before Bloom publishes its board on the main dispatcher.
            if (awaitContent) waitUntil("$label published its content", 5_000) {
                sample()
                handoff.last().content != null
            }
            repeat(24) { sample() }
            val loaderCut = handoff.zipWithNext().maxBy { (a, b) -> a.loaderAlpha - b.loaderAlpha }
            val loaderDrop = loaderCut.first.loaderAlpha - loaderCut.second.loaderAlpha
            val pageFrames = held.dropWhile { it.loader == null } + handoff.drop(1)
            val pageDrop = pageFrames.zipWithNext().maxOf { (a, b) -> a.pageAlpha - b.pageAlpha }
            val motionFrame = pageFrames.indexOfFirst { it.pageAlpha > .001f }
            val settledFrame = pageFrames.indexOfFirst { it.pageAlpha >= .999f }
            val entranceMs = if (settledFrame == 0) 0 else (settledFrame - motionFrame + 1) * 16
            val poses = handoff.mapNotNull { it.content }.filter { it.alpha > 0f }.distinct()
            val settled = handoff.last()
            val replacementPeak = handoff.maxOf { it.replacementAlpha }
            println("$label: max loader/page drops $loaderDrop/$pageDrop, ${poses.size} visible poses, " +
                "entrance=${entranceMs}ms, replacement alpha=$replacementPeak, loader cut=$loaderCut")
            // A 150 ms fade averages .11 per frame. .35 leaves room for easing, while a cut drops by 1.
            assertTrue("$label: loader drop=$loaderDrop, page drop=$pageDrop, visible poses=${poses.size}, " +
                "entrance=${entranceMs}ms, replacement alpha=$replacementPeak, last=$settled",
                loaderDrop <= .35f && pageDrop <= .001f && poses.size >= 3 &&
                    motionFrame >= 0 && settledFrame >= motionFrame && entranceMs <= 251 &&
                    settled.loaderAlpha == 0f && (settled.content?.alpha ?: 0f) >= .99f && replacementPeak == 0f)
        } finally {
            mainClock.autoAdvance = true
        }
    }

    private fun SharedPreferences.delayString(key: String, gate: WorkerGate, hideOnMain: Boolean = false) =
        object : SharedPreferences by this {
            override fun getString(name: String?, defValue: String?): String? {
                if (name == key && !gate.isReleased) {
                    if (Looper.myLooper() != Looper.getMainLooper()) gate.hold()
                    else if (hideOnMain) return defValue
                }
                return this@delayString.getString(name, defValue)
            }
        }

    private fun SemanticsNode.pose() = Pose(positionInRoot, computeEffectiveAlpha())
    private data class Pose(val offset: Offset, val alpha: Float)
    private data class Frame(val loader: Pose?, val content: Pose?, val pageAlpha: Float, val replacementAlpha: Float) {
        val loaderAlpha get() = loader?.alpha ?: 0f
    }

    internal class WorkerGate {
        private val armed = AtomicBoolean(true)
        private val entered = CountDownLatch(1)
        private val released = CountDownLatch(1)
        private val finished = CountDownLatch(1)
        val isReleased get() = released.count == 0L

        fun hold() {
            if (!armed.compareAndSet(true, false)) return
            val job = requireNotNull(F111ReadGate.ReadJob.current.get())
            job.invokeOnCompletion { finished.countDown() }
            entered.countDown()
            check(released.await(15, TimeUnit.SECONDS)) { "Test did not release the worker" }
        }

        fun release() {
            // The watchdogs synchronize workers without advancing the clock or choosing the delay.
            check(entered.await(10, TimeUnit.SECONDS)) { "The expected worker read did not start" }
            unblock()
            check(finished.await(10, TimeUnit.SECONDS)) { "The worker did not return its result" }
        }

        fun unblock() = released.countDown()
    }

    @Implements(AssetManager::class)
    class NoticesShadow : org.robolectric.shadows.ShadowArscAssetManager14() {
        @RealObject private lateinit var assets: AssetManager

        @Implementation
        fun open(name: String, accessMode: Int): InputStream {
            if (name == "NOTICES.txt") gate?.hold()
            return Shadow.directlyOn(assets, AssetManager::class.java, "open",
                ClassParameter.from(String::class.java, name),
                ClassParameter.from(Int::class.javaPrimitiveType, accessMode))
        }

        companion object {
            @Volatile internal var gate: WorkerGate? = null
        }
    }

    @Implements(EngineAssets::class, isInAndroidSdk = false)
    class CustomDictionaryShadow {
        @Implementation fun load(context: Context, language: String): Deferred<Result<Engine>> {
            check(language == "ru") { "Expected the Russian board's dictionary, got $language" }
            return checkNotNull(result)
        }

        companion object {
            @Volatile var result: Deferred<Result<Engine>>? = null
        }
    }
}
