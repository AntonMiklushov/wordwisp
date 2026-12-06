package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.activity.ComponentActivity
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.semantics.SemanticsActions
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test fun aChaoticCustomBoardLoadedWhileOffIsDiscarded() {
        val store = ProgressStore(preferences())
        val (level, code) = custom(context.assets.readEngine("en"))
        val route = "custom:$code"
        store.rememberLevel(route, level, route)
        assertEquals(route, store.resumeRoute())
        store.saveSettings(store.settings().copy(chaos = false))
        assertNull(store.resumeRoute())
        store.saveSettings(store.settings().copy(chaos = true))
        assertNull("A Custom board discarded during an off-state resume cannot return", store.resumeRoute())
    }

    @Test fun aChaoticCustomPreviewLoadedWhileOffIsDiscarded() {
        val store = ProgressStore(preferences())
        val fill = custom(context.assets.readEngine("en"))
        store.saveEditorFill(fill)
        assertEquals(fill, store.editorFill())
        store.saveSettings(store.settings().copy(chaos = false))
        assertNull(store.editorFill())
        store.saveSettings(store.settings().copy(chaos = true))
        assertNull("A Custom preview discarded during an off-state load cannot return", store.editorFill()?.second)
    }

    @Test fun aBankedChaoticBloomResultDoesNotReopenWhenTheSwitchIsOff() = runAndroidComposeUiTest<ComponentActivity> {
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
        assertTrue("Bloom must open a new normal wheel with the switch off; old result shown=${motionTagExists("bloom-result")}",
            motionTagExists("wheel") && !motionTagExists("bloom-result"))
    }

    @Test
    @Config(shadows = [F179IoGate::class], instrumentedPackages = ["kotlinx.coroutines.scheduling"])
    fun recreatingSettingsCannotCancelBanking() = runAndroidComposeUiTest<ComponentActivity> {
        val prefs = preferences()
        val engines = listOf("en", "ru").associateWith { context.assets.readEngine(it) }
        val stores = engines.keys.associateWith { ProgressStore(prefs, it) }
        val generation = mutableIntStateOf(0)
        for ((language, engine) in engines) {
            val run = BloomRun.start(engine, 104L, time.wall, tier, true).copy(score = score)
            runBlocking { checkNotNull(stores.getValue(language).saveBloom(BloomSave(run, time), false, null)) }
        }
        setContent {
            key(generation.intValue) {
                App(prefs, { launchDate }, { time.wall }, { time.mono }, { time.boot }) {
                    Result.success(engines.getValue(it))
                }
            }
        }
        waitUntil("Home", 10_000) { motionTagExists("home-screen") }
        f101Tap("settings")
        val click = motionTag("setting:chaos").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        val pending = runOnIdle { F179IoGate.capture { check(click()) } }
        try {
            runOnIdle { generation.intValue++ }
            waitUntil("Recreated Home", 10_000) { motionTagExists("home-screen") }
        } finally {
            pending?.releaseAndJoin()
        }
        // A durable, independently scheduled bank is allowed to finish after recreation.
        val banked = { stores.mapValues { (_, store) -> store.bloomScores(tier).map { it.score } } }
        val expected = mapOf("en" to listOf(score), "ru" to listOf(score))
        val deadline = System.nanoTime() + 5_000_000_000L
        while (banked() != expected && System.nanoTime() < deadline) waitForIdle()
        assertEquals("Recreating Settings after switch-off must still bank both checkpoints", expected, banked())
    }

    @Test fun observePlayerScreenWhenMountedBloomSaveBecomesOutlived() = runAndroidComposeUiTest<ComponentActivity> {
        val prefs = preferences()
        val engine = context.assets.readEngine("en")
        val store = ProgressStore(prefs)
        val clock = mutableLongStateOf(time.mono)
        setContent { App(prefs, { launchDate }, { time.wall }, { clock.longValue }, { time.boot }) { Result.success(engine) } }
        waitUntil("Home", 10_000) { motionTagExists("home-screen") }
        f101Tap("mode:bloom")
        waitUntil("live Bloom checkpoint", 10_000) { motionTagExists("wheel") && prefs.contains("bloom-run") }
        // Inject the timing at the already-mounted UI, with the store switched independently.
        runOnIdle {
            store.saveSettings(store.settings().copy(chaos = false))
            clock.longValue += 1_000_000L
        }
        waitUntil("rejected stale save", 10_000) { motionTagExists("bloom-unavailable") }
        motionTag("bloom-unavailable").assertIsDisplayed()
        motionTag("home").assertIsDisplayed()
        assertEquals(listOf(0), store.bloomScores().map { it.score })
        println("F180: rejected stale checkpoint banks once; the mounted player sees Bloom unavailable and Home")
    }

    private fun preferences(): SharedPreferences = context.getSharedPreferences("f180", Context.MODE_PRIVATE).also {
        check(it.edit().clear().currentTestInstall().putString("game-language", "en")
            .putBoolean("tutorial-done", true).putBoolean("sound", false).putBoolean("haptics", false).commit())
        ProgressStore(it).saveSettings(GameSettings(chaos = true, sound = false, haptics = false))
    }

    private fun custom(engine: Engine): Pair<Level, String> {
        val shape = (0..4).flatMap { listOf(Cell(2, it), Cell(it, 2)) }.toSet()
        val fill = engine.custom(shape, 1, true) as CustomResult.Filled
        return fill.level to ShareCode.encode(shape, 1, engine.language, true)
    }
}
