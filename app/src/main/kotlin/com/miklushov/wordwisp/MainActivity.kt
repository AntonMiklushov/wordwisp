package com.miklushov.wordwisp

import android.content.SharedPreferences
import android.media.AudioManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.Saver
import com.miklushov.wordwisp.engine.Cell
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.ui.App
import com.miklushov.wordwisp.ui.GameSettings
import com.miklushov.wordwisp.ui.Loading
import java.time.LocalDate
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        volumeControlStream = AudioManager.STREAM_MUSIC
        val prefs = getSharedPreferences("wordwisp", MODE_PRIVATE)
        setContent {
            val loaded by produceState<Result<Engine>?>(null) {
                value = withContext(Dispatchers.IO) {
                    runCatching {
                        fun read(name: String) = assets.open(name).use { it.readBytes() }
                        Engine(read("lexicon.bin"), read("certified.bin"), read("dailies.bin"))
                    }
                }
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

    fun encode() = JSONObject()
        .put("revealed", revealed.packCells()).put("hinted", hinted.packCells())
        .put("bonus", JSONArray(bonus)).put("hidden", JSONArray(hidden))
        .toString()

    companion object {
        fun decode(text: String): GameProgress = JSONObject(text).let {
            GameProgress(it.getJSONArray("revealed").cells().toSet(), it.getJSONArray("hinted").cells().toSet(),
                it.getJSONArray("bonus").strings(), it.getJSONArray("hidden").strings())
        }
        val saver = Saver<GameProgress, String>(save = { it.encode() }, restore = { runCatching { decode(it) }.getOrNull() })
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

internal data class GameResult(val seconds: Long, val streak: Int)

internal class ProgressStore(private val prefs: SharedPreferences) {
    fun settings() = GameSettings(prefs.getBoolean("tapMode", false), prefs.getBoolean("sound", true),
        prefs.getBoolean("haptics", true), prefs.getString("theme", "system") ?: "system")

    fun saveSettings(settings: GameSettings) {
        prefs.edit().putBoolean("tapMode", settings.tapMode).putBoolean("sound", settings.sound)
            .putBoolean("haptics", settings.haptics).putString("theme", settings.theme).apply()
    }

    fun endlessIndex(tier: Tier) = prefs.getInt("index:${tier.name}", 0)

    fun advance(tier: Tier, index: Int, key: String) {
        prefs.edit().putInt("index:${tier.name}", index + 1).remove("level:$key")
            .remove("progress:$key").remove("elapsed:$key").remove("start:$key").remove("result:$key").apply()
    }

    fun level(key: String): Level? = runCatching {
        prefs.getString("level:$key", null)?.let { text ->
            val a = JSONArray(text)
            Level(Tier.valueOf(a.getString(0)), a.getString(1), a.getString(2), a.getJSONArray(3).placedWords(), a.getJSONArray(4).cells(), a.getJSONArray(5).items { getInt(it) }, a.getDouble(6), a.getInt(7), a.getInt(8))
        }
    }.getOrNull()

    fun start(key: String, level: Level, keepLevel: Boolean, daily: Int?) {
        val edit = prefs.edit()
        if (keepLevel && this.level(key) == null) edit.putString("level:$key", JSONArray(listOf(level.tier.name, level.wheel, level.root,
            level.words.packWords(),
            level.reveal.packCells(), JSONArray(level.autoFound), level.difficulty, level.step, level.ops)).toString())
        if (daily != null) edit.putDays("played", days("played") + daily)
        edit.apply()
    }

    private fun savedProgress(key: String) = runCatching {
        prefs.getString("progress:$key", null)?.let { GameProgress.decode(it) }
    }.getOrNull()

    fun progress(key: String, level: Level) = savedProgress(key) ?: GameProgress(level.reveal.toSet())

    fun saveProgress(key: String, progress: GameProgress) {
        prefs.edit().putString("progress:$key", progress.encode()).apply()
    }

    fun result(key: String): GameResult? = runCatching {
        prefs.getString("result:$key", null)?.let {
            val a = JSONArray(it)
            GameResult(a.getLong(0), a.getInt(1))
        }
    }.getOrNull()

    fun restoreArchive(index: Int) {
        val key = "daily:$index"
        val archive = "archive:$index"
        if (result(key) != null || savedProgress(key) != null) return
        val progress = savedProgress(archive)
        val result = result(archive)
        if (progress == null && result == null) return
        val edit = prefs.edit()
        if (progress != null) edit.putString("progress:$key", progress.encode())
        if (result != null) edit.putString("result:$key", JSONArray(listOf(result.seconds, result.streak)).toString())
        edit.remove("progress:$archive").remove("result:$archive").remove("start:$archive").apply()
    }

    fun elapsed(key: String) = runCatching { prefs.getLong("elapsed:$key", 0) }.getOrDefault(0)
    fun saveElapsed(key: String, millis: Long) {
        prefs.edit().putLong("elapsed:$key", millis).apply()
    }

    fun finish(key: String, daily: Int?, now: LocalDate, progress: GameProgress, millis: Long): GameResult {
        result(key)?.let { return it }
        val edit = prefs.edit()
        val completed = days("completed")
        if (daily != null && now == dailyDate(daily) && completed.add(daily)) {
            edit.putDays("completed", completed)
            if (progress.hinted.isEmpty()) edit.putDays("clean", days("clean") + daily)
        }
        val result = GameResult(millis / 1000, currentRun(completed, streakEnd(now, completed)))
        edit.putString("result:$key", JSONArray(listOf(result.seconds, result.streak)).toString())
            .remove("elapsed:$key").remove("start:$key").apply()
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
private fun JSONArray.cells() = items { getInt(it).let { point -> Cell(point / 16, point % 16) } }
private fun Collection<Cell>.packCells() = JSONArray(map { it.r * 16 + it.c })

internal fun JSONArray.placedWords() = items { i ->
    getJSONArray(i).let { Placed(it.getString(0), it.getInt(1), it.getInt(2), it.getInt(3)) }
}

internal fun List<Placed>.packWords() = JSONArray(map { JSONArray(listOf(it.word, it.r, it.c, it.dir)) })
