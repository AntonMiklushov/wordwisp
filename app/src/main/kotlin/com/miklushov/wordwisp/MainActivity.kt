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
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    val inputDate: LocalDate? = null,
) {
    val bonusCount get() = bonus.size + hidden.size

    fun encode() = JSONObject().put("revealed", revealed.packCells()).put("hinted", hinted.packCells())
        .put("bonus", JSONArray(bonus)).put("hidden", JSONArray(hidden)).put("date", inputDate?.toString()).toString()

    companion object {
        fun decode(text: String) = with(JSONObject(text)) {
            GameProgress(getJSONArray("revealed").cells().toSet(), getJSONArray("hinted").cells().toSet(),
                getJSONArray("bonus").strings(), getJSONArray("hidden").strings(),
                optString("date").takeIf(String::isNotEmpty)?.let(LocalDate::parse))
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
    fun encode() = json(seconds, streak).toString()
}

internal data class Stamp(val wall: Long, val mono: Long, val boot: Int = -1) {
    fun continues(previous: Stamp) = mono >= previous.mono && (boot < 0 || previous.boot < 0 || boot == previous.boot)
}

internal data class BloomSave(
    val run: BloomRun, val stamp: Stamp, val retired: Set<String> = emptySet(), val personalBest: Boolean = false,
) {
    fun time(now: Stamp): Long {
        val elapsed = if (now.continues(stamp)) now.mono - stamp.mono
            else (now.wall - stamp.wall).coerceAtLeast(0)
        return if (run.at > Long.MAX_VALUE - elapsed) Long.MAX_VALUE else run.at + elapsed
    }

    fun update(next: BloomRun, now: Stamp): BloomSave {
        if (next == run && (run.ended != null || (now.continues(stamp) && now.boot == stamp.boot))) return this
        val previous = run.stage.used
        return copy(run = next, stamp = now, retired = if (next.stage.used.size < previous.size) retired + previous else retired)
    }
}

internal data class BloomScore(val score: Int, val date: String)
private val bloomWrites = Mutex()

internal class ProgressStore(private val prefs: SharedPreferences) {
    fun settings() = GameSettings(prefs.getBoolean("tapMode", false), prefs.getBoolean("sound", true),
        prefs.getBoolean("haptics", true), prefs.getString("theme", "system") ?: "system")

    fun saveSettings(settings: GameSettings) = prefs.edit().putBoolean("tapMode", settings.tapMode)
        .putBoolean("sound", settings.sound).putBoolean("haptics", settings.haptics)
        .putString("theme", settings.theme).apply()

    fun endlessIndex(tier: Tier) = prefs.getInt("index:${tier.name}", 0)

    fun advance(tier: Tier, index: Int, key: String) = prefs.edit().putInt("index:${tier.name}", index + 1)
        .remove("level:$key").remove("progress:$key").remove("elapsed:$key").remove("result:$key").apply()

    fun level(key: String) = array("level:$key", JSONArray::level)
    fun activeRoute() = read("active-board") { it }
    fun closeBoard() = prefs.edit().remove("active-board").apply()

    fun rememberLevel(key: String, level: Level, route: String? = null) {
        prefs.edit().apply {
            if (level(key) == null) putString("level:$key", level.encode())
            if (route != null && !prefs.contains("progress:$key") && !prefs.contains("result:$key"))
                putString("active-board", route)
        }.apply()
    }

    private fun savedProgress(key: String) = read("progress:$key", GameProgress::decode)
    fun progress(key: String, level: Level) = savedProgress(key) ?: GameProgress(level.reveal.toSet())
    fun saveProgress(key: String, progress: GameProgress, route: String) =
        prefs.edit().putString("progress:$key", progress.encode()).putString("active-board", route).apply()

    fun markPlayed(day: Int) = prefs.edit().putDays("played", days("played") + day).apply()
    fun result(key: String) = array("result:$key") { GameResult(getLong(0), getInt(1)) }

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

    fun finish(key: String, day: Int?, now: LocalDate, progress: GameProgress, millis: Long): GameResult {
        result(key)?.let { return it }
        val edit = prefs.edit()
        val completed = days("completed")
        if (day != null && now == dailyDate(day) && completed.add(day)) {
            edit.putDays("completed", completed)
            if (progress.hinted.isEmpty()) edit.putDays("clean", days("clean") + day)
        }
        val result = GameResult(millis / 1000, currentRun(completed, streakEnd(now, completed)))
        edit.putString("result:$key", result.encode()).remove("elapsed:$key").apply()
        return result
    }

    fun streak(today: LocalDate) = days("completed").let { currentRun(it, streakEnd(today, it)) }

    fun history(today: LocalDate): Pair<DailyStats, List<Long>> {
        val played = days("played")
        val completed = days("completed")
        val clean = days("clean")
        val saved = mutableMapOf<Int, String>()
        for (key in prefs.all.keys) {
            val (record, kind, index) = calendarRecord.matchEntire(key)?.destructured ?: continue
            val day = index.toIntOrNull() ?: continue
            played.add(day)
            if (record == "result" && (kind == "daily" || day !in saved)) saved[day] = "$kind:$day"
        }
        val results = saved.mapNotNull { (day, key) -> result(key)?.let { day to it.seconds } }.toMap()
        val end = streakEnd(today, completed)
        return DailyStats((played + completed).size, (completed + results.keys).size, currentRun(completed, end),
            maxRun(completed), currentRun(clean, end), maxRun(clean)) to results.values.toList()
    }

    suspend fun bloom() = bloomWrites.withLock {
        array("bloom-confirmed", JSONArray::bloomSave) ?: array("bloom-run", JSONArray::bloomSave)
    }
    fun clearBloom() = prefs.edit().remove("bloom-run").remove("bloom-confirmed").apply()
    fun bloomScores() = array("bloom-top") {
        items { with(getJSONArray(it)) { BloomScore(getInt(0), getString(1)) } }
    }.orEmpty()

    suspend fun saveBloom(state: BloomSave, record: Boolean, confirmed: ((BloomSave) -> Unit)?): BloomSave? =
        bloomWrites.withLock {
            withContext(NonCancellable) {
                val (save, payload, top) = withContext(Dispatchers.IO) {
                    val top = if (record) bloomScores() else emptyList()
                    val save = state.copy(personalBest = state.personalBest ||
                        (record && state.run.score > (top.firstOrNull()?.score ?: 0)))
                    Triple(save, save.pack().toString(), top)
                }
                // Keep the confirmed word recoverable until the run snapshot replaces it.
                if (confirmed != null) {
                    if (!withContext(Dispatchers.IO) { prefs.edit().putString("bloom-confirmed", payload).commit() })
                        return@withContext null
                    confirmed(save)
                }
                withContext(Dispatchers.IO) {
                    val edit = prefs.edit().putString("bloom-run", payload).remove("bloom-confirmed")
                    if (record) {
                        val date = Instant.ofEpochMilli(checkNotNull(save.run.ended)).atZone(ZoneId.systemDefault()).toLocalDate()
                        val scores = (top + BloomScore(save.run.score, date.toString())).sortedByDescending { it.score }.take(10)
                        edit.putString("bloom-top", JSONArray(scores.map { json(it.score, it.date) }).toString())
                    }
                    edit.apply()
                }
                save
            }
        }

    private fun <T> read(key: String, decode: (String) -> T) =
        runCatching { prefs.getString(key, null)?.let(decode) }.getOrNull()

    private fun <T> array(key: String, decode: JSONArray.() -> T) = read(key) { JSONArray(it).decode() }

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

private val calendarRecord = Regex("""(result|progress):(daily|archive):(\d+)""")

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

private fun <T> JSONArray.items(read: JSONArray.(Int) -> T) = List(length()) { read(it) }
private fun JSONArray.strings() = items { getString(it) }
private fun JSONArray.ints() = items { getInt(it) }
internal fun Int.unpackCell(columns: Int) = Cell(this / columns, this % columns)
internal fun Cell.pack(columns: Int) = r * columns + c
private fun JSONArray.cells() = items { getInt(it).unpackCell(16) }
private fun Collection<Cell>.packCells() = JSONArray(map { it.pack(16) })

private fun JSONArray.placedWords() = items { getJSONArray(it).placed() }
private fun JSONArray.placed() = Placed(getString(0), getInt(1), getInt(2), getInt(3))
private fun List<Placed>.packWords() = JSONArray(map { json(it.word, it.r, it.c, it.dir) })
private fun json(vararg values: Any?) = JSONArray(values.asList())
private fun JSONArray.level() = Level(Tier.valueOf(getString(0)), getString(1), getString(2), getJSONArray(3).placedWords(),
    getJSONArray(4).cells(), getJSONArray(5).ints(), getDouble(6), getInt(7), getInt(8))
private fun Level.encode() = json(tier.name, wheel, root, words.packWords(), reveal.packCells(),
    JSONArray(autoFound), difficulty, step, ops).toString()

private fun BloomSave.pack() = with(run) {
    json(seed, stage.pack(), startedAt, hp, flow, at, score, JSONArray(found), JSONArray(solved),
        words, longest, bestFlow, ended ?: JSONObject.NULL, stamp.wall, stamp.mono, JSONArray(retired), stamp.boot, personalBest)
}

private fun JSONArray.bloomSave(): BloomSave {
    val run = BloomRun(getLong(0), getJSONArray(1).bloomStage(), getLong(2), getDouble(3), getDouble(4),
        getLong(5), getInt(6), getJSONArray(7).strings().toSet(), getJSONArray(8).ints().toSet(),
        getInt(9), getString(10), getDouble(11), if (isNull(12)) null else getLong(12))
    val stage = run.stage
    require(stage.stage > 0 && BloomRules.drainPerSecond(stage.stage).isFinite() && stage.wheel.isWord(4))
    require(stage.words.size in 1..80 && stage.words.all {
        it.word.isWord(3) && it.dir in 0..1 && it.r in -100_000..100_000 && it.c in -100_000..100_000
    })
    val cells = stage.words.flatMap(Placed::cells)
    fun span(axis: (Cell) -> Int) = cells.maxOf(axis) - cells.minOf(axis)
    require(span(Cell::r) < 8 && span(Cell::c) < 10)
    require(run.solved.all { it in stage.words.indices } && run.at >= run.startedAt &&
        run.hp in 0.0..1.0 && run.flow in 0.0..1.0 && run.bestFlow in 0.0..1.0)
    require(run.score >= 0 && run.words == run.found.size && run.found.all { it.isWord(3) })
    require(run.longest in run.found || (run.longest.isEmpty() && run.found.isEmpty()))
    require(run.ended?.let { it == run.at && run.hp == 0.0 } ?: (run.hp > 0.0))
    val stamp = if (length() == 13) Stamp(run.at, Long.MAX_VALUE) else Stamp(getLong(13), getLong(14), optInt(16, -1))
    require(stamp.mono >= 0)
    return BloomSave(run, stamp, if (length() > 15) getJSONArray(15).strings().toSet() else emptySet(), optBoolean(17))
}

private fun String.isWord(min: Int) = length in min..8 && all { it in 'a'..'z' }

private fun BloomStage.pack() = json(stage, kind.name, wheel, words.packWords(), JSONArray(added),
    JSONArray(dissolved), JSONArray(tabu), JSONArray(used), ops, tried)

private fun JSONArray.bloomStage() = BloomStage(getInt(0), BloomKind.valueOf(getString(1)), getString(2),
    getJSONArray(3).placedWords(), getJSONArray(4).strings(), getJSONArray(5).strings(),
    getJSONArray(6).strings(), getJSONArray(7).strings(), getInt(8), getInt(9))
