package com.miklushov.wordwisp.ui

import android.content.SharedPreferences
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
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class F171BloomRestartTest {
    @Test fun restartDoesNotDiscardTheOldScoreWhenBankingFails() = f101Window { prefs ->
        val engine = requireNotNull(activity).assets.readEngine("en")
        val stamp = Stamp(1796241600000L, 100L, null)
        val original = BloomRun.start(engine, 104, stamp.wall).copy(score = 311)
        val store = ProgressStore(prefs)
        runBlocking { checkNotNull(store.saveBloom(BloomSave(original, stamp), false, null)) }
        val failed = AtomicBoolean()
        val failing = object : SharedPreferences by prefs {
            override fun edit(): SharedPreferences.Editor {
                val writer = prefs.edit()
                return object : SharedPreferences.Editor by writer {
                    private var addsScore = false

                    override fun remove(key: String?): SharedPreferences.Editor {
                        writer.remove(key)
                        return this
                    }

                    override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                        if (key == "bloom-top") addsScore = true
                        writer.putString(key, value)
                        return this
                    }

                    override fun commit(): Boolean {
                        if (addsScore && failed.compareAndSet(false, true)) return false
                        return writer.commit()
                    }
                }
            }
        }
        setContent { App(engine, failing, { launchDate }, { stamp.wall }, { stamp.mono }, { stamp.boot }) }
        waitUntil("Home is ready", 10_000) { motionTagExists("home-screen") }
        f101SelectTier(Tier.EASY)
        f101Tap("mode:bloom")
        waitUntil("resumed Medium wheel", 10_000) { motionTagExists("wheel") }
        f101Tap("game-menu")
        waitUntil("restart action", 10_000) { motionTagExists("menu-restart") }
        f101Tap("menu-restart")
        waitUntil("the score write has failed", 10_000) { failed.get() }
        try {
            waitUntil("restart publishes a new board or reports failure", 2_000) {
                runBlocking { store.bloom() }?.run?.seed != original.seed || motionTagExists("bloom-unavailable")
            }
        } catch (_: ComposeTimeoutException) {
            // Keeping the old run is also a safe recovery.
        }
        val restored = runBlocking { store.bloom() }?.run
        val savedScores = store.bloomScores().map { it.score }
        assertEquals("Restart must retain the old score in the run or bank it in Medium " +
            "(saved run ${restored?.seed}, Medium scores $savedScores)",
            true, (restored?.seed == original.seed && restored.score == 311) || 311 in savedScores)
    }
}
