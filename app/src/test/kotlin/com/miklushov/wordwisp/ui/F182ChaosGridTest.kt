package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.activity.ComponentActivity
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.test.platform.app.InstrumentationRegistry
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.GameProgress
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
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [F179IoGate::class], instrumentedPackages = ["kotlinx.coroutines.scheduling"])
class F182ChaosGridTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val stamp = Stamp(1_796_241_600_000L, 100L, 1)
    private val languages = listOf("en", "ru")
    private val engines by lazy { languages.associateWith { context.assets.readEngine(it) } }
    private val tier = Tier.HARD
    private val shape = (0..4).flatMap { listOf(Cell(2, it), Cell(it, 2)) }.toSet()

    @Test fun boardsRemovedWhenSwitchTurnsOff() = withBoards { prefs, boards ->
        val published = mutableListOf<List<String>>()
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "chaos" && !ProgressStore(prefs).chaos()) published.add(boards.flatMap { it.keys }.filter(prefs::contains))
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        try {
            InstrumentationRegistry.getInstrumentation().runOnMainSync { setChaos(prefs, false) }
        } finally {
            prefs.unregisterOnSharedPreferenceChangeListener(listener)
        }
        assertEquals("Chaotic keys when the settings write published off", listOf(emptyList<String>()), published)
        assertBoardsGone(prefs, boards)
        setChaos(prefs, true)
        assertBoardsGone(prefs, boards)
    }

    @Test fun boardsCannotReturnAfterQuickOffOnWithoutRead() = withBoards { prefs, boards ->
        setChaos(prefs, false)
        setChaos(prefs, true)
        assertBoardsGone(prefs, boards)
    }

    @Test fun boardsStayRemovedAfterColdStart() = withBoards { prefs, boards ->
        setChaos(prefs, false)
        ProgressStore.closeSession(prefs, prefs, "en") { stamp }
        setChaos(prefs, true)
        assertBoardsGone(prefs, boards)
    }

    @Test fun staleBoardWritersCannotRestoreDataWhileOff() {
        val prefs = preferences()
        val boards = languages.map { Boards(prefs, it) }
        setChaos(prefs, false)
        boards.forEach { it.write() }
        assertBoardsGone(prefs, boards)
    }

    @Test fun oldBoardsLoadedWhileOffAreRemoved() = withBoards { prefs, boards ->
        val saved = prefs.all.filterKeys { name -> boards.any { name in it.keys } }
        check(prefs.edit().apply { saved.keys.forEach(::remove) }.commit())
        setChaos(prefs, false)
        check(prefs.edit().apply {
            for ((name, value) in saved) when (value) {
                is String -> putString(name, value)
                is Long -> putLong(name, value)
                else -> error("Unexpected fixture value for $name")
            }
        }.commit())
        val shown = boards.flatMap { it.visible() }
        val leftAfterRead = boards.flatMap { it.keys }.filter(prefs::contains)
        setChaos(prefs, true)
        assertBoardsGone(prefs, boards, shown + leftAfterRead)
    }

    @Test fun boardsStayRemovedAcrossSettingsRecreation() = appAfterSwitchOff(
        seed = { prefs -> languages.map { Boards(prefs, it).apply { write() } } },
        change = { _, generation -> runOnIdle { generation.intValue++ }; awaitHome() },
    ) { prefs, boards -> assertBoardsGone(prefs, boards) }

    @Test fun boardsStayRemovedAcrossLanguageChanges() = appAfterSwitchOff(
        seed = { prefs -> languages.map { Boards(prefs, it).apply { write() } } },
        change = { prefs, _ -> changeBothLanguages(prefs) },
    ) { prefs, boards -> assertBoardsGone(prefs, boards) }

    @Test fun endedBloomIsRemovedBySwitchOff() = bloomAfterSwitchOff(ended = true)
    @Test fun liveBloomIsRemovedAcrossSettingsRecreation() = bloomAfterSwitchOff(ended = false, recreate = true)
    @Test fun endedBloomIsRemovedAcrossSettingsRecreation() = bloomAfterSwitchOff(ended = true, recreate = true)
    @Test fun liveBloomIsRemovedAcrossLanguageChanges() = bloomAfterSwitchOff(ended = false, changeLanguage = true)
    @Test fun endedBloomIsRemovedAcrossLanguageChanges() = bloomAfterSwitchOff(ended = true, changeLanguage = true)

    @Test fun liveBloomIsRemovedAfterQuickOffOnWithoutRead() = bloomQuickToggle(ended = false)
    @Test fun endedBloomIsRemovedAfterQuickOffOnWithoutRead() = bloomQuickToggle(ended = true)

    @Test fun endedBloomStaysBankedOnceAndIsRemovedOnColdStart() {
        val prefs = preferences()
        seedBloom(prefs, ended = true)
        setChaos(prefs, false)
        repeat(2) { ProgressStore.closeSession(prefs, prefs, "en") { stamp } }
        setChaos(prefs, true)
        assertBloomRemoved(prefs)
    }

    @Test fun oldLiveBloomLoadedWhileOffIsBankedAndRemoved() = oldBloomWhileOff(ended = false)
    @Test fun oldEndedBloomLoadedWhileOffIsRemovedWithoutRebanking() = oldBloomWhileOff(ended = true)

    @Test fun staleLiveBloomSaveCannotRestoreOrRebankCheckpoint() = staleBloomSave(ended = false)
    @Test fun staleEndedBloomSaveCannotRestoreOrRebankCheckpoint() = staleBloomSave(ended = true)

    private fun staleBloomSave(ended: Boolean) {
        val prefs = preferences()
        val snapshots = seedBloom(prefs, ended)
        setChaos(prefs, false)
        resolveBloom(prefs)
        setChaos(prefs, true)
        runBlocking {
            for ((language, state) in snapshots) {
                ProgressStore(prefs, language).saveBloom(state, record = ended, confirmed = null)
            }
        }
        assertBloomRemoved(prefs)
    }

    private fun withBoards(block: (SharedPreferences, List<Boards>) -> Unit) {
        val prefs = preferences()
        val boards = languages.map { Boards(prefs, it).apply { write() } }
        check(boards.all { it.keys.all(prefs::contains) })
        block(prefs, boards)
    }

    private inner class Boards(prefs: SharedPreferences, val language: String) {
        private val store = ProgressStore(prefs, language)
        private val engine = engines.getValue(language)
        private val draft = (engine.custom(shape, 1, true) as CustomResult.Filled).level
        private val solved = (engine.custom(shape, 2, true) as CustomResult.Filled).level
        private val draftCode = ShareCode.encode(shape, 1, language, true)
        private val solvedCode = ShareCode.encode(shape, 2, language, true)
        private val endless = "endless:HARD:0"
        private val custom = "custom:$draftCode"
        private val result = "custom:$solvedCode"
        val keys = listOf("level:$endless", "progress:$endless", "elapsed:$endless",
            "level:$custom", "progress:$custom", "elapsed:$custom", "custom-editor:fill",
            "level:$result", "progress:$result", "result:$result").map { key(language, it) }

        fun write() {
            val level = engine.endless(tier, 0, 11L, true)
            store.rememberLevel(endless, level, chaotic = true)
            store.saveProgress(endless, GameProgress(setOf(level.words.first().cells().first())), endless, 3000L)
            store.rememberLevel(custom, draft)
            store.saveProgress(custom, GameProgress(setOf(draft.words.first().cells().first())), custom, 3000L)
            store.saveEditorFill(draft to draftCode)
            store.rememberLevel(result, solved)
            store.finish(result, null, launchDate, GameProgress(solved.words.flatMap { it.cells() }.toSet()), 5000L)
            store.closeBoard()
        }

        fun visible() = listOfNotNull(
            key(language, "level:$endless").takeIf { store.level(endless) != null },
            key(language, "level:$custom").takeIf { store.level(custom) != null },
            key(language, "custom-editor:fill").takeIf { store.editorFill() != null },
            key(language, "result:$result").takeIf { store.result(result) != null },
        )
    }

    private fun assertBoardsGone(prefs: SharedPreferences, boards: List<Boards>, alreadyShown: List<String> = emptyList()) {
        val retained = boards.flatMap { it.keys }.filter(prefs::contains)
        val shown = alreadyShown + boards.flatMap { it.visible() }
        assertEquals("Saved or visible chaotic board data", emptySet<String>(), (retained + shown).toSet())
    }

    private fun bloomQuickToggle(ended: Boolean) {
        val prefs = preferences()
        seedBloom(prefs, ended)
        setChaos(prefs, false)
        setChaos(prefs, true)
        resolveBloom(prefs)
        assertBloomRemoved(prefs)
    }

    private fun oldBloomWhileOff(ended: Boolean) {
        val prefs = preferences()
        seedBloom(prefs, ended)
        val payloads = checkpoints().filter(prefs::contains).associateWith { prefs.getString(it, null) }
        check(prefs.edit().apply { payloads.keys.forEach(::remove) }.commit())
        setChaos(prefs, false)
        check(prefs.edit().apply { payloads.forEach { (key, value) -> putString(key, value) } }.commit())
        val shown = runBlocking { languages.associateWith { ProgressStore(prefs, it).bloom()?.run?.seed } }
        setChaos(prefs, true)
        assertBloomRemoved(prefs, shown.filterValues { it != null })
    }

    private fun seedBloom(prefs: SharedPreferences, ended: Boolean) = runBlocking {
        languages.associateWith { language ->
            val store = ProgressStore(prefs, language)
            val run = BloomRun.start(engines.getValue(language), 104L, stamp.wall, tier, true)
                .copy(score = score(language), hp = if (ended) 0.0 else 0.5, ended = stamp.wall.takeIf { ended })
            checkNotNull(store.saveBloom(BloomSave(run, stamp, epoch = store.chaosEpoch()), ended, null))
                .also { check(prefs.contains(key(language, "bloom-run"))) }
        }
    }

    private fun bloomAfterSwitchOff(ended: Boolean, recreate: Boolean = false, changeLanguage: Boolean = false) =
        appAfterSwitchOff(
            seed = { seedBloom(it, ended) },
            change = { prefs, generation ->
                if (recreate) {
                    runOnIdle { generation.intValue++ }
                    awaitHome()
                }
                if (changeLanguage) changeBothLanguages(prefs)
            },
        ) { prefs, _ ->
            val deadline = System.nanoTime() + 5_000_000_000L
            while (!bloomRemoved(prefs) && System.nanoTime() < deadline) waitForIdle()
            assertBloomRemoved(prefs)
        }

    private fun <T> appAfterSwitchOff(
        seed: (SharedPreferences) -> T,
        change: AndroidComposeUiTest<ComponentActivity>.(SharedPreferences, MutableIntState) -> Unit,
        checkState: AndroidComposeUiTest<ComponentActivity>.(SharedPreferences, T) -> Unit,
    ) = f101Window(F101Window(390, 844, 1f, "en"), motionScale = 0f) { prefs ->
        check(prefs.edit().putBoolean("tutorial-done", true).commit())
        setChaos(prefs, true)
        val state = seed(prefs)
        val generation = mutableIntStateOf(0)
        setContent {
            key(generation.intValue) {
                App(prefs, { launchDate }, { stamp.wall }, { stamp.mono }, { stamp.boot }) {
                    Result.success(engines.getValue(it))
                }
            }
        }
        awaitHome()
        f101Tap("settings")
        val click = motionTag("setting:chaos").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        val pending = runOnIdle { F179IoGate.capture { check(click()) } }
        try {
            check(!ProgressStore(prefs).chaos())
            change(prefs, generation)
        } finally {
            pending?.releaseAndJoin()
        }
        checkState(prefs, state)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.changeBothLanguages(prefs: SharedPreferences) {
        for (language in listOf("ru", "en")) {
            f101Tap("setting:language")
            assertEquals(language, prefs.getString("game-language", null))
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.awaitHome() =
        waitUntil("Home", 10_000) { motionTagExists("home-screen") }

    private fun resolveBloom(prefs: SharedPreferences) = runBlocking {
        for (language in languages) ProgressStore(prefs, language).endChaoticBloom()
    }

    private fun checkpoints() = languages.flatMap { listOf(key(it, "bloom-run"), key(it, "bloom-confirmed")) }
    private fun scores(prefs: SharedPreferences) = languages.associateWith { language ->
        ProgressStore(prefs, language).bloomScores(tier).map { it.score }
    }
    private fun expectedScores() = languages.associateWith { listOf(score(it)) }
    private fun bloomRemoved(prefs: SharedPreferences) =
        checkpoints().none(prefs::contains) && scores(prefs) == expectedScores()

    private fun assertBloomRemoved(prefs: SharedPreferences, shown: Map<String, Long?> = emptyMap()) {
        assertEquals("(checkpoints left, scores by language, obsolete runs served)",
            Triple(emptyList<String>(), expectedScores(), emptyMap<String, Long?>()),
            Triple(checkpoints().filter(prefs::contains), scores(prefs), shown))
    }

    private fun preferences() = context.getSharedPreferences("f182", Context.MODE_PRIVATE).also {
        check(it.edit().clear().currentTestInstall().putString("game-language", "en")
            .putLong("endless-salt", 11L).commit())
        setChaos(it, true)
    }

    private fun setChaos(prefs: SharedPreferences, enabled: Boolean) {
        val store = ProgressStore(prefs)
        store.saveSettings(store.settings().copy(chaos = enabled))
        check(store.chaos() == enabled)
    }

    private fun key(language: String, name: String) = if (language == "ru") "ru:$name" else name
    private fun score(language: String) = if (language == "en") 315 else 425
}
