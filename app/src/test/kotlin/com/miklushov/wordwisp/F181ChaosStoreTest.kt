package com.miklushov.wordwisp

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Tier
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class F181ChaosStoreTest {
    private val stamp = Stamp(1_796_241_600_000L, 100L, 1)
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private fun prefs() = context.getSharedPreferences("f181-${System.nanoTime()}", Context.MODE_PRIVATE)
        .also { check(it.edit().putBoolean("chaos", true).commit()) }
    private fun off(p: android.content.SharedPreferences) {
        val s = ProgressStore(p, "en")
        s.saveSettings(s.settings().copy(chaos = false))
    }

    /** Spec: "After it goes off, no chaotic run is shown in either language". A finished chaotic run sits on its game-over page. */
    @Test fun finishedChaoticRunIsNotShownAfterSwitchOff() {
        val p = prefs()
        val engine = context.assets.readEngine("en")
        val store = ProgressStore(p, "en")
        val run = BloomRun.start(engine, 5L, stamp.wall, Tier.MEDIUM, true).copy(score = 50, hp = 0.0, ended = stamp.wall)
        runBlocking { checkNotNull(store.saveBloom(BloomSave(run, stamp, epoch = store.chaosEpoch()), record = true, confirmed = null)) }
        off(p)
        runBlocking { ProgressStore(p, "en").endChaoticBloom() }
        val shown = runBlocking { ProgressStore(p, "en").bloom() }
        assertTrue("A chaotic run (seed ${shown?.run?.seed}, ended=${shown?.run?.ended}) is served by bloom() with the switch off", shown?.run?.chaotic != true)
        assertEquals("banked once", listOf(50), ProgressStore(p, "en").bloomScores(Tier.MEDIUM).map { it.score })
    }

    /** Spec: "Switching back on does not restore a discarded board." */
    @Test fun chaoticBoardIsNotRestoredByQuickOffOn() {
        val p = prefs()
        val engine = context.assets.readEngine("en")
        val store = ProgressStore(p, "en")
        val level = runBlocking { store.endless(engine, Tier.EASY, 10) }
        assertNotNull(store.level("endless:EASY:10"))
        off(p)
        assertNull("hidden while off", ProgressStore(p, "en").level("endless:EASY:10"))
        val s = ProgressStore(p, "en"); s.saveSettings(s.settings().copy(chaos = true))
        assertNull("the board made before the switch went off came back on re-enable (${level.root})", ProgressStore(p, "en").level("endless:EASY:10"))
    }

    /** Killed between saveSettings and the banking task: both languages are banked once at cold start. */
    @Test fun killedAfterSwitchOffBanksBothLanguagesOnce() {
        val p = prefs()
        val engine = context.assets.readEngine("en")
        val ru = context.assets.readEngine("ru")
        for ((code, e, score) in listOf(Triple("en", engine, 70), Triple("ru", ru, 80))) {
            val store = ProgressStore(p, code)
            val run = BloomRun.start(e, 9L, stamp.wall, Tier.HARD, true).copy(score = score)
            runBlocking { checkNotNull(store.saveBloom(BloomSave(run, stamp, epoch = 0), record = false, confirmed = null)) }
        }
        off(p)
        repeat(2) { ProgressStore.closeSession(p, p, "en") { stamp } }
        assertEquals(listOf(70), ProgressStore(p, "en").bloomScores(Tier.HARD).map { it.score })
        assertEquals(listOf(80), ProgressStore(p, "ru").bloomScores(Tier.HARD).map { it.score })
    }
}
