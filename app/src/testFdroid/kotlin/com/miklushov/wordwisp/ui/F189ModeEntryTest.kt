package com.miklushov.wordwisp.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.performTextReplacement
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Cell
import com.miklushov.wordwisp.engine.CustomResult
import com.miklushov.wordwisp.engine.ShareCode
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class F189ModeEntryTest {
    @Test fun russianEditorAndImportAfterChangingLanguage() = custom("en", "ru")
    @Test fun englishEditorAndImportAfterChangingLanguage() = custom("ru", "en")

    private fun custom(from: String, language: String) = f101Window(F101Window(390, 844, 1f, from)) { prefs ->
        check(prefs.edit().putBoolean("yo", false).putBoolean("tutorial-done", true).commit())
        val engine = requireNotNull(activity).assets.readEngine(language)
        val oldEngine = requireNotNull(activity).assets.readEngine(from)
        val store = ProgressStore(prefs, language)
        val shape = (0..4).flatMap { listOf(Cell(2, it), Cell(it, 2)) }.toSet()
        val code = ShareCode.encode(shape, 1, language, true)
        val preview = (engine.custom(shape, 1, true) as CustomResult.Filled).level to code
        store.saveEditorShape(shape)
        store.saveEditorFill(preview)
        store.saveSettings(store.settings().copy(chaos = true))
        setContent { App(prefs, { launchDate }) { Result.success(if (it == language) engine else oldEngine) } }
        waitUntil("Home", 10_000) { motionTagExists("settings") }
        f101Tap("settings")
        f101Tap("setting:chaos")
        f101Tap("setting:language")
        f101Tap("home")
        f101Tap("custom")
        waitUntil("saved preview", 10_000) { motionTagExists("play-custom") }
        assertEquals("preview survives switch and language changes", preview, store.editorFill())

        motionTag("code-input").performTextReplacement(code)
        f101Tap("import")
        motionTag("chaos-confirm").assertExists()
        f101Tap("chaos-cancel")
        assertFalse(store.chaos())
        assertEquals("Cancel preserves existing preview", preview, store.editorFill())
        f101Tap("generate")
        waitUntil("new preview", 10_000) { store.editorFill()?.second?.let { it != code } == true }
        val (normal, generated) = checkNotNull(store.editorFill())
        val decoded = ShareCode.decode(generated)
        assertEquals(language, decoded.language)
        assertFalse("new editor generation follows switch", decoded.chaotic)
        assertEquals(CustomResult.Filled(normal), engine.custom(decoded.cells, decoded.seed))

        f101Tap("import")
        f101Tap("chaos-on")
        waitUntil("imported board opens", 10_000) { motionTagExists("wheel") }
        assertTrue("Turn on persists the global switch", store.chaos())
        assertEquals(preview.first, store.level("custom:$code"))
    }

    @Test fun englishBloomStartOverBanksTheOldTierAndUsesTheNewSwitch() = restart("en")
    @Test fun russianBloomStartOverBanksTheOldTierAndUsesTheNewSwitch() = restart("ru")

    private fun restart(language: String) = f101Window(F101Window(390, 844, 1f, language)) { prefs ->
        val stamp = Stamp(1_796_241_600_000L, 100L, 1)
        val tier = Tier.HARD
        val score = 315
        val engine = requireNotNull(activity).assets.readEngine(language)
        val store = ProgressStore(prefs, language)
        check(prefs.edit().putBoolean("yo", false).putBoolean("tutorial-done", true).commit())
        store.saveSettings(store.settings().copy(chaos = true))
        val original = BloomRun.start(engine, 104L, stamp.wall, tier, true).copy(score = score)
        runBlocking { checkNotNull(store.saveBloom(BloomSave(original, stamp), false, null)) }
        setContent { App(prefs, { launchDate }, { stamp.wall }, { stamp.mono }, { stamp.boot }) { Result.success(engine) } }
        waitUntil("Home", 10_000) { motionTagExists("settings") }
        f101Tap("settings")
        f101Tap("setting:chaos")
        f101Tap("home")
        f101Tap("mode:bloom")
        waitUntil("Bloom wheel", 10_000) { motionTagExists("wheel") }
        assertEquals(original, runBlocking { store.bloom() }?.run)
        assertEquals(emptyList<Int>(), store.bloomScores(tier).map { it.score })
        f101Tap("game-menu")
        f101Tap("menu-restart")
        waitUntil("new Bloom run", 10_000) { runBlocking { store.bloom() }?.run?.seed == stamp.wall }
        val fresh = checkNotNull(runBlocking { store.bloom() }).run
        assertFalse(fresh.chaotic)
        assertEquals(Tier.MEDIUM, fresh.tier)
        for (lang in listOf("en", "ru")) for (recordTier in Tier.entries) {
            val expected = if (lang == language && recordTier == tier) listOf(score) else emptyList()
            assertEquals("$lang $recordTier banking", expected, ProgressStore(prefs, lang).bloomScores(recordTier).map { it.score })
        }
    }
}
