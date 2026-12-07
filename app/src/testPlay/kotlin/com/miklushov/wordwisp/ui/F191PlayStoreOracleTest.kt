package com.miklushov.wordwisp.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.*
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.*
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w412dp-h900dp-port-notnight-mdpi")
internal class F191PlayStoreOracleTest : F191StoreFixture() {
    @Test fun playSettingsEnglish() = playSettings("en")
    @Test fun playSettingsRussian() = playSettings("ru")

    private fun playSettings(language: String) = launch(language, chaos = true) { prefs, store ->
        f101Tap("settings")
        val setting = motionTag(tile).assertIsDisplayed()
        val before = prefs.getBoolean("chaos", false)
        setting.performTouchInput { click() }
        waitForIdle()
        // Collect the contract together so a missing note does not mask an enabled switch.
        val state = setting.fetchSemanticsNode().config[SemanticsProperties.ToggleableState]
        val note = onAllNodesWithText(notes.getValue(language), useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals("Play Settings ($language): off, disabled, no confirmation, exact note",
            listOf(ToggleableState.Off, false, false, 1, before, false),
            listOf(state, isEnabled().matches(setting.fetchSemanticsNode()), motionTagExists("chaos-confirm"), note.size,
                prefs.getBoolean("chaos", false), store.chaos()))
        val noteBounds = onNodeWithText(notes.getValue(language), useUnmergedTree = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("Play note is below the chaos tile", noteBounds.top >= setting.fetchSemanticsNode().boundsInRoot.bottom)
    }

    @Test fun playReadsStaleChaosAsOff() {
        val prefs = preferences()
        assertFalse("Play must read an fdroid chaos=true preference as off", ProgressStore(prefs).chaos())
    }

    @Test fun playNewEndlessIsNormal() = launch(chaos = true) { _, store ->
        check(store.level(endless) == null)
        f101Tap("mode:endless")
        await("wheel")
        waitUntil("Endless saved", 20_000) { store.activeRoute() == endless }
        assertNormalEndless(store)
    }

    @Test fun playNewBloomIsNormal() = launch(chaos = true) { _, store ->
        f101Tap("mode:bloom")
        await("wheel")
        val fresh = runBlocking { store.bloom() }?.run
        assertEquals("A new Play Bloom run must be normal with stale chaos=true", false, fresh?.chaotic)
    }

    @Test fun playNewCustomIsNormal() = launch(chaos = true, seed = { _, store ->
        store.saveEditorShape(shape)
    }) { _, store ->
        f101Tap("custom")
        f101Tap("generate")
        await("play-custom")
        val (level, code) = requireNotNull(store.editorFill())
        val decoded = ShareCode.decode(code)
        assertFalse("A new Play Custom preview must have a normal code", decoded.chaotic)
        assertEquals("A new Play Custom preview must have the normal board for its seed",
            CustomResult.Filled(level), engine.custom(decoded.cells, decoded.seed))
        f101Tap("play-custom")
        await("wheel")
        assertEquals(level, store.level("custom:$code"))
    }

    @Test fun playRejectsChaoticImportWithSwitchOff() = rejectImport(false)
    @Test fun playRejectsChaoticImportWithStaleSwitchOn() = rejectImport(true)

    @Test fun playRejectsOlderChaoticCodeAsUnavailable() = rejectImport(false, olderCode = true)

    private fun rejectImport(stale: Boolean, olderCode: Boolean = false) = launch(chaos = stale) { _, store ->
        val current = ShareCode.encode(shape, 1, "en", true)
        val code = if (olderCode) {
            val decoded = ShareCode.decode(current)
            ShareCode.encode(decoded.copy(genVersion = (decoded.genVersion + 15) % 16))
        } else current
        f101Tap("custom")
        motionTag("code-input").performTextReplacement(code)
        f101Tap("import")
        waitUntil("import outcome", 20_000) {
            listOf("chaos-confirm", "code-error", "wheel").any { motionTagExists(it) }
        }
        assertFalse("Play offered Turn on for a chaotic import", motionTagExists("chaos-on"))
        assertFalse("Play opened a board for a chaotic import", motionTagExists("wheel"))
        assertFalse("Play showed a preview for a chaotic import", motionTagExists("play-custom"))
        assertNull("Play saved a board for a chaotic import", store.level("custom:$code"))
        motionTag("code-error").assertTextContains("This grid code is unavailable in this version.")
    }

    @Test fun playReplacesUnstartedEndless() = replaceEndless(false)
    @Test fun playReplacesStartedEndless() = replaceEndless(true)

    private fun replaceEndless(started: Boolean) = launch(chaos = true, seed = { prefs, store ->
        seedDaily(store)
        val level = engine.endless(tier, index, salt, true)
        check(level != engine.endless(tier, index, salt))
        check(prefs.edit().putString("level:$endless", level.encode(chaotic = true)).apply {
            if (started) putString("shown:endless:MEDIUM", endless)
        }.commit())
        if (started) store.saveProgress(endless, GameProgress(level.words.first().cells().toSet()), endless, 5_000)
    }) { prefs, store ->
        f101Tap("mode:endless")
        await("wheel")
        waitUntil("Endless reopened", 20_000) { store.activeRoute() == endless }
        assertNormalEndless(store)
        assertEquals("Endless index, completed count and salt survive upgrade",
            Triple(index, index, salt), Triple(store.endlessIndex(tier), store.endlessSolved(tier), prefs.getLong("endless-salt", 0)))
        assertEquals("Daily result and streak survive upgrade", 10L to 1, store.result("daily:0")?.seconds to store.streak(launchDate))
        assertTrue("Daily opened history survives upgrade", store.hasDailyResult(0) && store.openedDaily(0, Tier.EASY))
    }

    @Test fun playHidesSavedCustomBoard() = savedCustom(false)
    @Test fun playHidesSavedCustomResult() = savedCustom(true)

    private fun savedCustom(solved: Boolean) = session(seed = { prefs, store ->
        val code = ShareCode.encode(shape, 1, "en", true)
        val route = "custom:$code"
        val level = (engine.custom(shape, 1, true) as CustomResult.Filled).level
        check(prefs.edit().putString("level:$route", level.encode(chaotic = true))
            .putString("active-board", route).commit())
        if (solved) store.finish(route, null, launchDate, GameProgress(shape), 10_000)
        store.saveEditorShape(shape)
        check(prefs.edit().putString("custom-editor:fill", JSONArray()
            .put(JSONArray(level.encode())).put(code).toString()).commit())
    }) { _, _ ->
        waitUntil("restored route", 20_000) { listOf("home-screen", "wheel", "result").any { motionTagExists(it) } }
        assertFalse("Play resumed saved chaotic Custom " + if (solved) "result" else "board",
            motionTagExists("wheel") || motionTagExists("result"))
        await("home-screen")
        f101Tap("custom")
        motionTag("play-custom").assertDoesNotExist()
        motionTag("share-code").assertDoesNotExist()
    }

    @Test fun playHidesSavedCustomPreview() = launch(seed = { prefs, store ->
        val code = ShareCode.encode(shape, 1, "en", true)
        val level = (engine.custom(shape, 1, true) as CustomResult.Filled).level
        store.saveEditorShape(shape)
        check(prefs.edit().putString("custom-editor:fill", JSONArray()
            .put(JSONArray(level.encode())).put(code).toString()).commit())
    }) { _, _ ->
        f101Tap("custom")
        assertFalse("Play displayed the saved chaotic Custom preview", motionTagExists("play-custom"))
        motionTag("share-code").assertDoesNotExist()
    }

    @Test fun playColdLaunchDropsLiveBloomAndKeepsScores() {
        var before = emptyList<Int>()
        launch(seed = { prefs, store ->
            seedBloom(store, live = false)
            before = store.bloomScores(tier).map { it.score }
            check(before == listOf(125))
            seedBloom(store, live = true)
            val checkpoint = app.bloomPreferences(prefs)
            val raw = JSONArray(requireNotNull(checkpoint.getString("bloom-run", null)))
            check(raw.isNull(12) && raw.getInt(6) == 315)
            check(checkpoint.edit().putString("bloom-run", raw.put(19, true).toString()).commit())
        }) { prefs, store ->
            fun verify(actual: Pair<Set<String>, List<Int>>) =
                assertEquals("Cold launch clears live chaotic Bloom and preserves history",
                    emptySet<String>() to before, actual)
            val keys = app.bloomPreferences(prefs).all.keys.intersect(setOf("bloom-run", "bloom-confirmed"))
            val scores = store.bloomScores(tier).map { it.score }
            verify(keys to scores)
            mutation { verify(keys to (scores + 315)) }
        }
    }

    @Test fun playCustomCodeShare() = share("custom", F191_PLAY_LISTING)
    @Test fun playCustomResultShare() = share("custom-result", F191_PLAY_LISTING)
}
