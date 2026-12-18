package com.miklushov.wordwisp.ui

import com.miklushov.wordwisp.engine.Tier
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.MainActivity
import com.miklushov.wordwisp.PROGRESS_PREFS
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.dailyDate
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Trace
import com.miklushov.wordwisp.readEngine
import com.miklushov.wordwisp.weekdayTier
import java.io.File
import java.time.ZoneId
import java.util.zip.GZIPInputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
@OptIn(ExperimentalTestApi::class)
class D18DailyBonusUpgradeTest {
    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = app.getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)
    private val repo = generateSequence(File(".").canonicalFile) { it.parentFile }
        .first { it.resolve("tools/data/grid").isDirectory }
    private val fixtures = JSONObject(checkNotNull(javaClass.getResourceAsStream("/d1/daily-bonus-0.6.5.json"))
        .bufferedReader().use { it.readText() })

    @Test fun migratesEnglishHiddenBonus() = checkLegacyResult("en", "accepted")
    @Test fun migratesRussianHiddenBonus() = checkLegacyResult("ru", "accepted")
    @Test fun filtersEnglishHiddenInsult() = checkLegacyResult("en", "hiddenInsult")
    @Test fun filtersRussianHiddenInsult() = checkLegacyResult("ru", "hiddenInsult")
    @Test fun filtersEnglishShownInsult() = checkLegacyResult("en", "shownInsult")
    @Test fun filtersRussianShownInsult() = checkLegacyResult("ru", "shownInsult")
    @Test fun deduplicatesEnglishBonusAcrossLists() = checkLegacyResult("en", "accepted", duplicate = true)
    @Test fun deduplicatesRussianBonusAcrossLists() = checkLegacyResult("ru", "accepted", duplicate = true)
    @Test fun stillDropsUnfinishedEnglishDaily() = checkUnfinished("en")
    @Test fun stillDropsUnfinishedRussianDaily() = checkUnfinished("ru")
    @Test fun preservesNewEnglishRecordOnSecondStart() = checkNewRecord("en")
    @Test fun preservesNewRussianRecordOnSecondStart() = checkNewRecord("ru")

    private fun checkLegacyResult(language: String, kind: String, duplicate: Boolean = false) = runEmptyComposeUiTest {
        val fixture = fixtures.getJSONObject(language).getJSONObject(kind)
        val day = fixture.getInt("day")
        val accepted = fixtures.getJSONObject(language).getJSONObject("accepted").getString("word")
        val shown = fixture.getString("shown")
        val word = fixture.getString("word")
        val oldMarker = if (kind == "shownInsult") '+' else '-'
        verifyDictionary(language, shown, '+', Trace.Bonus)
        verifyDictionary(language, word, oldMarker, if (kind == "accepted") Trace.Bonus else Trace.None)
        if (kind == "hiddenInsult") verifyDictionary(language, accepted, '-', Trace.Bonus)
        val source = if (kind == "accepted") "crude" else "insult"
        assertTrue("$word is in $source-$language.txt", word.lowercase() in
            repo.resolve("tools/data/grid/$source-$language.txt").readLines())
        reset(language, day + 1)
        ProgressStore(prefs, language).saveDifficulty(weekdayTier(day))
        val prefix = prefix(language)
        val bonus = if (kind == "shownInsult") listOf(shown, word) else listOf(shown)
        val hidden = when {
            duplicate -> listOf(shown, word)
            kind == "shownInsult" -> emptyList()
            // The old result can refer to a different grid from the board shipped today.
            kind == "hiddenInsult" -> listOf(word, accepted)
            else -> listOf(word)
        }
        assertTrue(prefs.edit()
            .putString("${prefix}progress:daily:$day", legacyProgress(day, fixture.getJSONArray("revealed"), bonus, hidden))
            .putString("${prefix}result:daily:$day", "[12,1]")
            .putStringSet("${prefix}daily:completed", setOf(day.toString()))
            .putStringSet("${prefix}daily:clean", setOf(day.toString()))
            .putStringSet("${prefix}daily:played", setOf(day.toString())).commit())
        val expected = when (kind) {
            "accepted" -> listOf(shown, word)
            "hiddenInsult" -> listOf(shown, accepted)
            else -> listOf(shown)
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            openArchiveDay(day)
            expectResult(expected)
        }
    }

    private fun checkUnfinished(language: String) = runEmptyComposeUiTest {
        val day = 2
        val unfinished = fixtures.getJSONObject(language).getJSONObject("unfinished")
        val route = "daily:$day"
        val prefix = prefix(language)
        reset(language, day)
        assertTrue(prefs.edit()
            .putString("${prefix}active-board", route)
            .putString("${prefix}level:$route", unfinished.getJSONArray("level").toString())
            .putString("${prefix}progress:$route", legacyProgress(day, unfinished.getJSONArray("revealed"),
                listOf(unfinished.getString("bonus")), emptyList()))
            .putLong("${prefix}elapsed:$route", 7_000)
            .putStringSet("${prefix}daily:played", setOf(day.toString())).commit())
        val fresh = app.assets.readEngine(language).daily(Tier.MEDIUM, day)
        val store = ProgressStore(prefs, language)
        repeat(2) {
            ActivityScenario.launch(MainActivity::class.java).use {
                await("home-screen")
                waitUntil("Home pins the fresh Daily", 10_000) { store.level(route) == fresh }
                assertEquals("$language Home keeps the Daily puzzle", fresh, store.level(route))
                for (key in listOf("active-board", "progress:$route", "elapsed:$route", "result:$route")) {
                    assertFalse("$language unfinished $key survived cold start", prefs.contains(prefix + key))
                }
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            await("home-screen")
            tap("daily")
            await("wheel")
            val progress = ProgressStore(prefs, language).progress(route, fresh)
            assertEquals("$language reopened Daily bonus words", emptyList<String>(), progress.bonus)
            assertEquals("$language reopened Daily initial cells", fresh.reveal.toSet(), progress.revealed)
        }
    }

    private fun checkNewRecord(language: String) = runEmptyComposeUiTest {
        val fixture = fixtures.getJSONObject(language).getJSONObject("accepted")
        val day = fixture.getInt("day")
        val route = dailyKey(day, Tier.MEDIUM)
        val key = "${prefix(language)}progress:$route"
        val word = fixture.getString("shown")
        reset(language, day + 1)
        val store = ProgressStore(prefs, language)
        ActivityScenario.launch(MainActivity::class.java).use {
            await("home-screen")
            val level = app.assets.readEngine(language).daily(Tier.MEDIUM, day)
            val solved = GameProgress(level.words.flatMap(Placed::cells).toSet(), bonus = listOf(word))
            checkNotNull(store.finish(route, day, dailyDate(day), solved, 12_000))
        }
        val written = checkNotNull(prefs.getString(key, null))
        assertFalse("$language new record carries the hidden field", JSONObject(written).has("hidden"))
        ActivityScenario.launch(MainActivity::class.java).use {
            openArchiveDay(day)
            expectResult(listOf(word))
            assertEquals("$language second start changed the stored record", written, prefs.getString(key, null))
        }
    }

    private fun legacyProgress(day: Int, revealed: JSONArray, bonus: List<String>, hidden: List<String>): String =
        JSONObject().put("revealed", revealed).put("hinted", JSONArray()).put("bonus", JSONArray(bonus))
            .put("hidden", JSONArray(hidden)).put("date", dailyDate(day).toString())
            .put("dailyEligible", true).toString()

    private fun verifyDictionary(language: String, word: String, oldMarker: Char, expected: Trace) {
        // This release fixture is generated from the 040f378 dictionary, including Russian inflections.
        val old = repo.resolve("engine/src/test/resources/d1/0.6.5-$language-traces.tsv.gz")
        val entry = GZIPInputStream(old.inputStream()).bufferedReader().useLines { lines ->
            lines.firstOrNull { it.drop(1) == word.lowercase() }
        }
        assertEquals("$language 0.6.5 dictionary entry for $word", "$oldMarker${word.lowercase()}", entry)
        val engine = app.assets.readEngine(language)
        val dictionaryOnly = engine.daily(Tier.MEDIUM, 0).copy(wheel = word.lowercase(), words = emptyList())
        assertEquals("$language current dictionary verdict for $word", expected,
            engine.classify(dictionaryOnly, word, emptySet()))
    }

    private fun prefix(language: String) = if (language == "ru") "ru:" else ""

    private fun reset(language: String, today: Int) {
        assertTrue(prefs.edit().clear().putBoolean("yo", false).putString(LANGUAGE_KEY, language)
            .putBoolean("sound", false).putBoolean("haptics", false).commit())
        val noon = dailyDate(today).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertTrue(SystemClock.setCurrentTimeMillis(noon))
    }

    private fun ComposeUiTest.await(tag: String) = waitUntil("visible $tag", 10_000) {
        onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun ComposeUiTest.tap(tag: String) {
        await(tag)
        motionTag(tag).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.openArchiveDay(day: Int) {
        await("home-screen")
        tap("archive")
        tap("archive:${day + 1}")
        await("result")
        waitForIdle()
        motionTag("wheel").assertDoesNotExist()
    }

    private fun ComposeUiTest.expectResult(words: List<String>) {
        val expectedCount = "+${words.size}"
        val bonusCount = Regex("""\+\d+""")
        val tiles = onAllNodes(hasText("+", substring = true) and hasAnyAncestor(hasTestTag("result")),
            useUnmergedTree = true).fetchSemanticsNodes()
            .flatMap { it.config[SemanticsProperties.Text].map { text -> text.text } }.filter(bonusCount::matches)
        val listed = onAllNodes(hasTestTag("result-bonus-word"), useUnmergedTree = true)
            .fetchSemanticsNodes().map { it.config[SemanticsProperties.Text].single().text }
        tap("share")
        val chooser = checkNotNull(shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity)
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        @Suppress("DEPRECATION")
        val payload = checkNotNull(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
        assertEquals(Intent.ACTION_SEND, payload.action)
        val text = checkNotNull(payload.getStringExtra(Intent.EXTRA_TEXT))
        val sharedCount = bonusCount.find(text)?.value
        assertEquals("Daily result count tile, ordered list and share payload",
            Triple(listOf(expectedCount), words, expectedCount), Triple(tiles, listed, sharedCount))
    }
}
