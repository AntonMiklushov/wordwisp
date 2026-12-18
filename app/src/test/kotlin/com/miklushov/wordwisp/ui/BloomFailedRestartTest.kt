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
    @Test fun oldScoreSurvivesFailedStartOverThenHomeThenBloom() = f101Window { prefs ->
        val engine = requireNotNull(activity).assets.readEngine("en")
        val stamp = Stamp(1796241600000L, 100L, null)
        val store = ProgressStore(prefs)
        val original = BloomRun.start(engine, 104, stamp.wall).copy(score = 311)
        runBlocking { checkNotNull(store.saveBloom(BloomSave(original, stamp), false, null)) }
        val failing = object : SharedPreferences by prefs {
            override fun edit(): SharedPreferences.Editor {
                val real = prefs.edit()
                return object : SharedPreferences.Editor by real {
                    private var score = false
                    override fun remove(key: String?) = apply { real.remove(key) }
                    override fun putString(key: String?, value: String?) = apply {
                        score = score || key == "bloom-top"
                        real.putString(key, value)
                    }
                    override fun commit() = !score && real.commit()
                }
            }
        }
        setContent { App(engine, failing, { launchDate }, { stamp.wall }, { stamp.mono }, { stamp.boot }) }
        waitUntil(timeoutMillis = 10_000) { motionTagExists("home-screen") }
        f101Tap("mode:bloom")
        waitUntil(timeoutMillis = 10_000) { motionTagExists("wheel") }
        f101Tap("game-menu")
        f101Tap("menu-restart")
        waitUntil(timeoutMillis = 10_000) { motionTagExists("bloom-unavailable") }
        onNodeWithText("Home").performClick()
        waitUntil(timeoutMillis = 10_000) { motionTagExists("home-screen") }
        f101Tap("mode:bloom")
        waitUntil(timeoutMillis = 10_000) { motionTagExists("wheel") }
        val saved = runBlocking { store.bloom() }?.run
        assertEquals("The old run must still be there", original.seed to 311, saved?.seed to saved?.score)
    }
}
