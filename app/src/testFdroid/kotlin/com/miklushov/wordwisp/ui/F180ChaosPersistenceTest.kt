package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Cell
import com.miklushov.wordwisp.engine.CustomResult
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.ShareCode
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w412dp-h900dp-port-notnight-mdpi")
class F180ChaosPersistenceTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val time = Stamp(1_796_241_600_000L, 100L, 1)
    private val tier = Tier.HARD
    private val score = 315

    @Test fun aChaoticCustomBoardCanResumeWithTheSwitchOff() {
        val store = ProgressStore(preferences())
        val (level, code) = custom(context.assets.readEngine("en"))
        val route = "custom:$code"
        store.rememberLevel(route, level, route)
        assertEquals(route, store.resumeRoute())
        store.saveSettings(store.settings().copy(chaos = false))
        assertEquals("saved Custom resume route while off", route, store.resumeRoute())
        assertEquals(level, store.level(route))
    }

    @Test fun aChaoticCustomPreviewCanLoadWithTheSwitchOff() {
        val store = ProgressStore(preferences())
        val fill = custom(context.assets.readEngine("en"))
        store.saveEditorFill(fill)
        assertEquals(fill, store.editorFill())
        store.saveSettings(store.settings().copy(chaos = false))
        assertEquals("saved Custom preview while off", fill, store.editorFill())
    }

    @Test fun aBankedChaoticBloomResultStaysVisibleWithoutRebanking() = runAndroidComposeUiTest<ComponentActivity> {
        val prefs = preferences()
        val engine = context.assets.readEngine("en")
        val store = ProgressStore(prefs)
        val ended = BloomRun.start(engine, 104L, time.wall, tier, true)
            .copy(hp = 0.0, ended = time.wall, score = score)
        runBlocking { checkNotNull(store.saveBloom(BloomSave(ended, time), record = true, confirmed = null)) }
        assertEquals(listOf(score), store.bloomScores(tier).map { it.score })
        setContent { App(prefs, { launchDate }, { time.wall }, { time.mono }, { time.boot }) { Result.success(engine) } }
        waitUntil("Home", 10_000) { motionTagExists("home-screen") }
        f101Tap("settings")
        f101Tap("setting:chaos")
        f101Tap("home")
        f101Tap("mode:bloom")
        waitUntil("Bloom settles", 10_000) {
            motionTagExists("wheel") || motionTagExists("bloom-result") || motionTagExists("bloom-unavailable")
        }
        assertEquals("The previously finished chaotic run stays banked once", listOf(score), store.bloomScores(tier).map { it.score })
        assertEquals("saved Bloom result should still be shown", true, motionTagExists("bloom-result"))
    }

    @Test fun anAlreadyBankedScoreSurvivesRepeatedColdClose() {
        val prefs = preferences()
        val store = ProgressStore(prefs)
        val engine = context.assets.readEngine("en")
        val ended = BloomRun.start(engine, 104L, time.wall, tier, true)
            .copy(hp = 0.0, ended = time.wall, score = score)
        runBlocking { checkNotNull(store.saveBloom(BloomSave(ended, time), record = true, confirmed = null)) }
        repeat(2) {
            ProgressStore.closeSession(prefs, prefs, "en") { time }
            assertEquals("cold close clears the result checkpoint", null, runBlocking { store.bloom() })
            assertEquals("cold close preserves exactly one score", listOf(score), store.bloomScores(tier).map { it.score })
        }
    }

    @Test fun chaoticBloomContinuesAndBanksOnlyAtNaturalEnd() =
        f101Window(F101Window(412, 900, 1f, "ru"), motionScale = 0f) { prefs ->
            check(prefs.edit().putBoolean("tutorial-done", true).commit())
            val engine = context.assets.readEngine("ru")
            val store = ProgressStore(prefs, "ru")
            store.saveSettings(store.settings().copy(chaos = true))
            val original = BloomRun.start(engine, 104L, time.wall, tier, true).copy(score = score)
            runBlocking { checkNotNull(store.saveBloom(BloomSave(original, time), record = false, confirmed = null)) }
            val clock = mutableLongStateOf(time.mono)
            setContent { App(prefs, { launchDate }, { time.wall }, { clock.longValue }, { time.boot }) { Result.success(engine) } }
            waitUntil("Home", 10_000) { motionTagExists("home-screen") }
            f101Tap("settings")
            f101Tap("setting:chaos")
            f101Tap("home")
            f101Tap("mode:bloom")
            waitUntil("Bloom resumes", 10_000) { motionTagExists("wheel") || motionTagExists("bloom-result") }
            val resumed = runBlocking { store.bloom() }?.run
            assertEquals("Bloom seed, score and mode after switch-off", Triple(original.seed, score, true),
                resumed?.let { Triple(it.seed, it.score, it.chaotic) })
            assertEquals(null, resumed?.ended)
            assertScores(prefs, emptyList())
            runOnIdle { clock.longValue += 1_000_000 }
            waitUntil("natural end result", 10_000) { motionTagExists("bloom-result") }
            assertEquals(original.seed, runBlocking { store.bloom() }?.run?.seed)
            assertScores(prefs, listOf(score))
            f101Tap("bloom-again")
            waitUntil("new Bloom wheel", 10_000) { motionTagExists("wheel") }
            val newRun = checkNotNull(runBlocking { store.bloom() }).run
            assertEquals("new Bloom mode, score and liveness", Triple(false, 0, null),
                Triple(newRun.chaotic, newRun.score, newRun.ended))
            assertEquals("new run uses a different seed", false, newRun.seed == original.seed)
            assertScores(prefs, listOf(score))
        }

    private fun assertScores(prefs: SharedPreferences, expected: List<Int>) {
        for (language in listOf("en", "ru")) for (runTier in Tier.entries) {
            assertEquals("scores for $language $runTier", if (language == "ru" && runTier == tier) expected
                else emptyList<Int>(), ProgressStore(prefs, language).bloomScores(runTier).map { it.score })
        }
    }

    private fun preferences(): SharedPreferences = context.getSharedPreferences("f180", Context.MODE_PRIVATE).also {
        check(it.edit().clear().putBoolean("yo", false).currentTestInstall().putString("game-language", "en")
            .putBoolean("tutorial-done", true).putBoolean("sound", false).putBoolean("haptics", false).commit())
        ProgressStore(it).saveSettings(GameSettings(chaos = true, sound = false, haptics = false))
    }

    private fun custom(engine: Engine): Pair<Level, String> {
        val shape = (0..4).flatMap { listOf(Cell(2, it), Cell(it, 2)) }.toSet()
        val fill = engine.custom(shape, 1, true) as CustomResult.Filled
        return fill.level to ShareCode.encode(shape, 1, engine.language, true)
    }
}
