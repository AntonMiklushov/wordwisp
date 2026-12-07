package com.miklushov.wordwisp.ui

import androidx.compose.ui.test.*
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.engine.CustomResult
import com.miklushov.wordwisp.engine.ShareCode
import com.miklushov.wordwisp.launchDate
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w412dp-h900dp-port-notnight-mdpi")
internal class F191FdroidStoreOracleTest : F191StoreFixture() {
    @Test fun fdroidRestoresPlayDataAndCanConfirmChaos() {
        var before = emptyMap<String, Any?>()
        var scores = emptyList<Int>()
        launch(seed = { prefs, store ->
            seedDaily(store)
            val normal = engine.endless(tier, index, salt)
            store.rememberLevel(endless, normal)
            val code = ShareCode.encode(shape, 1, "en")
            val custom = (engine.custom(shape, 1) as CustomResult.Filled).level
            store.saveEditorShape(shape)
            store.saveEditorFill(custom to code)
            store.rememberLevel("custom:$code", custom)
            store.finish("custom:$code", null, launchDate, GameProgress(shape), 12_000)
            seedBloom(store, live = false)
            scores = store.bloomScores(tier).map { it.score }
            before = prefs.all.filterKeys {
                it.startsWith("daily:") || it.startsWith("result:") || it.startsWith("progress:") ||
                    it.startsWith("level:") || it.startsWith("custom-editor:") || it in setOf("endless-salt", "index:MEDIUM")
            }
        }) { prefs, store ->
            fun verify(actual: Map<String, *>) = assertEquals("Play saves survive the fdroid launch", before, actual)
            val retained = prefs.all.filterKeys { it in before }
            verify(retained)
            mutation { verify(retained - "result:daily:0") }
            assertEquals("Bloom history survives the fdroid launch", scores, store.bloomScores(tier).map { it.score })
            f101Tap("settings")
            motionTag(tile).assertIsOff().assertIsEnabled()
            notes.values.forEach { onNodeWithText(it, useUnmergedTree = true).assertDoesNotExist() }
            f101Tap(tile)
            await("chaos-confirm")
            assertFalse("Confirmation has not been accepted", store.chaos())
            f101Tap("chaos-on")
            motionTag(tile).assertIsOn()
            assertTrue("fdroid persists confirmed chaos", store.chaos())
            verify(prefs.all.filterKeys { it in before })
        }
    }

    @Test fun fdroidCustomCodeShare() = share("custom", F191_FDROID_RELEASES)
    @Test fun fdroidCustomResultShare() = share("custom-result", F191_FDROID_RELEASES)
}
