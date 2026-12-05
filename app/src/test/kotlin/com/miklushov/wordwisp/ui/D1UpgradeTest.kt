package com.miklushov.wordwisp.ui

import android.content.Context
import android.os.SystemClock
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.BloomScore
import com.miklushov.wordwisp.DailyStats
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.GameResult
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.MainActivity
import com.miklushov.wordwisp.PROGRESS_PREFS
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.bloomPreferences
import com.miklushov.wordwisp.dailyDate
import com.miklushov.wordwisp.level
import com.miklushov.wordwisp.readEngine
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.GEN_VERSION
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.ShareCode
import com.miklushov.wordwisp.engine.Tier
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalTestApi::class)
class D1UpgradeTest {
    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = app.getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)
    private val bloomPrefs = app.bloomPreferences(prefs)
    private val today = dailyDate(2)
    private val fixture by lazy {
        val stream = requireNotNull(javaClass.getResourceAsStream("/d1/0.6.5-upgrade.json"))
        JSONObject(stream.bufferedReader().use { it.readText() })
    }

    @Test fun firstStartDropsOldBoardsAndSecondStartKeepsNewRecords() = runEmptyComposeUiTest {
        val oldPrefs = fixture.getJSONObject("prefs")
        bloomPrefs.edit().clear().commit()
        val edit = prefs.edit().clear()
        for (key in oldPrefs.keys()) when (val value = oldPrefs.get(key)) {
            is Boolean -> edit.putBoolean(key, value)
            is Number -> if ("index:" in key) edit.putInt(key, value.toInt()) else edit.putLong(key, value.toLong())
            is String -> edit.putString(key, value)
            is JSONArray -> edit.putStringSet(key, (0 until value.length()).map(value::getString).toSet())
            else -> error("Unexpected fixture preference $key")
        }
        assertTrue(edit.commit())
        setDate(2)
        val store = ProgressStore(prefs, "ru", bloomPrefs)
        val engine = app.assets.readEngine("ru")
        val daily = "daily:2"
        val endless = "endless:MEDIUM:7"
        val custom = "custom:${fixture.getString("code")}"
        val failures = mutableListOf<String>()
        val oldBloom = ProgressStore(prefs, "ru")
        assertNull("Fixture Bloom save is live", requireNotNull(runBlocking { oldBloom.bloom() }).run.ended)
        for (route in listOf(daily, endless, custom)) {
            val saved = JSONArray(requireNotNull(prefs.getString("ru:level:$route", null)) { "Fixture lacks $route" })
            assertEquals("Released $route has no version field", 9, saved.length())
            val progress = GameProgress.decode(requireNotNull(prefs.getString("ru:progress:$route", null)))
            assertTrue("Fixture lacks $route progress", progress.revealed.isNotEmpty())
            assertTrue("Fixture $route reveals are on the released board",
                saved.level().words.flatMap(Placed::cells).containsAll(progress.revealed))
            assertEquals(3000L, prefs.getLong("ru:elapsed:$route", 0))
        }
        fun kept() {
            assertEquals("ru", prefs.getString(LANGUAGE_KEY, null))
            assertEquals(GameSettings(tapMode = true, sound = false, haptics = false, theme = "dark"), store.settings())
            assertEquals(listOf(3, 7, 11, 17), Tier.entries.map(store::endlessIndex))
            assertEquals(listOf(3, 7, 11, 17), Tier.entries.map(store::endlessSolved))
            assertEquals(2, store.streak(today))
            val (stats, durations) = store.history(today)
            assertEquals(DailyStats(3, 2, 2, 2), stats)
            assertEquals(listOf(12L, 13L), durations.sorted())
            assertEquals(setOf(0, 1, 2) to mapOf(0 to true, 1 to true), store.dailyActivity(0..2))
            assertEquals(GameResult(12, 1), store.result("daily:0"))
            assertEquals(GameResult(13, 2), store.result("daily:1"))
            assertEquals(listOf(BloomScore(275, fixture.getString("bloomDate"))), store.bloomScores())
        }
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            await("home-screen")
            kept()
            for (route in listOf(daily, endless, custom)) {
                val old = JSONArray(oldPrefs.getString("ru:level:$route")).level()
                val actual = store.level(route)
                if (actual == old || (route != daily && actual != null)) {
                    failures += "First start kept old $route board"
                }
                if (store.elapsed(route) != 0L) failures += "First start kept old $route elapsed time"
                val blankLevel = engine.daily(Tier.MEDIUM, 2).copy(reveal = emptyList())
                if (store.progress(route, blankLevel) != GameProgress(emptySet())) {
                    failures += "First start kept old $route letters or hints"
                }
            }
            assertNull("Old active route", store.activeRoute())
            assertNull("Old live Bloom", runBlocking { store.bloom() })
            f101SelectTier(Tier.EASY)
            tap("archive")
            tap("archive:2")
            await("result")
            tag("wheel").assertDoesNotExist()
            val finished = engine.daily(Tier.EASY, 1)
            assertEquals("Finished Daily has every current cell filled",
                finished.words.flatMap(Placed::cells).toSet(), store.progress("daily:1", finished).revealed)
            tap("home")
            f101SelectTier(Tier.MEDIUM)
            tap("daily")
            await("wheel")
            val fresh = requireNotNull(store.level(daily))
            if (store.progress(daily, fresh).revealed.isNotEmpty()) failures += "New Daily opened with filled letters"
            val word = fresh.words.first()
            val part = GameProgress(word.cells().toSet())
            store.saveProgress(daily, part, daily, 4100)
            activity.recreate()
            await("wheel")
            assertEquals("System recreation keeps the new board", fresh, store.level(daily))
            assertEquals("System recreation keeps the new letters", part, store.progress(daily, fresh))
            val cell = word.cells().first()
            tag("cell:${cell.r}:${cell.c}").assertTextContains(word.word.first().uppercase())
        }

        val board = engine.daily(Tier.MEDIUM, 2)
        val solved = GameProgress(board.words.flatMap(Placed::cells).toSet())
        val result = requireNotNull(store.finish(daily, 2, today, solved, 41_000))
        assertEquals(GameResult(41, 3), result)
        val updated = store.settings().copy(tapMode = false, theme = "light")
        store.saveSettings(updated)
        val now = today.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val ended = BloomRun.start(engine, 205, now).copy(ended = now, score = 375)
        requireNotNull(runBlocking {
            store.saveBloom(BloomSave(ended, Stamp(now, SystemClock.elapsedRealtime(), null)), true, null)
        })
        ActivityScenario.launch(MainActivity::class.java).use {
            await("home-screen")
            assertEquals("Updated settings survive the second cold start", updated, store.settings())
            assertEquals("New Daily result survives the second cold start", result, store.result(daily))
            assertEquals(listOf(12L, 13L, 41L), store.history(today).second.sorted())
            assertEquals(listOf(BloomScore(375, today.toString()), BloomScore(275, fixture.getString("bloomDate"))),
                store.bloomScores())
        }
        assertTrue(failures.joinToString("; "), failures.isEmpty())
    }

    @Test fun releasedCustomCodesAreRejectedWithTheLocalizedVersionMessage() = runEmptyComposeUiTest {
        val messages = mapOf(
            "en" to "This code uses a different generator or dictionary version.",
            "ru" to "Код создан другой версией генератора или словаря.",
        )
        val problems = mutableListOf<String>()
        for ((language, code) in listOf("en" to fixture.getString("englishCode"), "ru" to fixture.getString("code"))) {
            val old = ShareCode.decode(code)
            val fresh = ShareCode.decode(ShareCode.encode(old.cells, old.seed, language))
            if (fresh.genVersion != 2 || GEN_VERSION != 2) problems += "$language generator is ${fresh.genVersion}, expected 2"
            val expectedDict = if (language == "en") 2 else 5
            if (fresh.dictVersion != expectedDict) problems += "$language dictionary is ${fresh.dictVersion}, expected $expectedDict"
            prefs.edit().clear().putString(LANGUAGE_KEY, language).putBoolean("sound", false).commit()
            ActivityScenario.launch(MainActivity::class.java).use {
                tap(f101Route("mode:custom"))
                await("code-input")
                tag("code-input").performTextReplacement(code)
                tap("import")
                waitUntil(timeoutMillis = 10_000) { tagsVisible("code-error") || tagsVisible("wheel") }
                if (!tagsVisible("code-error")) problems += "$language accepted released Custom code"
                else tag("code-error").assertTextContains(messages.getValue(language))
            }
        }
        assertTrue(problems.joinToString("; "), problems.isEmpty())
    }

    private fun setDate(day: Int) {
        val noon = dailyDate(day).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertTrue(SystemClock.setCurrentTimeMillis(noon))
    }

    private fun ComposeUiTest.tag(name: String) = onNodeWithTag(name, useUnmergedTree = true)
    private fun ComposeUiTest.tagsVisible(name: String) =
        onAllNodes(hasTestTag(name), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.await(name: String) =
        waitUntil("visible $name", timeoutMillis = 10_000) { tagsVisible(name) }
    private fun ComposeUiTest.tap(name: String) {
        await(name)
        val node = tag(name)
        if (hasAnyAncestor(hasScrollAction()).matches(node.fetchSemanticsNode())) node.performScrollTo()
        waitForIdle()
        node.performTouchInput { click() }
        waitForIdle()
    }
}
