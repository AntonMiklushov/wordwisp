package com.miklushov.wordwisp.ui

import android.content.SharedPreferences
import androidx.activity.ComponentActivity
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.ExperimentalTestApi
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers.ClassParameter

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [F179IoGate::class], instrumentedPackages = ["kotlinx.coroutines.scheduling"])
class F179ChaosBloomSwitchTest {
    private val stamp = Stamp(1_796_241_600_000L, 100L, 1)
    private val oldSeed = 104L
    private val oldTier = Tier.HARD
    private val oldScore = 311

    @Test fun failedBankingCommitSurvivesImmediateBloomEntryAndColdStart() = scenario(failFirstScore = true) { prefs, store, failed ->
        val gate = switchOff()
        gate?.releaseAndJoin()
        f101Tap("home")
        f101Tap("mode:bloom")
        awaitBloomSettlement(prefs)
        val afterEntry = scoreLists(prefs)
        val checkpoint = runBlocking { store.bloom() }?.run?.seed
        val retained = savedSeed(prefs) == oldSeed
        ProgressStore.closeSession(prefs, prefs, "ru") { stamp }
        val afterColdStart = scoreLists(prefs)
        ProgressStore.closeSession(prefs, prefs, "ru") { stamp }
        assertTrue("The injected first score commit must fail", failed.get())
        val expected = expectedScores()
        assertEquals("Russian Hard score after entry (checkpoint seed $checkpoint), cold start, and second cold start",
            listOf(if (retained) emptyMap() else expected, expected, expected),
            listOf(afterEntry, afterColdStart, scoreLists(prefs)))
    }

    @Test fun normalBloomEntryCannotOverwriteAChaoticCheckpointWhileBankingIsPending() = scenario { prefs, store, _ ->
        val gate = switchOff()
        try {
            f101Tap("home")
            f101Tap("mode:bloom")
            awaitBloomSettlement(prefs)
            println("F179 normal entry before releasing off task: held=${gate != null}, seed=${savedSeed(prefs)}")
        } finally {
            gate?.releaseAndJoin()
        }
        val replacement = runBlocking { store.bloom() }?.run
        assertEquals("Pending banking after normal Bloom entry (checkpoint seed ${replacement?.seed}, chaotic ${replacement?.chaotic})",
            expectedScores(), scoreLists(prefs))
    }

    @Test fun quickReenableDoesNotLetPendingBankingEndOrScoreANewChaoticRun() = scenario { prefs, store, _ ->
        var gate = switchOff()
        fun awaitReplacement(): BloomSave {
            waitUntil("Bloom wheel after re-enabling chaos", 10_000) { motionTagExists("wheel") }
            if (savedSeed(prefs) == oldSeed) {
                f101Tap("game-menu")
                f101Tap("menu-restart")
            }
            waitUntil("new chaotic checkpoint", 10_000) {
                savedSeed(prefs)?.let { it != oldSeed } == true
            }
            return requireNotNull(runBlocking { store.bloom() }).also { check(it.run.chaotic) }
        }
        val replacement = try {
            f101Tap("setting:chaos")
            f101Tap("chaos-on")
            f101Tap("home")
            f101Tap("mode:bloom")
            val fresh = try {
                awaitReplacement()
            } catch (timeout: ComposeTimeoutException) {
                // A save that waits for pending banking may proceed after the gate opens.
                val waiting = gate ?: throw timeout
                gate = null
                waiting.releaseAndJoin()
                awaitReplacement()
            }
            println("F179 chaotic replacement before releasing off task: held=${gate != null}, seed=${fresh.run.seed}")
            fresh
        } finally {
            gate?.releaseAndJoin()
        }
        val current = runBlocking { store.bloom() }
        assertEquals("Pending off action must keep the replacement live and bank only the old Russian Hard score",
            Triple(replacement.run.seed, null, expectedScores()), Triple(current?.run?.seed, current?.run?.ended, scoreLists(prefs)))
    }

    @Test fun quickReenableEndsTheOriginalRunWithBankingHeld() = quickReenableEndsOriginalRun(holdBanking = true)

    @Test fun quickReenableEndsTheOriginalRunWithBankingFree() = quickReenableEndsOriginalRun(holdBanking = false)

    private fun quickReenableEndsOriginalRun(holdBanking: Boolean) {
        val launch = mutableIntStateOf(0)
        scenario(launch = launch) { prefs, store, _ ->
            val gate = if (holdBanking) switchOff() else {
                f101Tap("setting:chaos")
                null
            }
            try {
                check(!store.chaos())
                f101Tap("setting:chaos")
                f101Tap("chaos-on")
                check(store.chaos())
                println("F179 quick re-enable: holdBanking=$holdBanking, held=${gate != null}")
            } finally {
                gate?.releaseAndJoin()
            }

            fun enterBloom(): Pair<Long?, Map<String, List<Int>>> {
                f101Tap("mode:bloom")
                waitUntil("Bloom opens a wheel or result", 10_000) {
                    motionTagExists("wheel") || motionTagExists("bloom-result")
                }
                val resumedOldSeed = if (motionTagExists("bloom-result")) null else {
                    val live = requireNotNull(runBlocking { store.bloom() })
                    live.run.seed.takeIf { it == oldSeed }
                }
                return resumedOldSeed to scoreLists(prefs)
            }

            f101Tap("home")
            val firstEntry = enterBloom()

            ProgressStore.closeSession(prefs, prefs, "ru") { stamp }
            runOnIdle { launch.intValue++ }
            waitUntil("Home ready after cold start", 10_000) { motionTagExists("home-screen") }
            val coldEntry = enterBloom()

            val expected = null to expectedScores()
            assertEquals("Quick off/on (holdBanking=$holdBanking): (resumed old seed, scores) before and after cold start",
                listOf(expected, expected), listOf(firstEntry, coldEntry))
        }
    }

    @Test fun staleSaveCannotRecreateOrRebankTheSwitchedOffRun() = afterSwitchOffBanking { prefs, store, stale ->
        val bankedCheckpoint = prefs.getString("ru:bloom-run", null)
        fun checkpointAndScores() =
            savedSeed(prefs).takeIf { prefs.getString("ru:bloom-run", null) != bankedCheckpoint } to scoreLists(prefs)

        runBlocking { store.saveBloom(stale, record = false, confirmed = null) }
        val afterSave = checkpointAndScores()
        val read = runBlocking { store.bloom() }
        val afterRead = checkpointAndScores()
        ProgressStore.closeSession(prefs, prefs, "ru") { stamp }
        val afterColdStart = checkpointAndScores()

        val expected = null to expectedScores()
        assertEquals("Stale save (next read seed ${read?.run?.seed}): (recreated seed, scores) after save, read, and cold start",
            listOf(expected, expected, expected), listOf(afterSave, afterRead, afterColdStart))
        assertTrue("The next read must not return the old run as live",
            read == null || read.run.seed != oldSeed || read.run.ended != null)
    }

    @Test fun staleVisibleEndCannotBankTheSwitchedOffRunAgain() = afterSwitchOffBanking { prefs, store, stale ->
        runBlocking { store.endBloom({ stamp }, visible = stale) }
        assertEquals("Ending the stale visible run must leave one Russian Hard score", expectedScores(), scoreLists(prefs))
    }

    private fun afterSwitchOffBanking(test: (SharedPreferences, ProgressStore, BloomSave) -> Unit) = scenario { prefs, store, _ ->
        val stale = requireNotNull(runBlocking { store.bloom() })
        check(stale.run.chaotic && stale.run.ended == null && stale.run.seed == oldSeed &&
            stale.run.tier == oldTier && stale.run.score == oldScore)
        switchOff()?.releaseAndJoin()
        check(!store.chaos())
        waitUntil("The switch-off task banks the run", 10_000) {
            scoreLists(prefs) == expectedScores()
        }
        test(prefs, store, stale)
    }

    private fun scenario(
        failFirstScore: Boolean = false,
        launch: MutableIntState? = null,
        test: AndroidComposeUiTest<ComponentActivity>.(SharedPreferences, ProgressStore, AtomicBoolean) -> Unit,
    ) = f101Window(F101Window(390, 844, 1f, "ru"), motionScale = 0f) { real ->
        val failed = AtomicBoolean()
        val prefs = object : SharedPreferences by real {
            override fun edit(): SharedPreferences.Editor {
                val editor = real.edit()
                return object : SharedPreferences.Editor by editor {
                    private var writesScore = false
                    override fun putString(key: String, value: String?) = apply {
                        if (key == "ru:bloom-top:hard") writesScore = true
                        editor.putString(key, value)
                    }
                    override fun putLong(key: String, value: Long) = apply { editor.putLong(key, value) }
                    override fun putBoolean(key: String, value: Boolean) = apply { editor.putBoolean(key, value) }
                    override fun putInt(key: String, value: Int) = apply { editor.putInt(key, value) }
                    override fun remove(key: String) = apply { editor.remove(key) }
                    override fun commit(): Boolean {
                        if (writesScore && failFirstScore && failed.compareAndSet(false, true)) return false
                        return editor.commit()
                    }
                }
            }
        }
        check(prefs.edit().putBoolean("chaos", true).putBoolean("tutorial-done", true).commit())
        val engine = requireNotNull(activity).assets.readEngine("ru")
        val store = ProgressStore(prefs, "ru")
        store.saveDifficulty(Tier.MEDIUM)
        val old = BloomRun.start(engine, oldSeed, stamp.wall, oldTier, chaotic = true).copy(score = oldScore)
        runBlocking { checkNotNull(store.saveBloom(BloomSave(old, stamp), false, null)) }
        setContent {
            key(launch?.intValue) { App(engine, prefs, { launchDate }, { stamp.wall }, { stamp.mono }, { stamp.boot }) }
        }
        waitUntil("Home ready", 10_000) { motionTagExists("home-screen") }
        f101Tap("settings")
        test(prefs, store, failed)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.switchOff(): F179IoGate.Pending? {
        val click = motionTag("setting:chaos").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        return runOnIdle { F179IoGate.capture { check(click()) } }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.awaitBloomSettlement(prefs: SharedPreferences) {
        try {
            waitUntil("Bloom publishes a fresh run, reports failure, or banks the old score", 10_000) {
                savedSeed(prefs)?.let { it != oldSeed } == true ||
                    motionTagExists("bloom-unavailable") || scoreLists(prefs) == expectedScores()
            }
        } catch (_: ComposeTimeoutException) {
            // Waiting for the pending bank is a valid response while its gate is closed.
        }
    }

    private fun savedSeed(prefs: SharedPreferences) =
        prefs.getString("ru:bloom-run", null)?.substringAfter('[')?.substringBefore(',')?.toLongOrNull()

    private fun expectedScores() = mapOf("ru HARD" to listOf(oldScore))

    private fun scoreLists(prefs: SharedPreferences) = buildMap {
        for (language in listOf("en", "ru")) for (tier in Tier.entries) {
            val scores = ProgressStore(prefs, language).bloomScores(tier).map { it.score }
            if (scores.isNotEmpty()) put("$language ${tier.name}", scores)
        }
    }
}

// Capture an IO dispatch made by the switch action before it acquires any save lock.
@Implements(className = "kotlinx.coroutines.scheduling.DefaultIoScheduler", isInAndroidSdk = false)
class F179IoGate {
    @RealObject private lateinit var dispatcher: Any

    @Implementation
    fun dispatch(context: CoroutineContext, block: Runnable) {
        val capture = pending.get()
        if (capture != null && capture.resume == null) {
            capture.job = context[Job]
            capture.resume = { dispatchDirectly(context, block) }
        } else dispatchDirectly(context, block)
    }

    private fun dispatchDirectly(context: CoroutineContext, block: Runnable) {
        Shadow.directlyOn<Void>(dispatcher, "kotlinx.coroutines.scheduling.DefaultIoScheduler", "dispatch",
            ClassParameter.from(CoroutineContext::class.java, context), ClassParameter.from(Runnable::class.java, block))
    }

    class Pending {
        var job: Job? = null
        var resume: (() -> Unit)? = null

        fun releaseAndJoin() {
            resume?.invoke()
            runBlocking { withTimeout(10_000) { job?.join() } }
        }
    }

    companion object {
        private val pending = ThreadLocal<Pending>()

        fun capture(action: () -> Unit): Pending? {
            val gate = Pending()
            pending.set(gate)
            try {
                action()
            } finally {
                pending.remove()
            }
            return gate.takeIf { it.resume != null }
        }
    }
}
