package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.activity.ComponentActivity
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.test.core.app.ActivityScenario
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.MainActivity
import com.miklushov.wordwisp.PROGRESS_PREFS
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.bloomPreferences
import com.miklushov.wordwisp.dailyId
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import com.miklushov.wordwisp.engine.*
import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w412dp-h900dp-port-notnight-mdpi")
class F173ChaosAppTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val tier = Tier.MEDIUM
    private val today = launchDate.plusDays(5)
    private val wall = 1796461200000L
    private val salt = 777L
    private val index = 37
    private val shape = (0..4).flatMap { listOf(Cell(2, it), Cell(it, 2)) }.toSet()
    private val seed = 1
    private val tile = "setting:chaos"
    private val confirm = "chaos-confirm"
    private val runKeys = listOf("bloom-run", "ru:bloom-run")
    private val languages = listOf("en", "ru")

    @Test fun englishSettings() = settings("en")
    @Test fun russianSettings() = settings("ru")

    private fun settings(language: String) = runEmptyComposeUiTest {
        preferences(language, PROGRESS_PREFS)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            fun back() = scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            await("home-screen")
            f101Tap("settings")
            chaosState(false)
            onNode(hasText(chaosLabel(language)) and hasAnyAncestor(hasTestTag(tile)), useUnmergedTree = true)
                .assertExists()
            f101Tap(tile)
            checkWarning(language)
            f101Tap("chaos-cancel")
            motionTag(confirm).assertDoesNotExist()
            chaosState(false)
            f101Tap(tile)
            checkWarning(language)
            back()
            motionTag(confirm).assertDoesNotExist()
            if (!motionTagExists(tile)) f101Tap("settings")
            chaosState(false)
            enableChaos()
            scenario.recreate()
            if (!motionTagExists(tile)) {
                await("home-screen")
                f101Tap("settings")
            }
            chaosState(true)
            disableChaos()
        }
    }

    @Test fun englishTodayAndArchiveStayClean() = dailyStaysClean("en")
    @Test fun russianTodayAndArchiveStayClean() = dailyStaysClean("ru")

    private fun dailyStaysClean(language: String) = session(language) { prefs, _, _ ->
        enableFromHome()
        val chaos = chaosWords(language)
        val store = ProgressStore(prefs, language)
        f101Tap("daily")
        await("wheel")
        for (day in listOf(5, 4, 3)) {
            if (day != 5) {
                leaveBoard()
                f101Tap("archive")
                f101Tap("archive:${day + 1}")
                await("wheel")
            }
            val id = "daily:${dailyId(day, tier)}"
            waitUntil("saved $id", 10_000) { store.level(id) != null }
            val level = requireNotNull(store.level(id))
            assertEquals("$language $id", emptySet<String>(), level.words.map(Placed::word).toSet() intersect chaos)
            checkWheel(level)
        }
    }

    @Test fun disablingChaosReplacesTheSavedSaltedEndlessBoard() = session("en") { prefs, engine, remount ->
        val route = "endless:MEDIUM:$index"
        val store = ProgressStore(prefs)
        check(prefs.edit().putInt("index:MEDIUM", index).commit())
        remount()
        enableFromHome()
        f101Tap("mode:endless")
        await("wheel")
        waitUntil("saved chaotic Endless", 10_000) { store.activeRoute() == route }
        assertEquals(chaoticEndless(engine), store.level(route))
        leaveBoard()
        f101Tap("settings")
        disableChaos()
        goHome()
        f101Tap("mode:endless")
        await("wheel")
        val normal = normalEndless(engine)
        waitUntil("saved normal replacement", 10_000) { store.level(route) == normal }
        assertEquals(index, store.endlessIndex(tier))
        assertEquals(salt, prefs.getLong("endless-salt", 0))
        checkWheel(normal)
    }

    @Test fun enablingChaosKeepsNormalEndlessAndItsProgress() = session("en") { prefs, engine, remount ->
        val route = "endless:MEDIUM:$index"
        val store = ProgressStore(prefs)
        check(prefs.edit().putInt("index:MEDIUM", index).commit())
        remount()
        f101Tap("mode:endless")
        await("wheel")
        waitUntil("saved normal Endless", 10_000) { store.activeRoute() == route }
        leaveBoard()
        val level = normalEndless(engine)
        val revealed = setOf(level.words.first().cells().first())
        store.saveProgress(route, GameProgress(revealed, hinted = revealed), route, 713)
        enableFromHome()
        f101Tap("mode:endless")
        await("wheel")
        checkWheel(level)
        assertEquals(level, store.level(route))
        assertEquals(index, store.endlessIndex(tier))
        assertEquals(revealed, store.progress(route, level).revealed)
    }

    @Test fun legacyCustomCodesKeepTheirBytes() {
        val legacy = mapOf("en" to "49444Z440000398", "ru" to "U4N444Z4400003Q8")
        for ((language, code) in legacy) {
            assertEquals(language, code, ShareCode.encode(shape, seed, language))
            val decoded = ShareCode.decode(code)
            assertEquals(code, ShareCode.encode(decoded))
            assertFalse("legacy $language code is chaotic", readChaos(decoded) ?: false)
        }
    }

    @Test fun chaoticCustomImportRequiresConsent() = session("en") { prefs, engine, _ ->
        val code = customCode("en")
        f101Tap("custom")
        paste(code)
        await(confirm)
        checkWarning("en")
        f101Tap("chaos-cancel")
        motionTag(confirm).assertDoesNotExist()
        motionTag("wheel").assertDoesNotExist()
        motionTag("play-custom").assertDoesNotExist()
        assertNull(ProgressStore(prefs).level("custom:$code"))
        val dispatcher = requireNotNull(activity).onBackPressedDispatcher
        runOnUiThread { dispatcher.onBackPressed() }
        await("home-screen")
        f101Tap("settings")
        chaosState(false)
        goHome()
        f101Tap("custom")
        paste(code)
        await(confirm)
        f101Tap("chaos-on")
        await("wheel")
        val expected = chaoticCustom(engine)
        val store = ProgressStore(prefs)
        waitUntil("saved imported Custom", 10_000) { store.level("custom:$code") != null }
        assertEquals(expected, store.level("custom:$code"))
        checkWheel(expected)
        leaveBoard()
        f101Tap("settings")
        chaosState(true)
    }

    @Test fun savedChaoticCustomBoardStaysHidden() = hiddenCustom(false)
    @Test fun savedChaoticCustomResultStaysHidden() = hiddenCustom(true)

    private fun hiddenCustom(solved: Boolean) = session("en") { prefs, engine, remount ->
        val code = customCode("en")
        val route = "custom:$code"
        val store = ProgressStore(prefs)
        enableFromHome()
        f101Tap("custom")
        paste(code)
        await("wheel")
        val level = chaoticCustom(engine)
        waitUntil("saved chaotic Custom", 10_000) { store.activeRoute() == route }
        if (solved) {
            val progress = GameProgress(level.words.flatMap(Placed::cells).toSet(), hinted = emptySet())
            store.finish(route, null, today, progress, 10_000)
        }
        leaveBoard()
        store.saveEditorShape(shape)
        store.saveEditorFill(level to code)
        val snapshot = prefs.all.filterKeys { it.endsWith(":$route") || it == "custom-editor:fill" }
        assertTrue("fixture has board", "level:$route" in snapshot)
        assertTrue("fixture has editor preview", "custom-editor:fill" in snapshot)
        assertEquals("fixture has result exactly when solved", solved, "result:$route" in snapshot)
        f101Tap("settings")
        disableChaos()
        goHome()
        // Reinsert the actual writer's data to exercise a load with the switch already off.
        check(prefs.edit().apply {
            snapshot.forEach { (name, value) ->
                when (value) {
                    is String -> putString(name, value)
                    is Long -> putLong(name, value)
                }
            }
        }.commit())
        store.openBoard(route)
        remount()
        await("home-screen")
        motionTag("wheel").assertDoesNotExist()
        motionTag("result").assertDoesNotExist()
        f101Tap("custom")
        await("custom-screen")
        motionTag("play-custom").assertDoesNotExist()
    }

    @Test fun d2BloomSaveDefaultsToNormal() {
        for (language in languages) {
            val prefs = preferences(language, "f173-legacy")
            val prefix = prefix(language)
            val save = if (language == "en")
                """[104,[1,"START","ailm",[["mail",0,0,0],["aim",-1,2,1]],["mail","aim"],[],["ailm"],["mail","aim"],11,1],1796241600000,1,0.105,1796241600000,25,["mail"],[0],1,"mail",0.105,null,1796241600000,100,[],null,false,"HARD"]"""
            else
                """[104,[1,"START","дело",[["дело",0,0,0],["лед",-1,1,1]],["дело","лед"],[],["дело"],["дело","лед"],54,1],1796241600000,1,0.105,1796241600000,25,["дело"],[0],1,"дело",0.105,null,1796241600000,100,[],null,false,"HARD"]"""
            prefs.edit().putString("${prefix}bloom-run", save).commit()
            val restored = requireNotNull(runBlocking { ProgressStore(prefs, language).bloom() })
            assertEquals(Tier.HARD, restored.run.tier)
            assertEquals(25, restored.run.score)
            val chaotic = readChaos(restored.run) ?: readChaos(restored)
            assertEquals("Bloom must expose the persisted chaotic state, default false for D2", false, chaotic)
        }
    }

    @Test fun switchingOffBanksBothLanguagesExactlyOnce() = session("en") { prefs, _, _ ->
        enableFromHome()
        seedBothLiveRuns(prefs)
        f101Tap("settings")
        disableChaos()
        waitUntil("chaotic runs consumed", 10_000) { runKeys.none(prefs::contains) }
        checkBanked(prefs)
        goHome()
        f101Tap("mode:bloom")
        await("wheel")
        val currentLanguage = requireNotNull(prefs.getString("game-language", null))
        val fresh = requireNotNull(runBlocking { ProgressStore(prefs, currentLanguage).bloom() })
        assertEquals("a fresh run opens after disabling chaos", 0, fresh.run.score)
        checkBanked(prefs)
    }

    @Test fun coldCloseBanksBothLanguagesExactlyOnce() = coldClose(false)
    @Test fun coldCloseRetriesFailedMigrationWithoutDoubleBanking() = coldClose(true)

    private fun coldClose(retry: Boolean) = session("en") { prefs, _, _ ->
        // Keep exact checkpoints from the app writer. Capture the switch-off settings
        // before turning it on so the test need not know the new preference key.
        val off = prefs.all
        enableFromHome()
        val changedBooleans = prefs.all.filter { (name, value) -> value is Boolean && off[name] != value }
        assertTrue("enabling chaos persists a setting for cold start", changedBooleans.isNotEmpty())
        seedBothLiveRuns(prefs)
        val live = prefs.all.filterKeys { it in runKeys || it.endsWith("bloom-confirmed") }
        assertEquals(runKeys.toSet(), live.keys intersect runKeys.toSet())
        check(prefs.edit().apply {
            for (name in changedBooleans.keys) {
                val original = off[name] as? Boolean
                if (original == null) remove(name) else putBoolean(name, original)
            }
        }.commit())
        val destination = app.getSharedPreferences("f173-cold-destination", Context.MODE_PRIVATE)
        val failing = FailingCommit(destination)
        val stamp = Stamp(wall, 100, 1)
        val target = if (retry) failing else destination
        if (retry) {
            ProgressStore.closeSession(prefs, target, "en") { stamp }
            assertEquals("failed destination commit keeps the legacy checkpoints", live, prefs.all.filterKeys { it in live })
            assertTrue("failed migration leaves destination empty", destination.all.isEmpty())
            failing.fail = false
        }
        repeat(2) {
            ProgressStore.closeSession(prefs, target, "en") { stamp }
            checkBanked(destination)
            for (file in listOf(prefs, destination)) {
                assertTrue("closed chaotic run remains saved", live.keys.none(file::contains))
            }
            for (language in languages) assertNull(runBlocking {
                ProgressStore(prefs, language, destination).bloom()
            })
        }
    }

    private fun ComposeUiTest.seedBothLiveRuns(prefs: SharedPreferences) {
        for ((language, runTier, score) in listOf(Triple("en", Tier.HARD, 180), Triple("ru", Tier.EASY, 265))) {
            f101SelectTier(runTier)
            f101Tap("mode:bloom")
            await("wheel")
            val name = "${prefix(language)}bloom-run"
            waitUntil("saved live $language Bloom", 10_000) { prefs.contains(name) }
            leaveBoard()
            val live = JSONArray(requireNotNull(prefs.getString(name, null)))
            assertTrue("fixture Bloom is still live", live.isNull(12))
            assertEquals(runTier.name, live.getString(18))
            check(prefs.edit().putString(name, live.put(6, score).toString())
                .remove("${prefix(language)}bloom-confirmed").commit())
            if (language == "en") {
                f101Tap("settings")
                f101Tap("setting:language")
                goHome()
            }
        }
    }

    private fun checkBanked(prefs: SharedPreferences) {
        for ((language, bankTier, score) in listOf(Triple("en", Tier.HARD, 180), Triple("ru", Tier.EASY, 265))) {
            val store = ProgressStore(prefs, language)
            for (tier in Tier.entries) assertEquals("$language $tier banked score",
                if (tier == bankTier) listOf(score) else emptyList<Int>(), store.bloomScores(tier).map { it.score })
        }
    }

    private fun session(language: String, scenario: AndroidComposeUiTest<ComponentActivity>.(SharedPreferences, Engine, () -> Unit) -> Unit) =
        runAndroidComposeUiTest<ComponentActivity> {
            val prefs = preferences(language)
            val engines = languages.associateWith { app.assets.readEngine(it) }
            val generation = mutableIntStateOf(0)
            setContent {
                key(generation.intValue) {
                    App(prefs, { today }, { wall }, { 100L }, { 1 }) { Result.success(engines.getValue(it)) }
                }
            }
            await("home-screen")
            scenario(prefs, engines.getValue(language)) { runOnIdle { generation.intValue++ }; waitForIdle() }
        }

    private fun preferences(language: String, name: String = "f173") =
        app.getSharedPreferences(name, Context.MODE_PRIVATE).also {
            if (name == PROGRESS_PREFS) check(app.bloomPreferences(it).edit().clear().commit())
            check(it.edit().clear().currentTestInstall().putString("game-language", language)
                .putLong("endless-salt", salt).putBoolean("tutorial-done", true)
                .putBoolean("sound", false).putBoolean("haptics", false).commit())
        }

    private fun ComposeUiTest.enableFromHome() {
        f101Tap("settings")
        enableChaos()
        goHome()
    }

    private fun ComposeUiTest.enableChaos() {
        chaosState(false)
        f101Tap(tile)
        await(confirm)
        f101Tap("chaos-on")
        chaosState(true)
        motionTag(confirm).assertDoesNotExist()
    }

    private fun ComposeUiTest.disableChaos() {
        chaosState(true)
        f101Tap(tile)
        motionTag(confirm).assertDoesNotExist()
        chaosState(false)
    }

    private fun ComposeUiTest.chaosState(on: Boolean) {
        assertTrue("Settings is missing the required $tile tile", motionTagExists(tile))
        motionTag(tile).assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState(on)))
    }

    private fun ComposeUiTest.checkWarning(language: String) {
        val warning = if (language == "en") "Word filtering is greatly relaxed: swear words and insults may appear."
            else "Смысловая фильтрация сильно ослаблена: могут попадаться ругательства и оскорбления."
        val on = if (language == "en") "Turn on" else "Включить"
        val cancel = if (language == "en") "Cancel" else "Отмена"
        val message = onAllNodes(hasAnyAncestor(hasTestTag(confirm)), useUnmergedTree = true).fetchSemanticsNodes()
            .flatMap { it.config.getOrElse(SemanticsProperties.Text) { emptyList() } }.map { it.text }
        assertEquals("exact $language confirmation copy", setOf(warning, on, cancel),
            message.toSet() - chaosLabel(language))
        for ((tag, label) in listOf("chaos-on" to on, "chaos-cancel" to cancel)) {
            val withinButton = hasTestTag(tag) or hasAnyAncestor(hasTestTag(tag))
            onNode(hasText(label) and withinButton, useUnmergedTree = true).assertExists()
        }
    }

    private fun chaosLabel(language: String) = if (language == "en") "Chaotic mode" else "Хаотический режим"

    private fun ComposeUiTest.paste(code: String) {
        motionTag("code-input").performTextReplacement(code)
        f101Tap("import")
    }

    private fun ComposeUiTest.goHome() {
        f101Tap("home")
        await("home-screen")
    }

    private fun ComposeUiTest.leaveBoard() {
        f101Tap("game-menu")
        f101Tap("menu-home")
        await("home-screen")
    }

    private fun ComposeUiTest.checkWheel(level: Level) {
        fun texts(node: androidx.compose.ui.semantics.SemanticsNode): String =
            node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.joinToString("") { it.text } +
                node.children.joinToString("") { texts(it) }
        val actual = level.wheel.indices.joinToString("") { texts(motionTag("letter:$it").fetchSemanticsNode()) }
        assertEquals("visible wheel", level.wheel.uppercase().toList().sorted(), actual.toList().sorted())
    }

    private fun ComposeUiTest.await(tag: String) =
        waitUntil("visible $tag", 10_000) { motionTagExists(tag) }

    private fun normalEndless(engine: Engine): Level =
        (trailingBoolean(Engine::class.java, "endless", 4)?.invoke(engine, tier, index, salt, false)
            ?: engine.endless(tier, index, salt)) as Level

    private fun chaoticEndless(engine: Engine): Level =
        requiredMethod(Engine::class.java, "endless", 4).invoke(engine, tier, index, salt, true) as Level

    private fun chaoticCustom(engine: Engine) =
        (requiredMethod(Engine::class.java, "custom", 3).invoke(engine, shape, seed, true) as CustomResult.Filled).level

    private fun customCode(language: String): String {
        val normal = ShareCode.encode(shape, seed, language)
        val fields = ShareCode.decode(normal)
        val evolved = Decoded::class.java.constructors.singleOrNull {
            it.parameterCount == 6 && it.parameterTypes.last() == Boolean::class.javaPrimitiveType
        }
        assertNotNull("Decoded lacks the chaotic share-code field", evolved)
        val decoded = checkNotNull(evolved).newInstance(shape, seed, fields.genVersion, fields.dictVersion, language, true) as Decoded
        val code = ShareCode.encode(decoded)
        assertNotEquals("chaotic code must signal consent", normal, code)
        val roundTrip = ShareCode.decode(code)
        assertEquals(decoded, roundTrip)
        assertEquals(true, readChaos(roundTrip))
        return code
    }

    private fun readChaos(value: Any) = value.javaClass.methods.singleOrNull {
        it.name in setOf("getChaotic", "isChaotic", "getChaos", "isChaos") && it.parameterCount == 0
    }?.invoke(value) as? Boolean

    private fun trailingBoolean(owner: Class<*>, name: String, arity: Int) = owner.methods.singleOrNull {
        it.name == name && it.parameterCount == arity && it.parameterTypes.last() == Boolean::class.javaPrimitiveType
    }

    private fun requiredMethod(owner: Class<*>, name: String, arity: Int) =
        trailingBoolean(owner, name, arity).also { assertNotNull("${owner.simpleName}.$name lacks chaotic", it) }!!

    private fun prefix(language: String) = if (language == "ru") "ru:" else ""

    private fun chaosWords(language: String): Set<String> = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "tools/data/grid/chaos-$language.txt") }.first(File::isFile).readLines().toSet()

    private class FailingCommit(private val prefs: SharedPreferences) : SharedPreferences by prefs {
        var fail = true
        override fun edit(): SharedPreferences.Editor {
            val editor = prefs.edit()
            return object : SharedPreferences.Editor by editor {
                override fun putString(key: String, value: String?) = apply { editor.putString(key, value) }
                override fun putLong(key: String, value: Long) = apply { editor.putLong(key, value) }
                override fun putBoolean(key: String, value: Boolean) = apply { editor.putBoolean(key, value) }
                override fun remove(key: String) = apply { editor.remove(key) }
                override fun commit(): Boolean {
                    if (!fail) return editor.commit()
                    editor.apply()
                    return false
                }
            }
        }
    }
}
