package com.miklushov.wordwisp.ui

import android.content.Context.MODE_PRIVATE
import android.content.Intent
import android.content.SharedPreferences
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.test.core.app.ActivityScenario
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.*
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

internal fun f191Flavor(): String? = try {
    Class.forName("com.miklushov.wordwisp.BuildConfig").getField("FLAVOR").get(null) as String
} catch (_: ClassNotFoundException) {
    null
} catch (_: NoSuchFieldException) {
    null
}

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w412dp-h900dp-port-notnight-mdpi")
class F191StoreOracleTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val engine by lazy { app.assets.readEngine("en") }
    private val shape = (0..4).flatMap { listOf(Cell(2, it), Cell(it, 2)) }.toSet()
    private val tier = Tier.MEDIUM
    private val index = 607
    private val salt = 777L
    private val endless = "endless:MEDIUM:$index"
    private val stamp = Stamp(1_796_241_600_000L, 100L, 1)
    private val source = "https://github.com/AntonMiklushov/wordwisp"
    private val releases = "$source/releases"
    private val playListing = "https://play.google.com/store/apps/details?id=com.miklushov.wordwisp"
    private val notes = mapOf("en" to "Not available in the Google Play version",
        "ru" to "Недоступно в версии из Google Play")
    private val tile = "setting:chaos"

    @Test fun variantIsDeclared() {
        assertTrue("Expected BuildConfig.FLAVOR to be fdroid or play, got ${f191Flavor()}",
            f191Flavor() in setOf("fdroid", "play"))
    }

    @Test fun playSettingsEnglish() = playSettings("en")
    @Test fun playSettingsRussian() = playSettings("ru")

    private fun playSettings(language: String) = launch("play", language, chaos = true) { prefs, store ->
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
        variant("play")
        val prefs = preferences()
        assertFalse("Play must read an fdroid chaos=true preference as off", ProgressStore(prefs).chaos())
    }

    @Test fun playNewEndlessIsNormal() = launch("play", chaos = true) { _, store ->
        check(store.level(endless) == null)
        f101Tap("mode:endless")
        await("wheel")
        waitUntil("Endless saved", 20_000) { store.activeRoute() == endless }
        assertNormalEndless(store)
    }

    @Test fun playNewBloomIsNormal() = launch("play", chaos = true) { _, store ->
        f101Tap("mode:bloom")
        await("wheel")
        val fresh = runBlocking { store.bloom() }?.run
        assertEquals("A new Play Bloom run must be normal with stale chaos=true", false, fresh?.chaotic)
    }

    @Test fun playNewCustomIsNormal() = launch("play", chaos = true, seed = { _, store ->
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

    private fun rejectImport(stale: Boolean) = launch("play", chaos = stale) { _, store ->
        val code = ShareCode.encode(shape, 1, "en", true)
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
        onNodeWithText("unavailable in this version", substring = true, ignoreCase = true,
            useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun playReplacesUnstartedEndless() = replaceEndless(false)
    @Test fun playReplacesStartedEndless() = replaceEndless(true)

    private fun replaceEndless(started: Boolean) = launch("play", chaos = true, seed = { prefs, store ->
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

    private fun savedCustom(solved: Boolean) = session("play", seed = { prefs, store ->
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

    @Test fun playHidesSavedCustomPreview() = launch("play", seed = { prefs, store ->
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
        launch("play", seed = { prefs, store ->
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

    @Test fun fdroidRestoresPlayDataAndCanConfirmChaos() {
        var before = emptyMap<String, Any?>()
        var scores = emptyList<Int>()
        launch("fdroid", seed = { prefs, store ->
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

    @Test fun aboutStillShowsSourceUrl() = session("either", seed = { _, store -> store.openBoard("about") }) { _, _ ->
        await("about-screen")
        fun verify(url: String) = onNodeWithText(url, useUnmergedTree = true).assertIsDisplayed()
        assertEquals(source, SOURCE_URL)
        verify(source)
        mutation { verify(playListing) }
    }

    @Test fun playDailyShare() = share("play", "daily:0")
    @Test fun playCustomCodeShare() = share("play", "custom")
    @Test fun playCustomResultShare() = share("play", "custom-result")
    @Test fun playBloomShare() = share("play", "bloom")
    @Test fun fdroidDailyShare() = share("fdroid", "daily:0")
    @Test fun fdroidCustomCodeShare() = share("fdroid", "custom")
    @Test fun fdroidCustomResultShare() = share("fdroid", "custom-result")
    @Test fun fdroidBloomShare() = share("fdroid", "bloom")

    private fun share(flavor: String, screen: String) = session(flavor, seed = { _, store ->
        val code = ShareCode.encode(shape, 1, "en")
        val level = (engine.custom(shape, 1) as CustomResult.Filled).level
        val route = when (screen) {
            "daily:0" -> screen.also { seedDaily(store) }
            "custom" -> screen.also {
                store.saveEditorShape(shape)
                store.saveEditorFill(level to code)
            }
            "custom-result" -> "custom:$code".also {
                store.rememberLevel(it, level)
                store.finish(it, null, launchDate, GameProgress(shape), 10_000)
            }
            else -> screen.also { seedBloom(store, live = false) }
        }
        store.openBoard(route)
    }) { _, _ ->
        await(when (screen) { "custom" -> "custom-screen"; "bloom" -> "bloom-result"; else -> "result" })
        f101Tap(if (screen == "custom") "share-code" else "share")
        val chooser = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        @Suppress("DEPRECATION")
        val send = requireNotNull(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
        assertEquals(Intent.ACTION_SEND, send.action)
        val text = requireNotNull(send.getStringExtra(Intent.EXTRA_TEXT))
        val urls = Regex("https?://[^\\s]+").findAll(text).map { it.value }.toSet()
        val expected = if (flavor == "fdroid") releases else playListing
        assertEquals("$screen share URL", setOf(expected), urls)
    }

    private fun variant(expected: String) {
        val actual = f191Flavor()
        // Run both sets against the unflavored base so assertions reach the missing behavior.
        assumeTrue(expected == "either" || actual == null || actual == expected)
    }

    private fun preferences(language: String = "en", chaos: Boolean = true): SharedPreferences =
        app.getSharedPreferences(PROGRESS_PREFS, MODE_PRIVATE).also {
            check(app.bloomPreferences(it).edit().clear().commit())
            check(it.edit().clear().currentTestInstall().putString("game-language", language)
                .putLong("endless-salt", salt).putInt("index:MEDIUM", index).putBoolean("chaos", chaos)
                .putBoolean("tutorial-done", true).putBoolean("sound", false).putBoolean("haptics", false).commit())
        }

    private fun launch(
        flavor: String, language: String = "en", chaos: Boolean = false,
        seed: (SharedPreferences, ProgressStore) -> Unit = { _, _ -> },
        verify: ComposeUiTest.(SharedPreferences, ProgressStore) -> Unit,
    ) = runEmptyComposeUiTest {
        variant(flavor)
        val prefs = preferences(language, chaos)
        val store = ProgressStore(prefs, language, app.bloomPreferences(prefs))
        seed(prefs, store)
        ActivityScenario.launch(MainActivity::class.java).use {
            await("home-screen")
            verify(prefs, store)
        }
    }

    private fun session(
        flavor: String, seed: (SharedPreferences, ProgressStore) -> Unit,
        verify: ComposeUiTest.(SharedPreferences, ProgressStore) -> Unit,
    ) = runAndroidComposeUiTest<ComponentActivity> {
        variant(flavor)
        val prefs = preferences(chaos = false)
        val store = ProgressStore(prefs, "en", app.bloomPreferences(prefs))
        seed(prefs, store)
        setContent { App(engine, prefs, { launchDate }, { stamp.wall }, { stamp.mono }, { stamp.boot }) }
        verify(prefs, store)
    }

    private fun ComposeUiTest.await(tag: String) = waitUntil("visible $tag", 20_000) { motionTagExists(tag) }

    private fun assertNormalEndless(store: ProgressStore) {
        val expected = engine.endless(tier, index, salt)
        val actual = requireNotNull(store.level(endless))
        assertEquals("Play Endless $index must use the normal board (root / words)",
            expected.root to expected.words.map { it.word }, actual.root to actual.words.map { it.word })
        assertEquals(expected, actual)
    }

    private fun seedDaily(store: ProgressStore) {
        val daily = engine.daily(Tier.EASY, 0)
        store.rememberLevel("daily:0", daily)
        store.markPlayed(0, Tier.EASY)
        store.finish("daily:0", 0, launchDate, GameProgress(daily.words.flatMap { it.cells() }.toSet()), 10_000)
    }

    private fun seedBloom(store: ProgressStore, live: Boolean) = runBlocking {
        val run = BloomRun.start(engine, if (live) 104L else 103L, stamp.wall, tier).let {
            if (live) it.copy(score = 315) else it.copy(score = 125, hp = 0.0, ended = stamp.wall)
        }
        checkNotNull(store.saveBloom(BloomSave(run, stamp), !live, null))
        Unit
    }

    private fun mutation(verify: () -> Unit) {
        val error = assertThrows(AssertionError::class.java) { verify() }
        println("F191 guard mutation rejected: ${error.message}")
    }
}
