package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.SharedPreferences
import android.content.res.AssetManager
import android.os.Looper
import android.os.SystemClock
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.MainActivity
import com.miklushov.wordwisp.PROGRESS_PREFS
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.time.ZoneId
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.system.measureNanoTime
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.annotation.ResourcesMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowArscAssetManager14
import org.robolectric.util.ReflectionHelpers.ClassParameter

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi",
    shadows = [F110DefinitionAssetShadow::class])
@ResourcesMode(ResourcesMode.Mode.BINARY)
class F110DefinitionAssetsTest {
    private val words = listOf(Placed("stone", 0, 0, 0), Placed("net", 0, 3, 1))
    private val stone = Level(Tier.MEDIUM, "stone", "stone", words, emptyList(), emptyList(), 0.0, 0, 0)
    private val bonus = ("ens eon eons nest net nets noes nos nose not notes oes one ones ons onset ose sen sent " +
        "set seton snot son sone sot steno ten tens toe toes").split(' ').map(String::uppercase)

    @Test fun dailyDefinitionReadsWaitForBonusCardAndRunOffMain() = withColdApp { prefs, assets ->
        val engine = assets.readEngine("en")
        val level = stone.copy(words = listOf(words.first(), Placed("note", 0, 3, 1)))
        assertEquals(30, bonus.distinct().size)
        bonus.forEach { assertEquals(it, Trace.Bonus, engine.classify(level, it, emptySet())) }
        val store = ProgressStore(prefs)
        val route = dailyKey(5, Tier.MEDIUM)
        store.rememberLevel(route, level)
        store.saveProgress(route, GameProgress(emptySet(), bonus = bonus), route, 0)
        store.closeBoard()
        f101Tap("daily")
        waitUntilAtLeastOneExists(hasTestTag("wheel"), 5_000, useUnmergedTree = true)
        assertEquals("The fixture opened the seeded Daily board", route, runOnIdle { store.activeRoute() })
        assertEquals(bonus, runOnIdle { store.progress(route, level).bonus })
        assertQuietBoard()
        f101Tap("bonus words")
        val chips = onAllNodesWithTag("bonus-word", useUnmergedTree = true)
        assertEquals("The bonus list actually contains all 30 chips", 30, chips.fetchSemanticsNodes().size)
        motionTag("definition").assertDoesNotExist()
        val chip = onNode(hasTestTag("bonus-word") and hasText("NOTES"), useUnmergedTree = true)
        chip.assertHasClickAction()
        assertNoOpens("Daily bonus list")
        chip.performScrollTo().performTouchInput { click() }
        waitForDefinition("notes → note")
        assertBackgroundReads("Daily bonus card")
    }

    @Test fun endlessDefinitionReadsWaitForResultBonusCardAndRunOffMain() = withColdApp { prefs, assets ->
        val store = ProgressStore(prefs)
        val route = "endless:MEDIUM:0"
        val level = stone.copy(words = listOf(words.first(), Placed("note", 0, 3, 1)))
        assertEquals(Trace.Bonus, assets.readEngine("en").classify(level, "tone", emptySet()))
        store.rememberLevel(route, level)
        f101Tap("mode:endless")
        waitUntilAtLeastOneExists(hasTestTag("wheel"), 5_000, useUnmergedTree = true)
        assertQuietBoard()
        motionTrace("tone")
        assertEquals(listOf("TONE"), runOnIdle { store.progress(route, level).bonus })
        assertQuietBoard()
        level.words.forEach { motionTrace(it.word); waitForIdle() }
        waitUntilAtLeastOneExists(hasTestTag("result-bonus"), 5_000, useUnmergedTree = true)
        motionTag("definition").assertDoesNotExist()
        val chip = onNode(hasTestTag("result-bonus-word") and hasText("TONE"), useUnmergedTree = true)
        chip.assertIsDisplayed().assertHasClickAction()
        assertNoOpens("Result bonus list")
        chip.performTouchInput { click() }
        waitForDefinition("tone")
        assertBackgroundReads("Result bonus card")
    }

    private fun withColdApp(verify: ComposeUiTest.(SharedPreferences, AssetManager) -> Unit) =
        runEmptyComposeUiTest {
            val today = launchDate.plusDays(5).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant()
            check(SystemClock.setCurrentTimeMillis(today.toEpochMilli()))
            val app = RuntimeEnvironment.getApplication()
            val prefs = app.getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)
            check(prefs.edit().clear().putString(LANGUAGE_KEY, "en")
                .putBoolean("sound", false).putBoolean("haptics", false).commit())
            F110DefinitionAssetShadow.opens.clear()
            runOnUiThread { app.assets.open("definitions.bin").use { assertTrue(it.read() >= 0) } }
            val probe = F110DefinitionAssetShadow.opens.single()
            assertEquals("definitions.bin", probe.path)
            assertTrue("The probe must recognize main-thread opens and reads",
                probe.openedOnMain && probe.readOnMain.get())
            F110DefinitionAssetShadow.opens.clear()

            Robolectric.buildActivity(MainActivity::class.java).setup().use {
                assertNoOpens("app start")
                waitUntilAtLeastOneExists(hasTestTag("home-screen"), 5_000)
                waitForIdle()
                assertNoOpens("Home")
                verify(prefs, app.assets)
            }
        }

    private fun ComposeUiTest.assertQuietBoard() {
        motionTag("wheel").assertIsDisplayed()
        motionTag("definition").assertDoesNotExist()
        onAllNodesWithTag("bonus-word", useUnmergedTree = true).assertCountEquals(0)
        assertNoOpens("board before a card or bonus list is shown")
    }

    private fun assertNoOpens(screen: String) =
        assertEquals("W6 opened definition files on $screen", emptyList<String>(), openedPaths())

    private fun assertBackgroundReads(screen: String) {
        val opens = F110DefinitionAssetShadow.opens.toList()
        assertTrue("Fixture must read definitions for $screen", opens.any { it.wasRead.get() })
        val mainThread = opens.filter { it.openedOnMain || it.readOnMain.get() }
        assertTrue("W6 opened or read definition files on the main thread for $screen: $mainThread", mainThread.isEmpty())
    }

    private fun openedPaths() = F110DefinitionAssetShadow.opens.map { it.path }

    @Test fun directCardReadsOnceAndSettledCardRequestsNoComposeFrames() = f101Window {
        val progress = mutableStateOf(GameProgress(words.first().cells().toSet()))
        setContent { PlayGame(stone, Modifier.fillMaxSize(), progress) { _, _, respond -> respond(Trace.None) } }
        val cell = motionTag("cell:0:0").assertHasClickAction()
        F110DefinitionAssetShadow.opens.clear()
        val before = mainClock.currentTime
        cell.performTouchInput { click() }
        waitForDefinition("stone")
        waitForIdle()
        val settled = mainClock.currentTime
        assertTrue("Opening the card advances the Compose clock", settled > before)
        repeat(5) {
            motionTag("definition").assertIsDisplayed()
            waitForIdle()
        }
        val extra = mainClock.currentTime - settled
        val opens = openedPaths()
        println("F110 direct card: opens=$opens, entrance=${settled - before}ms, idle clock advancement=${extra}ms")
        assertEquals(listOf("definitions.bin"), opens)
        assertEquals("No pending Compose frame work on a settled card", 0L, extra)
    }

    @Test fun missingLinkBaseUsesFallback() = withAsset("stone\t=\tabsent\n") {
        waitForDefinition("stone → absent")
        motionTag("definition-text").assertTextEquals("No definition")
        assertEquals(listOf("definitions.bin", "definitions.bin"), openedPaths())
    }

    @Test fun unreadableAssetUsesFallback() = withAsset(fails = true) {
        waitForDefinition("stone")
        motionTag("definition-text").assertTextEquals("No definition")
        assertEquals(listOf("definitions.bin"), openedPaths())
    }

    @Test fun russianYoKeepsSpellingAndLooksUpFoldedKey() = f101Window(F101Window(390, 844, 1f, "ru")) {
        val placed = Placed("ёжик", 0, 0, 0)
        val level = stone.copy(wheel = "ёжики", root = "ёжики", words = listOf(placed, Placed("жик", 0, 1, 1)))
        assertEquals("ru", level.language)
        val assets = requireNotNull(activity).assets
        val rows = GZIPInputStream(assets.open("ru/definitions.bin")).bufferedReader().useLines { lines ->
            lines.filter { it.startsWith("ежик\t") || it.startsWith("ёжик\t") }.toList()
        }
        val (key, source, expected) = rows.single().split('\t', limit = 3)
        assertEquals("The packaged key is folded", "ежик", key)
        assertNotEquals("The fixture is a direct definition", "=", source)
        F110DefinitionAssetShadow.opens.clear()
        val progress = mutableStateOf(GameProgress(placed.cells().toSet()))
        setContent { PlayGame(level, Modifier.fillMaxSize(), progress) { _, _, respond -> respond(Trace.None) } }
        motionTag("cell:0:0").assertTextEquals("Ё").assertHasClickAction().performTouchInput { click() }
        waitForDefinition("ёжик")
        motionTag("definition-text").assertTextEquals(expected)
        assertEquals(listOf("ru/definitions.bin"), openedPaths())
    }

    @Test fun timesLastRecordInEachPackagedFile() {
        val assets = RuntimeEnvironment.getApplication().assets
        val lookup = Class.forName("com.miklushov.wordwisp.ui.DefinitionsKt")
            .getDeclaredMethod("definitions", AssetManager::class.java, String::class.java, List::class.java)
            .apply { isAccessible = true }
        fun time(language: String, path: String, word: String, expected: String, opens: Int) {
            fun read() {
                F110DefinitionAssetShadow.opens.clear()
                val result = (lookup.invoke(null, assets, language, listOf(word)) as List<*>).single()!!
                val actual = result.javaClass.getDeclaredField("text").apply { isAccessible = true }.get(result)
                assertEquals("Definition for $word", expected, actual)
                assertEquals("Asset opens for $word", List(opens) { path }, openedPaths())
            }
            val first = measureNanoTime { read() }
            val samples = List(11) { measureNanoTime { read() } }.sorted()
            println("F110 JVM $language $word: first=${first / 1e6}ms, median=${samples[5] / 1e6}ms, " +
                "range=${samples.first() / 1e6}..${samples.last() / 1e6}ms, opens per lookup=$opens")
        }
        for ((language, path) in listOf("en" to "definitions.bin", "ru" to "ru/definitions.bin")) {
            val rows = GZIPInputStream(assets.open(path)).bufferedReader().readLines()
            val (word, _, text) = rows.last { !it.contains("\t=\t") }.split('\t', limit = 3)
            time(language, path, word, text, 1)
            val (last, source, lemma) = rows.last().split('\t', limit = 3)
            if (source == "=") {
                val (_, origin, definition) = rows.single { it.startsWith("$lemma\t") }.split('\t', limit = 3)
                assertNotEquals("The lemma must have its own definition", "=", origin)
                time(language, path, last, definition, 2)
            }
        }
    }

    private fun withAsset(row: String = "", fails: Boolean = false, checkCard: ComposeUiTest.() -> Unit) =
        f101Window {
            F110DefinitionAssetShadow.opens.clear()
            F110DefinitionAssetShadow.override = {
                if (fails) throw IOException("Injected unreadable definition asset")
                gzip(row)
            }
            try {
                val progress = mutableStateOf(GameProgress(words.first().cells().toSet()))
                setContent { PlayGame(stone, Modifier.fillMaxSize(), progress) { _, _, respond -> respond(Trace.None) } }
                motionTag("cell:0:0").assertTextEquals("S").assertHasClickAction().performTouchInput { click() }
                checkCard()
            } finally {
                F110DefinitionAssetShadow.override = null
            }
        }

    private fun gzip(line: String): InputStream {
        val bytes = ByteArrayOutputStream()
        GZIPOutputStream(bytes).use { it.write(line.toByteArray()) }
        return bytes.toByteArray().inputStream()
    }
}

@Implements(AssetManager::class)
class F110DefinitionAssetShadow : ShadowArscAssetManager14() {
    @RealObject private lateinit var assets: AssetManager

    @Implementation
    fun open(fileName: String, accessMode: Int): InputStream {
        fun original(): InputStream = Shadow.directlyOn(assets, AssetManager::class.java, "open",
            ClassParameter.from(String::class.java, fileName), ClassParameter.from(Int::class.javaPrimitiveType, accessMode))
        if (fileName != "definitions.bin" && fileName != "ru/definitions.bin") return original()

        val access = AssetAccess(fileName, Thread.currentThread().name, isMainThread())
        opens.add(access)
        val stream = override?.invoke(fileName) ?: original()
        return object : FilterInputStream(stream) {
            override fun read() = super.read().also { markThread(it >= 0) }
            override fun read(buffer: ByteArray, offset: Int, length: Int) =
                super.read(buffer, offset, length).also { markThread(it > 0) }

            private fun markThread(read: Boolean) {
                if (read) access.wasRead.set(true)
                if (isMainThread()) access.readOnMain.set(true)
            }
        }
    }

    private fun isMainThread() = Looper.myLooper() == Looper.getMainLooper()

    data class AssetAccess(val path: String, val openingThread: String, val openedOnMain: Boolean) {
        val wasRead = AtomicBoolean()
        val readOnMain = AtomicBoolean()
    }

    companion object {
        val opens = ConcurrentLinkedQueue<AssetAccess>()
        @Volatile var override: ((String) -> InputStream)? = null
    }
}
