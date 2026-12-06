package com.miklushov.wordwisp.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.readEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class F174BloomTierLabelTest {
    @Test fun englishResultNamesHardWhenEasyIsSelected() = resultNamesHard("en", "Hard")

    @Test fun russianResultNamesHardWhenEasyIsSelected() = resultNamesHard("ru", "Сложный")

    private fun resultNamesHard(language: String, hard: String) = f101Window(F101Window(390, 844, 1f, language)) { prefs ->
        val engine = requireNotNull(activity).assets.readEngine(language)
        val stamp = Stamp(1796241600000L, 100L, null)
        val run = BloomRun.start(engine, 104, stamp.wall, Tier.HARD).copy(score = 311, hp = 0.0, ended = stamp.wall)
        runBlocking { checkNotNull(ProgressStore(prefs, language).saveBloom(BloomSave(run, stamp), true, null)) }

        f101App(prefs)
        f101SelectTier(Tier.EASY)
        f101Tap("mode:bloom")
        waitUntil("Bloom result appears", 10_000) { motionTagExists("bloom-result") }
        val page = hasTestTag("bloom-result")
        val labels = onAllNodes(page or hasAnyAncestor(page), useUnmergedTree = true)
            .fetchSemanticsNodes().flatMap(::f101Labels).distinct()
        assertTrue("Hard result with Easy selected should display its tier '$hard'. Labels: $labels",
            labels.any { hard in it })
    }
}
