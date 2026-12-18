package com.miklushov.wordwisp.ui

import android.content.SharedPreferences
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class BloomFailedRestartTest {
    @Test fun oldScoreSurvivesFailedStartOverThenHomeThenBloom() = restart()
    @Test fun expiryAfterFailedRestartBanksOnce() = restart(expire = true)
    @Test fun failedFreshSaveDoesNotDuplicateScore() = restart(fresh = true)
    @Test fun repeatingEndCannotDuplicateScores() = f101Window { prefs ->
        val engine = requireNotNull(activity).assets.readEngine("en")
        val stamp = Stamp(1796241600000L, 100L, null)
        for (chaotic in listOf(false, true)) {
            val store = ProgressStore(prefs)
            val run = BloomRun.start(engine, 104, stamp.wall, com.miklushov.wordwisp.engine.Tier.MEDIUM, chaotic)
            val visible = BloomSave(run.copy(score = 311), stamp)
            runBlocking {
                check(prefs.edit().remove("bloom-top").commit())
                checkNotNull(store.saveBloom(visible, false, null))
                repeat(2) { store.endBloom({ stamp }, visible) }
                repeat(2) { ProgressStore.closeSession(prefs, prefs, "en") { stamp.copy(mono = 500000, wall = stamp.wall + 500000) } }
                assertEquals(listOf(311), store.bloomScores().map { it.score })
            }
        }
    }

    private fun restart(expire: Boolean = false, fresh: Boolean = false) = f101Window { prefs ->
        val engine = requireNotNull(activity).assets.readEngine("en")
        val stamp = Stamp(1796241600000L, 100L, null)
        val store = ProgressStore(prefs)
        val original = BloomRun.start(engine, 104, stamp.wall).copy(score = 311)
        runBlocking { checkNotNull(store.saveBloom(BloomSave(original, stamp), false, null)) }
        var fail = true
        var time = stamp
        val failing = object : SharedPreferences by prefs {
            override fun edit(): SharedPreferences.Editor {
                val real = prefs.edit()
                return object : SharedPreferences.Editor by real {
                    private var score = false
                    override fun remove(key: String?) = apply { real.remove(key) }
                    override fun putString(key: String?, value: String?) = apply {
                        score = score || key == (if (fresh) "bloom-run" else "bloom-top")
                        real.putString(key, value)
                    }
                    override fun commit(): Boolean {
                        val ok = real.commit()
                        return ok && !(fail && score)
                    }
                }
            }
        }
        setContent { App(engine, failing, { launchDate }, { time.wall }, { time.mono }, { stamp.boot }) }
        waitUntil(timeoutMillis = 10_000) { motionTagExists("home-screen") }
        f101Tap("mode:bloom")
        waitUntil(timeoutMillis = 10_000) { motionTagExists("wheel") }
        f101Tap("game-menu")
        f101Tap("menu-restart")
        waitUntil(timeoutMillis = 10_000) { motionTagExists("bloom-unavailable") }
        fail = false
        if (expire) time = stamp.copy(mono = 500000, wall = stamp.wall + 500000)
        if (fresh) assertEquals(null, runBlocking { store.bloom() })
        onNodeWithText("Home").performClick()
        waitUntil(timeoutMillis = 10_000) { motionTagExists("home-screen") }
        f101Tap("mode:bloom")
        waitUntil(timeoutMillis = 10_000) { motionTagExists(if (expire) "bloom-result" else "wheel") }
        val saved = runBlocking { store.bloom() }?.run
        assertEquals(if (expire || fresh) listOf(311) else emptyList<Int>(), store.bloomScores().map { it.score })
        if (!fresh) assertEquals("The old run must still be there", original.seed to 311, saved?.seed to saved?.score)
    }
}
