package com.miklushov.wordwisp.ui

import android.content.Context
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.test.core.app.ActivityScenario
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.MainActivity
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.encode
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.engine.Cell
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import java.io.File
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger
import javax.xml.parsers.DocumentBuilderFactory
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.w3c.dom.Element

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w450dp-h1100dp-port-notnight-mdpi")
class EndlessInstallOracleTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences("wordwisp", Context.MODE_PRIVATE)

    @Test fun freshInstallsShowDifferentEasyLevelOneAndStoreDifferentSalts() = runEmptyComposeUiTest {
        fun freshInstall(salt: Long): Pair<Long, Board> {
            clearInstall()
            return withSaltSource({ salt }) {
                ActivityScenario.launch(MainActivity::class.java).use {
                    await("lang:en")
                    tag("lang:en").performClick()
                    await("tutorial-close")
                    tag("tutorial-close").performClick()
                    openTier("EASY")
                    assertOpenBoard("endless:EASY:0")
                    assertEquals("A fresh game starts at index 0", 0, prefs.getInt("index:EASY", 0))
                    val snapshot = prefs.getLong(SALT_KEY, 0L) to board()
                    // Finish the non-cancellable prefetch before clearing preferences for the next install.
                    waitUntil(timeoutMillis = 10_000) { prefs.contains("level:endless:EASY:1") }
                    snapshot
                }
            }
        }

        val (firstSalt, firstBoard) = freshInstall(1L)
        val (secondSalt, secondBoard) = freshInstall(2L)
        assertNotEquals("Two cleared installs showed the same Easy #1 (wheel ${firstBoard.wheel})", firstBoard, secondBoard)
        assertEquals("First install's persisted salt", 1L, firstSalt)
        assertEquals("Second install's persisted salt", 2L, secondSalt)
    }

    @Test fun installSaltIsCreatedOnceAcrossActivityRecreationAndLanguageChange() = runEmptyComposeUiTest {
        clearInstall()
        val calls = AtomicInteger()
        val pinned = Long.MIN_VALUE + 137
        withSaltSource({ pinned + calls.getAndIncrement() }) {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                await("lang:en")
                tag("lang:en").performClick()
                await("tutorial-close")
                tag("tutorial-close").performClick()
                openTier("EASY")
                val before = board()
                val initialSalt = prefs.getLong(SALT_KEY, 0L)
                scenario.recreate()
                assertEquals("Recreation keeps the board on screen", before, board())
                scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                await("settings")
                tag("settings").performScrollTo().performClick()
                await("setting:language")
                tag("setting:language").performScrollTo().performClick()
                waitUntil(timeoutMillis = 10_000) { prefs.getString("game-language", null) == "ru" }
                waitForIdle()
                scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                openTier("EASY")
                assertTrue("Russian Easy must use its own dictionary", board().wheel.all { it in 'А'..'Я' })
                assertTrue("Russian Easy draft was persisted", prefs.contains("ru:level:endless:EASY:0"))
                waitUntil(timeoutMillis = 10_000) { prefs.contains("ru:level:endless:EASY:1") }
                assertEquals("First Endless open persisted one nonzero 64-bit salt", pinned, initialSalt)
                assertEquals("Both languages and both activities use the same salt", pinned, prefs.getLong(SALT_KEY, 0L))
                assertEquals("Entropy calls, including next-level prefetch", 1, calls.get())
            }
        }
    }

    @Test fun upgradeDropsOldSavedProgressAndSaltsTheNewDraft() = runEmptyComposeUiTest {
        clearInstall()
        val index = 7
        val route = "endless:EASY:$index"
        val saved = Level(Tier.EASY, "zebra", "zebra",
            listOf(Placed("zebra", 0, 0, 0), Placed("bar", 0, 2, 1)),
            emptyList(), emptyList(), 0.0, 0, 0)
        val progress = GameProgress(revealed = setOf(Cell(0, 2)), hinted = setOf(Cell(0, 2))).encode()
        check(prefs.edit().putInt("index:EASY", index).putString("active-board", route)
            .putString("level:$route", saved.releasePayload()).putString("progress:$route", progress).commit())

        withSaltSource({ 3L }) {
            ActivityScenario.launch(MainActivity::class.java).use {
                await("home-screen")
                assertFalse(motionTagExists("wheel"))
                assertEquals("Legacy counter", index, prefs.getInt("index:EASY", -1))
                assertNull("Legacy board payload was dropped", prefs.getString("level:$route", null))
                assertNull("Legacy progress payload was dropped", prefs.getString("progress:$route", null))
                openTier("EASY")
                assertOpenBoard(route)
                val fresh = app.motionEngine().endless(Tier.EASY, index, 3L)
                val visible = board()
                assertEquals("Current salted wheel on screen", fresh.wheel.uppercase().toList().sorted().joinToString(""), visible.wheel)
                val cells = fresh.words.flatMap { it.cells() }.associate { "cell:${it.r}:${it.c}" to "" }
                assertEquals("Fresh board has no carried hint", cells, visible.cells)
                assertEquals("Current board payload", fresh.encode(), prefs.getString("level:$route", null))
                waitUntil(timeoutMillis = 10_000) { prefs.contains("level:endless:EASY:${index + 1}") }
                assertEquals("Upgrade salted the regenerated levels", 3L, prefs.getLong(SALT_KEY, 0L))
            }
        }
    }

    @Test fun upgradeReplacesTheUnplayedLegacyPrefetchWhenPlayerPressesNext() = runEmptyComposeUiTest {
        clearInstall()
        val index = 7
        val route = "endless:EASY:$index"
        val nextRoute = "endless:EASY:${index + 1}"
        val engine = app.motionEngine()
        val current = engine.endless(Tier.EASY, index)
        val prefetched = engine.endless(Tier.EASY, index + 1)
        val hinted = current.words.flatMap { it.cells() }.first { it !in current.reveal }
        val progress = GameProgress(current.reveal.toSet() + hinted, hinted = setOf(hinted)).encode()
        // The previous app saves the next level while its player is still on this board.
        check(prefs.edit().putString("game-language", "en").putInt("index:EASY", index)
            .putString("active-board", route).putString("level:$route", current.releasePayload())
            .putString("progress:$route", progress).putLong("elapsed:$route", 31_000)
            .putString("level:$nextRoute", prefetched.releasePayload()).commit())

        withSaltSource({ 3L }) {
            ActivityScenario.launch(MainActivity::class.java).use {
                await("home-screen")
                assertFalse(motionTagExists("wheel"))
                assertEquals(index, prefs.getInt("index:EASY", -1))
                assertNull("Old active board was dropped", prefs.getString("level:$route", null))
                assertNull("Old progress was dropped", prefs.getString("progress:$route", null))
                assertNull("Old timer was dropped", prefs.all["elapsed:$route"])
                assertNull("Old prefetch was dropped", prefs.getString("level:$nextRoute", null))
                openTier("EASY")
                assertOpenBoard(route)
                val fresh = engine.endless(Tier.EASY, index, 3L)
                assertEquals(fresh.encode(), prefs.getString("level:$route", null))
                assertTrue("Old hint did not fill the new board", board().cells.values.all(String::isEmpty))

                for (word in fresh.words) {
                    if (motionTagExists("result")) break
                    val visible = board().cells
                    if (word.cells().any { visible.getValue("cell:${it.r}:${it.c}").isEmpty() }) motionTrace(word.word)
                }
                await("next")
                tag("next").performClick()
                assertOpenBoard(nextRoute)
                val actual = checkNotNull(ProgressStore(prefs).level(nextRoute))
                assertEquals(index + 1, prefs.getInt("index:EASY", -1))
                assertEquals(actual.wheel.uppercase().toList().sorted().joinToString(""), board().wheel)
                assertNotEquals("Next showed the old, unplayed Easy #9 root", prefetched.root, actual.root)
                assertEquals(3L, prefs.getLong(SALT_KEY, 0L))
            }
        }
    }

    @Test fun mainPreferencesAreIncludedInModernAndLegacyDeviceTransfer() {
        val repo = generateSequence(File(".").canonicalFile) { it.parentFile }
            .first { it.resolve("app/src/main/res").isDirectory }
        val res = repo.resolve("app/src/main/res")
        fun read(path: String) = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(res.resolve(path)).documentElement
        val modern = read("xml/data_extraction_rules.xml")
        val transfer = modern.getElementsByTagName("device-transfer").item(0) as Element
        assertTrue("Modern device transfer must carry wordwisp.xml", transfer.coversPrefs("include"))
        assertTrue("Modern device transfer excludes wordwisp.xml", !transfer.coversPrefs("exclude"))
        val legacy = read("xml-v28/backup_rules.xml")
        assertTrue("API 28–30 backup must include wordwisp.xml for deviceToDeviceTransfer",
            legacy.rules("include").any {
                it.getAttribute("domain") == "sharedpref" && it.getAttribute("path") == "wordwisp.xml" &&
                    it.getAttribute("requireFlags") == "deviceToDeviceTransfer"
            })
        assertTrue("API 28–30 backup excludes wordwisp.xml", !legacy.coversPrefs("exclude"))
    }

    private fun Element.rules(tag: String): List<Element> {
        val elements = getElementsByTagName(tag)
        return List(elements.length) { elements.item(it) as Element }
    }

    private fun Element.coversPrefs(tag: String) = rules(tag).any {
        it.getAttribute("domain") == "sharedpref" && it.getAttribute("path") in setOf(".", "wordwisp.xml")
    }

    private fun Level.releasePayload(): String = JSONArray(encode()).apply { remove(9) }.toString()

    private fun clearInstall() {
        check(prefs.edit().clear().commit())
        check(app.getSharedPreferences("wordwisp-bloom", Context.MODE_PRIVATE).edit().clear().commit())
        SystemClock.setCurrentTimeMillis(launchDate.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
    }

    private fun <T> withSaltSource(source: () -> Long, run: () -> T): T {
        // Worker hook: ProgressStore companion's @JvmField internal var endlessSaltForTests: (() -> Long)? = null.
        // Use it only as the entropy source, and store the chosen Long under endless-salt in wordwisp.
        // Reflection lets base exercise the UI even before the hook exists.
        val hook = try {
            ProgressStore::class.java.getDeclaredField("endlessSaltForTests").apply { isAccessible = true }
        } catch (_: NoSuchFieldException) {
            null
        }
        val previous = hook?.get(null)
        hook?.set(null, source)
        try {
            return run()
        } finally {
            hook?.set(null, previous)
        }
    }

    private fun ComposeUiTest.tag(name: String) = onNodeWithTag(name, useUnmergedTree = true)

    private fun ComposeUiTest.await(name: String) =
        waitUntilAtLeastOneExists(hasTestTag(name), timeoutMillis = 10_000, useUnmergedTree = true)

    private fun ComposeUiTest.openTier(tier: String) {
        val name = f101Route("tier:$tier")
        await(name)
        tag(name).performScrollTo().performClick()
        await("wheel")
    }

    private fun ComposeUiTest.assertOpenBoard(route: String) {
        await("wheel")
        tag("wheel").assertIsDisplayed()
        assertEquals("Active route of the open Endless board", route, runOnIdle { ProgressStore(prefs).activeRoute() })
    }

    private data class Board(val wheel: String, val cells: Map<String, String>)

    private fun ComposeUiTest.board(): Board {
        await("wheel")
        val nodes = onAllNodes(SemanticsMatcher("grid cells or wheel letters") {
            val tag = it.config.getOrNull(SemanticsProperties.TestTag).orEmpty()
            tag.startsWith("cell:") || tag.startsWith("letter:")
        }, useUnmergedTree = true).fetchSemanticsNodes()
        val (letters, cells) = nodes.associate { node ->
            node.config[SemanticsProperties.TestTag] to
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("") { it.text }
        }.entries.partition { it.key.startsWith("letter:") }
        val wheel = letters.flatMap { it.value.toList() }.sorted().joinToString("")
        assertTrue("Wheel and grid semantics are required", wheel.isNotEmpty() && cells.isNotEmpty())
        return Board(wheel, cells.associate { it.toPair() })
    }

    private companion object {
        const val SALT_KEY = "endless-salt"
    }
}
