package com.miklushov.wordwisp

import android.content.SharedPreferences
import android.media.AudioManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import com.miklushov.wordwisp.engine.*
import com.miklushov.wordwisp.ui.*
import java.time.LocalDate
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        volumeControlStream = AudioManager.STREAM_MUSIC
        val prefs = getSharedPreferences("wordwisp", MODE_PRIVATE)
        setContent {
            val loaded by load(assets, Dispatchers.IO) {
                fun read(name: String) = assets.open(name).use { it.readBytes() }
                Engine(read("lexicon.bin"), read("certified.bin"), read("dailies.bin"))
            }
            val engine = loaded?.getOrNull()
            if (engine != null) App(engine, prefs, LocalDate::now)
            else Loading(if (loaded == null) "Loading" else "Puzzles unavailable")
        }
    }
}

internal data class GameProgress(
    val revealed: Set<Cell>, val hinted: Set<Cell> = emptySet(),
    val bonus: List<String> = emptyList(), val hidden: List<String> = emptyList(),
) {
    val bonusCount get() = bonus.size + hidden.size

    fun encode() = JSONObject().put("revealed", revealed.packCells()).put("hinted", hinted.packCells())
        .put("bonus", JSONArray(bonus)).put("hidden", JSONArray(hidden)).toString()

    companion object {
        fun decode(text: String) = with(JSONObject(text)) {
            GameProgress(getJSONArray("revealed").cells().toSet(), getJSONArray("hinted").cells().toSet(),
                getJSONArray("bonus").strings(), getJSONArray("hidden").strings())
        }
    }
}

internal val launchDate: LocalDate = LocalDate.of(2026, 11, 30)
private const val DAILY_COUNT = 3_650
internal fun LocalDate.archiveSize() = ChronoUnit.DAYS.between(launchDate, this).coerceIn(0, DAILY_COUNT.toLong()).toInt()
internal fun LocalDate.dailyIndex() = archiveSize().coerceAtMost(DAILY_COUNT - 1)
internal fun dailyDate(index: Int) = launchDate.plusDays(index.toLong())
internal fun weekday(index: Int) = dailyDate(index).dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)

internal data class DailyStats(
    val played: Int, val completed: Int, val current: Int, val longest: Int,
    val clean: Int, val longestClean: Int,
)

internal data class GameResult(val seconds: Long, val streak: Int) {
    fun encode() = JSONArray(listOf(seconds, streak)).toString()
}

internal class ProgressStore(private val prefs: SharedPreferences) {
    fun settings() = GameSettings(prefs.getBoolean("tapMode", false), prefs.getBoolean("sound", true),
        prefs.getBoolean("haptics", true), prefs.getString("theme", "system") ?: "system")

    fun saveSettings(settings: GameSettings) = prefs.edit().putBoolean("tapMode", settings.tapMode)
        .putBoolean("sound", settings.sound).putBoolean("haptics", settings.haptics)
        .putString("theme", settings.theme).apply()

    fun endlessIndex(tier: Tier) = prefs.getInt("index:${tier.name}", 0)

    fun advance(tier: Tier, index: Int, key: String) =
        prefs.edit().putInt("index:${tier.name}", index + 1)
            .remove("level:$key").remove("progress:$key").remove("elapsed:$key").remove("result:$key").apply()

    fun level(key: String) = prefs.read("level:$key") { JSONArray(it).level() }

    fun rememberLevel(key: String, level: Level) {
        if (level(key) == null) prefs.edit().putString("level:$key", level.encode()).apply()
    }

    fun markPlayed(day: Int) = prefs.edit().putDays("played", days("played") + day).apply()

    private fun savedProgress(key: String) = prefs.read("progress:$key", GameProgress::decode)

    fun progress(key: String, level: Level) = savedProgress(key) ?: GameProgress(level.reveal.toSet())

    fun saveProgress(key: String, progress: GameProgress) =
        prefs.edit().putString("progress:$key", progress.encode()).apply()

    fun result(key: String) = prefs.read("result:$key") { JSONArray(it).gameResult() }

    fun restoreArchive(index: Int) {
        val key = "daily:$index"
        val archive = "archive:$index"
        if (result(key) != null || savedProgress(key) != null) return
        val progress = savedProgress(archive)?.encode()
        val result = result(archive)?.encode()
        if (progress == null && result == null) return
        prefs.edit().apply {
            progress?.let { putString("progress:$key", it) }
            result?.let { putString("result:$key", it) }
        }.remove("progress:$archive").remove("result:$archive").apply()
    }

    fun elapsed(key: String) = runCatching { prefs.getLong("elapsed:$key", 0) }.getOrDefault(0)
    fun saveElapsed(key: String, millis: Long) = prefs.edit().putLong("elapsed:$key", millis).apply()

    fun finish(key: String, daily: Int?, now: LocalDate, progress: GameProgress, millis: Long): GameResult {
        result(key)?.let { return it }
        val edit = prefs.edit()
        val completed = days("completed")
        if (daily != null && now == dailyDate(daily) && completed.add(daily)) {
            edit.putDays("completed", completed)
            if (progress.hinted.isEmpty()) edit.putDays("clean", days("clean") + daily)
        }
        val result = GameResult(millis / 1000, currentRun(completed, streakEnd(now, completed)))
        edit.putString("result:$key", result.encode()).remove("elapsed:$key").apply()
        return result
    }

    fun stats(today: LocalDate): DailyStats {
        val completed = days("completed")
        val clean = days("clean")
        val end = streakEnd(today, completed)
        return DailyStats(days("played").size, completed.size, currentRun(completed, end), maxRun(completed),
            currentRun(clean, end), maxRun(clean))
    }

    fun solveTimes() = days("completed").mapNotNull { result("daily:$it")?.seconds }

    private fun streakEnd(now: LocalDate, completed: Set<Int>): Int {
        val day = now.archiveSize()
        if (now.isAfter(dailyDate(DAILY_COUNT))) return DAILY_COUNT
        return if (day in completed) day else day - 1
    }

    private fun days(name: String) = prefs.getStringSet("daily:$name", emptySet()).orEmpty()
        .mapNotNullTo(mutableSetOf()) { it.toIntOrNull() }

    private fun SharedPreferences.Editor.putDays(name: String, days: Set<Int>) =
        putStringSet("daily:$name", days.mapTo(mutableSetOf(), Int::toString))
}

private fun currentRun(days: Set<Int>, end: Int): Int {
    var count = 0
    while (end - count in days) count++
    return count
}

private fun maxRun(days: Set<Int>): Int {
    var start = -2
    var last = -2
    var longest = 0
    for (day in days.sorted()) {
        if (day != last + 1) start = day
        last = day
        longest = maxOf(longest, day - start + 1)
    }
    return longest
}

internal fun <T> JSONArray.items(read: JSONArray.(Int) -> T) = List(length()) { read(it) }
internal fun JSONArray.strings() = items { getString(it) }
internal fun JSONArray.ints() = items { getInt(it) }
internal fun Int.unpackCell(columns: Int) = Cell(this / columns, this % columns)
internal fun Cell.pack(columns: Int) = r * columns + c
private fun JSONArray.cells() = items { getInt(it).unpackCell(16) }
private fun Collection<Cell>.packCells() = JSONArray(map { it.pack(16) })
internal fun <T> SharedPreferences.read(key: String, decode: (String) -> T): T? =
    runCatching { getString(key, null)?.let(decode) }.getOrNull()

internal fun JSONArray.placedWords() = items {
    with(getJSONArray(it)) { Placed(getString(0), getInt(1), getInt(2), getInt(3)) }
}

internal fun List<Placed>.packWords() = JSONArray(map { JSONArray(listOf(it.word, it.r, it.c, it.dir)) })
private fun JSONArray.level() = Level(Tier.valueOf(getString(0)), getString(1), getString(2), getJSONArray(3).placedWords(),
    getJSONArray(4).cells(), getJSONArray(5).ints(), getDouble(6), getInt(7), getInt(8))
private fun Level.encode() = JSONArray(listOf(tier.name, wheel, root, words.packWords(), reveal.packCells(),
    JSONArray(autoFound), difficulty, step, ops)).toString()
private fun JSONArray.gameResult() = GameResult(getLong(0), getInt(1))
