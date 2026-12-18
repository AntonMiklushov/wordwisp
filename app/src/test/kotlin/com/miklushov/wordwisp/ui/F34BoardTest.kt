@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
package com.miklushov.wordwisp.ui

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.*
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class F34BoardTest {
    // километр, wheel тмелокри. Only the folded dictionary accepts елки.
    private val seed = 491
    private val elki = listOf("#", "######", "#....#.#", "########", "#.#..#.#", "..###.###")
        .flatMapIndexed { r, row -> row.indices.filter { row[it] == '#' }.map { Cell(r, it) } }.toSet()

    @Test fun englishCodeOff() = legacy(false, false)
    @Test fun englishCodeOn() = legacy(true, false)
    @Test fun brokenCodeOff() = legacy(false, true)
    @Test fun brokenCodeOn() = legacy(true, true)

    private fun legacy(on: Boolean, broken: Boolean) = f101Window { prefs ->
        prefs.edit().putString(LANGUAGE_KEY, "ru").putBoolean("yo", on).apply()
        val store = ProgressStore(prefs, "ru")
        val code = if (broken) "broken" else ShareCode.encode(row34, 1)
        val route = "custom:$code"
        val level = (ru.custom(row34, 1) as CustomResult.Filled).level
        store.rememberLevel(route, level, route)
        val solved = GameProgress(level.words.flatMap { it.cells() }.toSet(), bonus = listOf("ЕЛКИ"))
        store.finish(route, null, launchDate, solved, 1000)
        val restored = StateRestorationTester(this)
        var generation by mutableIntStateOf(0)
        restored.setContent { key(generation) { Session(prefs) } }
        fun verify() {
            await34("result-bonus")
            onNodeWithText("ЕЛКИ", useUnmergedTree = true).assertExists()
            assertEquals(solved, store.progress(route, level))
            assertEquals(if (broken) code else ShareCode.encode(ShareCode.decode(code).copy(language = "ru")), store.level(route)!!.shareCode(code))
        }
        verify()
        restored.emulateSaveAndRestore()
        verify()
        runOnIdle { prefs.cold(); store.openBoard(route); generation++ }
        verify()
    }

    @Test fun v5OnKeepsFolded() = receive(false, "ru")
    @Test fun v6OffRejectsElki() = receive(true, "ru")
    @Test fun englishPageKeepsV6() = receive(true, "en")
    @Test fun foldedPreviewSurvivesSwitch() = receive(false, "ru", true)
    @Test fun yoPreviewSurvivesSwitch() = receive(true, "ru", true)

    private fun receive(yo: Boolean, page: String, preview: Boolean = false) = f101Window { prefs ->
        prefs.edit().putString(LANGUAGE_KEY, page).putBoolean("yo", if (preview) yo else !yo).apply()
        val engine = if (yo) yoRu else ru
        val store = ProgressStore(prefs, page)
        val shape = if (yo && !preview) elki else row34
        val start = if (yo && !preview) seed else 1
        store.openBoard("custom")
        if (preview) store.saveEditorShape(shape)
        else store.saveEditorCode(ShareCode.encode(shape, start, "ru", yo = yo))
        val mounted = Mounted()
        var generation by mutableIntStateOf(0)
        val restored = StateRestorationTester(this)
        restored.setContent { mounted.watch(); key(generation) { Session(prefs) } }
        if (preview) {
            f101Tap("generate")
            await34("play-custom")
            assertEquals(yo, ShareCode.decode(store.editorFill()!!.second).yo)
            prefs.edit().putBoolean("yo", !yo).apply()
            runOnIdle { generation++ }
        }
        val actualSeed = if (preview) ShareCode.decode(store.editorFill()!!.second).seed else start
        val code = ShareCode.encode(shape, actualSeed, "ru", yo = yo)
        val route = if (page == "ru") "custom:$code" else "custom:ru:$code"
        val sender = (engine.custom(shape, actualSeed) as CustomResult.Filled).level
        if (yo && !preview) {
            assertEquals("тмелокри", sender.wheel)
            assertEquals(Trace.Bonus, ru.classify(sender, "елки", emptySet()))
            assertEquals(Trace.None, yoRu.classify(sender, "елки", emptySet()))
        }
        f101Tap(if (preview) "play-custom" else "import")
        fun verify() {
            await34("game")
            assertEquals(route, store.activeRoute())
            assertEquals(sender, store.level(route))
            assertEquals(code, store.level(route)!!.shareCode(route.substringAfterLast(':')))
            val raw = prefs.getString((if (page == "ru") "ru:" else "") + "level:$route", null)!!
            assertEquals(yo, JSONArray(raw).optBoolean(11))
            runOnIdle {
                assertEquals(sender, mounted.level())
                assertEquals(yo, mounted.engine().yo)
                if (yo && !preview) {
                    var reply: Trace? = null
                    mounted.word("елки") { reply = it }
                    assertEquals(Trace.None, reply)
                }
            }
        }
        verify()
        restored.emulateSaveAndRestore()
        verify()
        runOnIdle { prefs.cold(); store.openBoard(route); generation++ }
        verify()
    }

    @Test fun warmYoBoardInFirstFrame() = f101Window { prefs ->
        val board = yoRu.endless(Tier.MEDIUM, 0, 1L)
        cache34("ru-yo", CompletableDeferred(Result.success(yoRu)))
        prefs.edit().putString(LANGUAGE_KEY, "ru").putBoolean("yo", false)
            .putString("ru:active-board", first).putString("ru:shown:endless:MEDIUM", first)
            .putString("ru:level:$first", JSONArray(board.encode()).put(false).put(true).toString()).apply()
        val mounted = Mounted()
        mainClock.autoAdvance = false
        setContent { mounted.watch(); Session(prefs) }
        motionTag("game").assertExists()
        runOnUiThread {
            assertEquals(board, mounted.level())
            assertTrue("first frame used the folded engine", mounted.engine().yo)
        }
        mainClock.autoAdvance = true
    }

    @Test fun yoOnGeneratesFoldedReplay() = replay(false)
    @Test fun yoOnReplaysWithoutChangingDaily() = replay(true)

    private fun replay(saved: Boolean) = f101Window { prefs ->
        prefs.edit().putString(LANGUAGE_KEY, "ru").putBoolean("yo", true).apply()
        val store = ProgressStore(prefs, "ru")
        val board = ru.daily(Tier.MEDIUM, 9)
        if (saved) store.rememberLevel("daily:9", board)
        fun daily() = prefs.all.filterKeys { it.endsWith(":daily:9") }
        val before = daily()
        val mounted = Mounted()
        setContent { mounted.watch(); App(prefs, today = { dailyDate(12) }) { Result.success(ru) } }
        f101Tap("day:9")
        f101Tap("daily")
        await34("game")
        runOnIdle {
            assertEquals(board, mounted.level())
            assertFalse(mounted.engine().yo)
        }
        assertEquals(board, store.level("replay:9"))
        assertTrue(prefs.raw("replay:9").length() <= 11)
        f101RevealHint()
        assertEquals(1, store.progress("replay:9", board).hinted.size)
        assertEquals(before, daily())
    }
}
