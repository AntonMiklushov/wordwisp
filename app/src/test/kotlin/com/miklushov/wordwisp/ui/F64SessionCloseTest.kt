package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.GEN_VERSION
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSystem
import org.robolectric.util.ReflectionHelpers

@OptIn(ExperimentalTestApi::class)
@RunWith(F64PreferenceRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi", shadows = [F64PreferenceEditor::class])
class F64SessionCloseTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private fun prefs(name: String) = app.getSharedPreferences(name, Context.MODE_PRIVATE)
    private val boardPrefs get() = prefs(PROGRESS_PREFS)
    private val bloomPrefs get() = prefs("wordwisp-bloom")
    private val day = launchDate.plusDays(1)
    private val wall = day.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val prior = (200 downTo 110 step 10).map { BloomScore(it, day.toString()) }
    private val withTie = (prior + BloomScore(180, day.toString())).sortedByDescending { it.score }.take(10)
    private val store get() = ProgressStore(boardPrefs, "en", bloomPrefs)

    @Test fun boardSolveIsAtomicAtEveryPrefix() = runEmptyComposeUiTest {
        fixture()
        val level = app.assets.readEngine("en").daily(Tier.MEDIUM, 1)
        val cells = level.words.flatMap(Placed::cells).toSet()
        val (word, missing) = level.words.firstNotNullOf { placed ->
            placed.cells().firstOrNull { cell -> cell !in level.reveal &&
                level.words.count { cell in it.cells() } == 1 }?.let { placed.word to it }
        }
        val partial = GameProgress(cells - missing, inputDate = day, dailyEligible = true)
        store.rememberLevel("daily:1", level, "daily:1")
        store.markPlayed(1)
        store.saveProgress("daily:1", partial, "daily:1", 37_000)
        val cuts = Robolectric.buildActivity(MainActivity::class.java).setup(currentSavedStateWithoutComposeRoute()).use {
            await("wheel")
            capture {
                drag(word, level.wheel.length)
                await("result")
            }
        }
        val problems = mutableListOf<String>()
        verify(problems, "final board edit") {
            val progressCut = cuts.indexOfFirst { it.image.progress()?.revealed == cells }
            val resultCut = cuts.indexOfFirst { "result:daily:1" in it.image.board }
            assertTrue("Final progress was written", progressCut > 0)
            assertEquals("The final word and result first appear together", progressCut, resultCut)
        }
        sweep("solve", cuts, problems) { before, after, cold ->
            val solved = before.progress()?.revealed == cells
            common(after, prior, if (solved) 2 else 1)
            assertEquals("Result and final progress share an edit", solved, after.board.containsKey("result:daily:1"))
            if (solved) {
                assertEquals(cells, after.progress()?.revealed)
                val result = JSONArray(after.board.getValue("result:daily:1") as String)
                assertEquals(37L, result.getLong(0))
                assertEquals("Only the solve time is stored", 1, result.length())
            } else assertEquals(if (cold) null else partial, after.progress())
        }
    }

    @Test fun boardRestartDraftAndAdvancePreserveDurableData() = runEmptyComposeUiTest {
        fixture()
        val level = app.assets.readEngine("en").daily(Tier.MEDIUM, 0)
        val custom = "custom:fixture"
        val endless = "endless:EASY:0"
        val progress = GameProgress(level.reveal.toSet(), bonus = listOf("DRAFT"))
        val cuts = capture {
            check(boardPrefs.edit().putLong(ENDLESS_SALT_KEY, 64L).commit())
            store.rememberLevel(custom, level)
            store.openBoard(custom)
            store.saveProgress(custom, progress, custom, 5_000)
            store.saveElapsed(custom, 6_000)
            store.restartBoard(custom)
            store.rememberLevel(endless, level, endless)
            store.advance(Tier.EASY, 0, endless)
            store.closeBoard()
        }
        sweep("board maintenance", cuts) { before, after, cold ->
            common(after, prior)
            for (key in listOf("active-board", "progress:$custom", "elapsed:$custom", "elapsed:$endless")) {
                assertEquals(key, if (cold) null else before.board[key], after.board[key])
            }
            for (key in listOf(ENDLESS_SALT_KEY, "index:EASY", "level:$endless", "level:$custom")) {
                assertEquals(key, before.board[key], after.board[key])
            }
        }
    }

    @Test fun bloomHpEndRecordsIdenticalScoresExactlyOnceAtEveryPrefix() = runEmptyComposeUiTest {
        fixture()
        val elapsed = mutableLongStateOf(0)
        val engine = app.assets.readEngine("en")
        seedBloom(641, wall)
        store.openBoard("bloom")
        val cuts = Robolectric.buildActivity(ComponentActivity::class.java).setup().use { host ->
            host.get().setContent {
                App(engine, boardPrefs, { day }, { wall + elapsed.longValue }, { elapsed.longValue }, { null })
            }
            await("hp")
            capture {
                runOnIdle { elapsed.longValue = 160_000 }
                await("bloom-result")
            }
        }
        check(SystemClock.setCurrentTimeMillis(wall + 160_000))
        assertTrue("HP expiry wrote a Bloom result", cuts.any { it.image.history() == withTie })
        sweep("HP expiry", cuts, openRestoredBloom = true) { _, after, _ ->
            common(after, withTie)
            assertFalse("The expired run cannot reopen as live", after.live("bloom-run") || after.live("bloom-confirmed"))
        }
        assertAtomicBloomEnd(cuts, seed = 641)
    }

    @Test fun bloomStartOverRecordsOldRunAtEveryPrefix() = runEmptyComposeUiTest {
        fixture()
        val cuts = Robolectric.buildActivity(MainActivity::class.java).setup(currentSavedStateWithoutComposeRoute()).use {
            openBloom(seed = 642)
            tag("game-menu").performClick()
            capture {
                tag("menu-restart").performClick()
                waitUntil("Start over writes its new seed", 5000) {
                    image().seed("bloom-run")?.let { it != 642L } == true && image().history() == withTie
                }
            }
        }
        assertTrue("Start over wrote the old run's score", cuts.any { it.image.history() == withTie })
        val problems = mutableListOf<String>()
        verify(problems, "Start over write") { assertAtomicBloomEnd(cuts, seed = 642) }
        sweep("Start over", cuts, problems) { before, after, cold ->
            val ended = before.history() == withTie
            common(after, if (ended) withTie else prior)
            val expectedSeed = if (cold) null else before.seed("bloom-run")
            assertEquals("A dropped old Bloom run cannot reopen", expectedSeed, after.seed("bloom-run"))
            assertFalse("No transient confirmation remains", after.bloom.containsKey("bloom-confirmed"))
        }
    }

    @Test fun coldCloseIsSynchronousAndDurableAtEveryPrefix() = runEmptyComposeUiTest {
        fixture()
        val level = app.assets.readEngine("en").daily(Tier.MEDIUM, 1)
        store.rememberLevel("daily:1", level, "daily:1")
        store.saveProgress("daily:1", GameProgress(level.reveal.toSet(), bonus = listOf("OLD")), "daily:1", 10_000)
        val russian = ProgressStore(boardPrefs, "ru", bloomPrefs)
        val russianLevel = app.assets.readEngine("ru").daily(Tier.MEDIUM, 1)
        russian.rememberLevel("daily:1", russianLevel, "daily:1")
        russian.saveProgress("daily:1", GameProgress(russianLevel.reveal.toSet()), "daily:1", 10_000)
        seedBloom(643, wall - 160_000)
        seedBloom(644, wall, language = "ru")

        var returned = image()
        val cuts = capture {
            Robolectric.buildActivity(MainActivity::class.java).create().use {
                returned = image()
                waitUntil("Both language snapshots have been closed", 5000) {
                    image().history() == withTie && !image().live("ru:bloom-run")
                }
            }
        }
        val problems = mutableListOf<String>()
        verify(problems, "return from onCreate") {
            common(returned, withTie)
            assertEquals("Russian history is unchanged", prior, returned.history("ru:"))
            assertNull("Russian live run was dropped", returned.seed("ru:bloom-run"))
            assertNull("English unfinished progress was dropped", returned.progress())
            assertNull("Russian unfinished progress was dropped", returned.progress("ru:"))
        }
        verify(problems, "close edits") {
            assertEquals("One synchronous relevant edit per preference file",
                listOf("bloom", "board"), cuts.drop(1).filter(Cut::synchronous).mapNotNull(Cut::file).sorted())
            assertTrue("All close edits were synchronous", cuts.drop(1).all(Cut::synchronous))
        }
        sweep("cold close", cuts, problems) { before, after, cold ->
            val recorded = before.history() == withTie
            common(after, if (cold || recorded) withTie else prior)
            assertEquals("Russian live run must never score", prior, after.history("ru:"))
            if (cold || recorded) assertFalse("The English run cannot reopen as live", after.live("bloom-run"))
            else assertEquals(before.seed("bloom-run"), after.seed("bloom-run"))
            assertEquals(if (cold) null else before.seed("ru:bloom-run"), after.seed("ru:bloom-run"))
            for (prefix in listOf("", "ru:")) {
                assertEquals("Dropped unfinished progress cannot resurrect for $prefix", if (cold) null
                    else before.progress(prefix), after.progress(prefix))
                assertEquals(if (cold) null else before.board["${prefix}active-board"], after.board["${prefix}active-board"])
            }
        }
    }

    @Test
    @Config(shadows = [F64PreferenceEditor::class, BloomSubmitShadow::class],
        instrumentedPackages = ["com.miklushov.wordwisp.engine"])
    fun submissionFromAnEarlierActivityCannotResurrectAClosedRun() = runEmptyComposeUiTest {
        fixture()
        Robolectric.buildActivity(MainActivity::class.java).setup(currentSavedStateWithoutComposeRoute()).use {
            val run = openBloom(seed = 645)
            val gate = BloomSubmitShadow.Gate(run.stage.words.first().word)
            BloomSubmitShadow.gate = gate
            try {
                drag(gate.word, run.stage.wheel.length)
                waitUntil("Earlier activity's input is in flight", 5000) { gate.entered.count == 0L }
                Robolectric.buildActivity(MainActivity::class.java).create().use {
                    waitUntil("Cold close has removed the old snapshot", 5000) { image().seed("bloom-run") == null }
                    val closed = image().history()
                    gate.release.countDown()
                    waitUntil("The earlier input has returned from the engine", 5000) { gate.finished }
                    try {
                        waitUntil("Observation window for the earlier submission's write", 1000) {
                            image().seed("bloom-run") != null || image().seed("bloom-confirmed") != null
                        }
                    } catch (_: ComposeTimeoutException) {
                        // A rejected stale write leaves no preference change to wait for.
                    }
                    val problems = mutableListOf<String>()
                    verify(problems, "old submission") {
                        assertNull("A stale submission must not recreate the dropped run", image().seed("bloom-run"))
                        assertNull("A stale submission must not recreate the confirmation", image().seed("bloom-confirmed"))
                    }
                    verify(problems, "new launch") { common(image(), prior) }
                    assertEquals("The old submission cannot alter the new launch's history", closed, image().history())
                    assertTrue(problems.joinToString("\n"), problems.isEmpty())
                }
            } finally {
                gate.release.countDown()
                BloomSubmitShadow.gate = null
            }
        }
    }

    @Test fun coldStartKeepsLegacyTopTenAndDiscardsMigratedLiveBloom() = runEmptyComposeUiTest {
        fixture()
        seedBloom(646, wall)
        val legacy = image().bloom
        val migrated = legacy + ("migrated" to true)
        val cuts = listOf(legacy to emptyMap(), legacy to migrated, emptyMap<String, Any?>() to migrated)
        val problems = mutableListOf<String>()
        for ((index, cut) in cuts.withIndex()) {
            val (board, bloom) = cut
            replace(boardPrefs, image().board.filterKeys { !it.startsWith("bloom-") } + board)
            replace(bloomPrefs, bloom)
            Robolectric.buildActivity(MainActivity::class.java).create().use {
                waitUntil("Migrated live run was dropped", 5000) {
                    !boardPrefs.contains("bloom-run") && !bloomPrefs.contains("bloom-run")
                }
                verify(problems, "legacy migration prefix $index") { common(image(), prior) }
            }
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    @Test
    @Config(qualifiers = "ru-w240dp-h640dp-port-notnight-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun menuActionsHaveReadableLabelsInNarrowRussianSplitScreen() {
        val fontScale = RuntimeEnvironment.getFontScale()
        try {
            RuntimeEnvironment.setFontScale(2f)
            runEmptyComposeUiTest {
                returningPlayer("ru")
                ProgressStore(boardPrefs, "ru", bloomPrefs).openBoard("daily:1")
                restoreActivityWithSeededRoute().use { activity ->
                    assertEquals(240, activity.get().window.decorView.width)
                    assertEquals(2f, activity.get().resources.configuration.fontScale, .001f)
                    waitUntilAtLeastOneExists(hasTestTag("game-menu"), timeoutMillis = 5000)
                    onNodeWithTag("game-menu", useUnmergedTree = true).performClick()
                    val clipped = mutableListOf<String>()
                    for (tag in listOf("menu-continue", "menu-restart", "menu-home")) {
                        val layouts = mutableListOf<TextLayoutResult>()
                        onNodeWithTag(tag, useUnmergedTree = true)
                            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                        val layout = layouts.single()
                        if (layout.hasVisualOverflow) clipped += layout.layoutInput.text.text
                    }
                    assertEquals("Menu labels clipped at 240dp and 200% font", emptyList<String>(), clipped)
                }
            }
        } finally {
            RuntimeEnvironment.setFontScale(fontScale)
        }
    }

    private fun fixture() {
        check(SystemClock.setCurrentTimeMillis(wall))
        returningPlayer()
        check(boardPrefs.edit().putInt("generator", GEN_VERSION).commit())
        val level = app.assets.readEngine("en").daily(Tier.MEDIUM, 0)
        val progress = GameProgress(level.words.flatMap(Placed::cells).toSet(), inputDate = launchDate, dailyEligible = true)
        store.saveProgress("daily:0", progress, "daily:0", 44_000)
        store.markPlayed(0)
        store.finish("daily:0", 0, launchDate, progress, 44_000)
        store.saveProgress("endless:EASY:4", GameProgress(level.reveal.toSet(), bonus = listOf("DRAFT")),
            "endless:EASY:4", 8000)
        store.closeBoard()
        val top = JSONArray(prior.map { listOf(it.score, it.date) }).toString()
        check(bloomPrefs.edit().putString("bloom-top", top).putString("ru:bloom-top", top).commit())
    }

    private fun returningPlayer(language: String = "en") {
        check(boardPrefs.edit().putString(LANGUAGE_KEY, language).putBoolean("tutorial-done", true)
            .putBoolean("sound", false).putBoolean("haptics", false).commit())
    }

    private fun seedBloom(seed: Long, started: Long, language: String = "en"): BloomRun {
        val run = BloomRun.start(app.assets.readEngine(language), seed, started).copy(score = 180)
        val save = BloomSave(run, Stamp(started, SystemClock.elapsedRealtime(), null))
        runBlocking { checkNotNull(ProgressStore(boardPrefs, language, bloomPrefs).saveBloom(save, false, null)) }
        return run
    }

    private fun image() = Image(boardPrefs.all.toMap(), bloomPrefs.all.toMap())

    private data class Image(val board: Map<String, *>, val bloom: Map<String, *>) {
        fun progress(prefix: String = "") = (board["${prefix}progress:daily:1"] as? String)?.let(GameProgress::decode)
        private fun payload(key: String) = (bloom[key] as? String)?.let(::JSONArray)
        fun seed(key: String) = payload(key)?.getLong(0)
        fun live(key: String) = payload(key)?.isNull(12) == true
        fun history(prefix: String = ""): List<BloomScore> {
            val rows = JSONArray(bloom["${prefix}bloom-top"] as? String ?: "[]")
            return List(rows.length()) { index -> rows.getJSONArray(index).let { BloomScore(it.getInt(0), it.getString(1)) } }
        }
    }

    private data class Cut(val image: Image, val file: String? = null, val synchronous: Boolean = false)

    private fun capture(action: () -> Unit): List<Cut> {
        val cuts = mutableListOf(Cut(image()))
        F64PreferenceEditor.afterWrite = { prefs, sync ->
            val file = when (prefs) {
                boardPrefs -> "board"
                bloomPrefs -> "bloom"
                else -> null
            }
            if (file != null) synchronized(cuts) {
                val before = cuts.last().image
                val after = image()
                if (after != before) cuts += Cut(after, file, sync)
            }
        }
        return try {
            action()
            synchronized(cuts) { cuts.toList() }
        } finally {
            F64PreferenceEditor.afterWrite = null
        }
    }

    private fun assertAtomicBloomEnd(cuts: List<Cut>, seed: Long) {
        for ((index, cut) in cuts.withIndex()) {
            val current = cut.image
            val recorded = current.history() == withTie
            val oldStillLive = current.seed("bloom-run") == seed && current.live("bloom-run")
            assertEquals("Prefix $index records the score in the edit that ends or removes the run", !oldStillLive, recorded)
            if (recorded) assertFalse("Prefix $index did not leave an ended confirmation",
                current.bloom.containsKey("bloom-confirmed"))
        }
    }

    private fun ComposeUiTest.sweep(label: String, cuts: List<Cut>, problems: MutableList<String> = mutableListOf(),
                                   openRestoredBloom: Boolean = false, check: (Image, Image, Boolean) -> Unit) {
        val state = currentSavedStateWithoutComposeRoute()
        for ((index, cut) in cuts.withIndex()) for (cold in listOf(true, false)) {
            replace(boardPrefs, cut.image.board)
            replace(bloomPrefs, cut.image.bloom)
            val controller = Robolectric.buildActivity(MainActivity::class.java)
            val resumeBloom = !cold && openRestoredBloom && cut.image.history() != withTie
            if (cold) {
                controller.create()
                waitUntil("Cold launch settles Bloom", 5000) {
                    val current = image()
                    listOf("", "ru:").none { current.live("${it}bloom-run") || current.live("${it}bloom-confirmed") }
                }
            } else if (resumeBloom) {
                controller.setup(Bundle(state))
                waitUntilAtLeastOneExists(hasTestTag("hp") or hasTestTag("bloom-result") or hasTestTag("home-screen"),
                    timeoutMillis = 5000, useUnmergedTree = true)
                if (onAllNodesWithTag("home-screen", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()) {
                    tag("mode:bloom").performClick()
                }
                waitUntil("A restored Bloom run expires", 5000) { image().history() != prior }
            } else controller.create(Bundle(state))
            try {
                verify(problems, "$label prefix $index, ${if (cold) "cold" else "saved state"}") {
                    val after = image()
                    check(cut.image, after, cold)
                    assertEquals("The unrelated unfinished Endless board follows the close decision",
                        if (cold) null else cut.image.board["progress:endless:EASY:4"],
                        after.board["progress:endless:EASY:4"])
                }
            } finally {
                if (resumeBloom) controller.close() else controller.destroy()
            }
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    private fun verify(problems: MutableList<String>, label: String, check: () -> Unit) {
        try {
            check()
        } catch (failure: AssertionError) {
            problems += "$label: ${failure.message}"
        }
    }

    private fun common(image: Image, history: List<BloomScore>, completedDays: Int = 1) {
        assertEquals("Full Bloom top ten", history, image.history())
        assertEquals("Prior Daily result", GameResult(44).encode(), image.board["result:daily:0"])
        val days = (0 until completedDays).map(Int::toString).toSet()
        assertEquals("Daily completions", days, image.board["daily:completed"])
        assertEquals("Clean Daily completions", days, image.board["daily:clean"])
    }

    private fun replace(target: SharedPreferences, source: Map<String, *>) {
        val edit = target.edit().clear()
        for ((key, value) in source) when (value) {
            is String -> edit.putString(key, value)
            is Int -> edit.putInt(key, value)
            is Long -> edit.putLong(key, value)
            is Boolean -> edit.putBoolean(key, value)
            is Set<*> -> edit.putStringSet(key, value.filterIsInstance<String>().toSet())
            else -> error("Unexpected preference $key")
        }
        check(edit.commit())
    }

    private fun ComposeUiTest.tag(name: String) = onNodeWithTag(name, useUnmergedTree = true)
    private fun ComposeUiTest.await(name: String) {
        try {
            waitUntilAtLeastOneExists(hasTestTag(name), timeoutMillis = 5000, useUnmergedTree = true)
        } catch (timeout: ComposeTimeoutException) {
            throw AssertionError("Expected $name\n${onRoot(useUnmergedTree = true).printToString()}", timeout)
        }
    }

    private fun ComposeUiTest.openBloom(seed: Long): BloomRun {
        await("home-screen")
        val run = seedBloom(seed, ShadowSystem.currentTimeMillis())
        tag("mode:bloom").performClick()
        await("hp")
        return run
    }

    private fun ComposeUiTest.drag(word: String, wheelSize: Int) {
        val wheel = tag("wheel")
        val origin = wheel.fetchSemanticsNode().boundsInRoot.topLeft
        val slots = (0 until wheelSize).toMutableList()
        val path = word.uppercase().map { char ->
            val index = slots.first {
                tag("letter:$it").fetchSemanticsNode().config[SemanticsProperties.Text].first().text == char.toString()
            }
            slots.remove(index)
            tag("letter:$index").fetchSemanticsNode().boundsInRoot.center - origin
        }
        wheel.performTouchInput {
            down(path.first())
            for ((from, to) in path.zipWithNext()) {
                for (i in 1..4) moveTo(lerp(from, center, i / 4f))
                for (i in 1..4) moveTo(lerp(center, to, i / 4f))
            }
            up()
        }
    }
}

// Reusing the default sandbox can pair a stock editor shadow with F64's commit hook.
class F64PreferenceRunner(testClass: Class<*>) : RobolectricTestRunner(testClass, defaultInjector().build())

@Implements(className = "android.app.SharedPreferencesImpl\$EditorImpl", isInAndroidSdk = false)
class F64PreferenceEditor {
    @RealObject private lateinit var editor: SharedPreferences.Editor

    @Implementation
    protected fun apply() {
        Shadow.directlyOn<Void>(editor, className, "apply")
        observed(false)
    }

    @Implementation
    protected fun commit(): Boolean =
        Shadow.directlyOn<Boolean>(editor, className, "commit").also { if (it) observed(true) }

    private fun observed(synchronous: Boolean) {
        afterWrite?.invoke(ReflectionHelpers.getField(editor, "this\$0"), synchronous)
    }

    companion object {
        private const val className = "android.app.SharedPreferencesImpl\$EditorImpl"
        @Volatile var afterWrite: ((SharedPreferences, Boolean) -> Unit)? = null
    }
}
