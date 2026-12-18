package com.miklushov.wordwisp

import android.content.Context
import com.miklushov.wordwisp.engine.BloomRun
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class BloomHintSaveTest {
    // A run whose only found word was solved by hints has no longest word; rejecting it loses the run.
    @Test fun aRunSolvedOnlyByHintsIsNotLostOnReload() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences("hint-save", Context.MODE_PRIVATE)
        val engine = context.assets.readEngine("en")
        var run = BloomRun.start(engine, 1, 1).copy(hp = 1.0)
        val slot = run.stage.words.first()
        for (cell in slot.cells()) run = run.hint(engine, cell, 1).first
        assertEquals(setOf(slot.word) to "", run.found to run.longest)
        val store = ProgressStore(prefs)
        store.saveBloom(BloomSave(run, Stamp(1, 1, 1)), false, confirmed = null)
        assertEquals(run, store.bloom()?.run)
    }
}
