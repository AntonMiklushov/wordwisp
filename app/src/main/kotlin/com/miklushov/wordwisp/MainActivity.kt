package com.miklushov.wordwisp

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.SharedPreferences
import android.content.res.AssetManager
import android.icu.util.Calendar
import android.media.AudioManager
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import com.miklushov.wordwisp.engine.*
import com.miklushov.wordwisp.ui.*
import java.security.SecureRandom
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.WeakHashMap
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(GENERATOR_KEY, GEN_VERSION)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val prefs = getSharedPreferences(PROGRESS_PREFS, MODE_PRIVATE)
        // State saved by another generator may point at a dropped board: start cold instead.
        val state = savedInstanceState?.takeIf { it.getInt(GENERATOR_KEY) == GEN_VERSION }
        super.onCreate(state)
        enableEdgeToEdge()
        lockPortrait(prefs.getBoolean(LOCK_KEY, false))
        volumeControlStream = AudioManager.STREAM_MUSIC
        val app = applicationContext
        val bloomPrefs = bloomPreferences(prefs)
        val language = prefs.gameLanguage(bloomPrefs)
        language?.let { EngineAssets.load(app, it) }
        // An inferred language is kept, so the next start does not infer it again.
        if (language != null && prefs.getString(LANGUAGE_KEY, null) != language) prefs.edit().putString(LANGUAGE_KEY, language).apply()
        if (state == null) {
            ProgressStore.closeSession(prefs, bloomPrefs, language) {
                Stamp(wallTimeMillis(), SystemClock.elapsedRealtime(), app.bootCount())
            }
        }
        val session = bloomPrefs.getLong(SESSION_GENERATION, 0)
        setContent {
            App(prefs, today = {
                Instant.ofEpochMilli(wallTimeMillis()).atZone(ZoneId.systemDefault()).toLocalDate()
            }, session = session) { language ->
                key(language) {
                    val loaded by produceState<Result<Engine>?>(null, language) {
                        value = EngineAssets.load(app, language).await()
                    }
                    loaded
                }
            }
        }
    }
}

internal fun Activity.lockPortrait(on: Boolean) {
    requestedOrientation = if (on) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
}

internal fun wallTimeMillis() = Calendar.getInstance().timeInMillis

internal object EngineAssets {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val applications = WeakHashMap<Context, MutableMap<String, Deferred<Result<Engine>>>>()

    @Synchronized
    fun load(context: Context, dictionary: String): Deferred<Result<Engine>> {
        val app = context.applicationContext
        return applications.getOrPut(app) { mutableMapOf() }
            .getOrPut(dictionary) { scope.async { runCatching { app.assets.readEngine(dictionary) } } }
    }
}

/** A dictionary is "en", "ru" or "ru-yo": Russian with ё as a letter of its own. */
internal fun AssetManager.readEngine(dictionary: String): Engine {
    val yo = dictionary == "ru-yo"
    val language = if (yo) "ru" else dictionary
    // Open the language's files directly: never fall back to another language.
    val directory = if (language == "en") "" else "$language/"
    fun read(name: String) = open("$directory$name.bin").use { it.readBytes() }
    return Engine(read("lexicon"), read(if (yo) "yo-certified" else "certified"), if (yo) read("yo") else null)
        .also { check(it.language == language && it.yo == yo) }
}

internal const val LANGUAGE_KEY = "game-language"
private const val DIFFICULTY_KEY = "difficulty"
internal const val PROGRESS_PREFS = "wordwisp"
internal const val ENDLESS_SALT_KEY = "endless-salt"
private const val CHAOS_KEY = "chaos"
internal const val LOCK_KEY = "lock-portrait"
private const val YO_KEY = "yo"
private const val SESSION_GENERATION = "session-generation"
private const val GENERATOR_KEY = "generator"

internal fun Context.bloomPreferences(prefs: SharedPreferences): SharedPreferences =
    if (prefs === getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)) {
        getSharedPreferences("wordwisp-bloom", Context.MODE_PRIVATE)
    } else prefs

internal fun SharedPreferences.gameLanguage(bloomPrefs: SharedPreferences = this): String? =
    getString(LANGUAGE_KEY, null)?.takeIf { it == "en" || it == "ru" } ?: legacyLanguage(all.keys + bloomPrefs.all.keys)

/** Progress saved before the language was stored, in either file: English keys are bare, Russian ones start with "ru:". */
private fun legacyLanguage(keys: Set<String>) =
    "en".takeIf { keys.any(legacyProgress::containsMatchIn) }
        ?: "ru".takeIf { keys.any { it.startsWith("ru:") && legacyProgress.containsMatchIn(it.removePrefix("ru:")) } }

private val legacyProgress = Regex("^(active-board$|index:|daily:|level:|progress:|elapsed:|result:|bloom-|custom-editor:)")

/** Null when the platform does not report a boot count. */
internal fun Context.bootCount(): Int? =
    runCatching { Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT) }.getOrNull()?.takeIf { it >= 0 }

internal data class GameProgress(
    val revealed: Set<Cell>, val hinted: Set<Cell> = emptySet(),
    val bonus: List<String> = emptyList(),
    val inputDate: LocalDate? = null, val dailyEligible: Boolean = false,
) {
    fun encode() = JSONObject().put("revealed", revealed.packCells()).put("hinted", hinted.packCells())
        .put("bonus", JSONArray(bonus)).put("date", inputDate?.toString())
        .put("dailyEligible", dailyEligible).toString()

    companion object {
        fun decode(text: String) = with(JSONObject(text)) {
            GameProgress(getJSONArray("revealed").cells().toSet(), getJSONArray("hinted").cells().toSet(),
                // 0.6.5 kept the bonus words it did not show in a second list.
                (getJSONArray("bonus").strings() + optJSONArray("hidden")?.strings().orEmpty()).distinct(),
                optString("date").takeIf(String::isNotEmpty)?.let(LocalDate::parse), getBoolean("dailyEligible"))
        }
    }
}

private val keepsHint = Regex("progress:(daily|replay):.+")

// Only the chosen Daily letter survives a restart. The player cannot buy another
// choice by resetting the board, closing the process or reopening it in the archive.
private fun SharedPreferences.Editor.resetDraft(name: String, previous: Any?) {
    val saved = if (keepsHint.matches(name.removePrefix("ru:")) && previous is String)
        runCatching { GameProgress.decode(previous) }.getOrNull() else null
    if (saved == null || saved.hinted.isEmpty()) remove(name)
    else putString(name, GameProgress(saved.hinted, saved.hinted).encode())
}

internal val launchDate: LocalDate = LocalDate.of(2026, 11, 30)
internal fun LocalDate.dailyIndex() = ChronoUnit.DAYS.between(launchDate, this).coerceAtLeast(0).toInt()
internal fun dailyDate(index: Int) = launchDate.plusDays(index.toLong())

// 0.6.5 had one Daily a day, its tier set by the weekday.
private val weekdayTiers = listOf(Tier.EASY, Tier.EASY, Tier.MEDIUM, Tier.MEDIUM, Tier.HARD, Tier.HARD, Tier.EXPERT)
internal fun weekdayTier(day: Int) = weekdayTiers[day % 7]
/** The key suffix of one Daily. The weekday's tier keeps the bare day, so 0.6.5 saves need no migration. */
internal fun dailyId(day: Int, tier: Tier) = if (tier == weekdayTier(day)) "$day" else "$day:${tier.name}"

private val boardRoute = Tier.entries.joinToString("|", "(", ")") { it.name }.let { tier ->
    Regex("home|tutorial|bloom|custom|archive|stats|settings|about|notices|(daily|preview|replay|archive):\\d{1,9}(:$tier)?|endless:$tier:\\d{1,9}|custom:.+")
}

internal data class DailyStats(val played: Int, val completed: Int)

internal data class GameResult(val seconds: Long) {
    fun encode() = json(seconds).toString()
}

internal data class Stamp(val wall: Long, val mono: Long, val boot: Int?) {
    fun continues(previous: Stamp) = boot != null && boot == previous.boot && mono >= previous.mono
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
        if (next == run && (run.ended != null || now.continues(stamp))) return this
        val previous = run.stage.used
        return copy(run = next, stamp = now, retired = if (next.stage.used.size < previous.size) retired + previous else retired)
    }
}

internal data class BloomScore(val score: Int, val date: String)

private fun BloomRun.scoreEntry() = BloomScore(score,
    Instant.ofEpochMilli(checkNotNull(ended)).atZone(ZoneId.systemDefault()).toLocalDate().toString())

/** Medium keeps the 0.6.5 key, so its scores need no migration; the other tiers add a suffix, which "bloom-" still marks as progress. */
private fun topKey(tier: Tier) = if (tier == Tier.MEDIUM) "bloom-top" else "bloom-top:${tier.name.lowercase()}"
private val bloomFields = listOf("bloom-run", "bloom-confirmed") + Tier.entries.map(::topKey)
private val bloomKeys = listOf("", "ru:").flatMap { prefix -> bloomFields.map { prefix + it } }
private val bloomWrites = Mutex()
// One generation in flight per board and language, also across Activity instances; other boards never wait.
private class BoardLoad { val lock = Mutex(); var users = 0 }
private val boardLoads = HashMap<String, BoardLoad>()

/** An entry lives while someone holds or awaits its lock. */
private suspend fun <T> boardLoad(name: String, block: suspend () -> T): T {
    val load = synchronized(boardLoads) { boardLoads.getOrPut(name, ::BoardLoad).also { it.users++ } }
    try {
        return load.lock.withLock { block() }
    } finally {
        synchronized(boardLoads) { if (--load.users == 0) boardLoads.remove(name) }
    }
}
private val bloomCheckpoints = CoroutineScope(SupervisorJob() + Dispatchers.IO)

internal class ProgressStore(
    private val prefs: SharedPreferences, private val language: String = "en", private val bloomPrefs: SharedPreferences = prefs,
    private val session: Long? = null,
) {
    val isRussian = language == "ru"
    private val prefix = if (language == "en") "" else "$language:"
    private fun prefKey(name: String) = prefix + name

    companion object {
        @JvmField @Volatile internal var endlessSaltForTests: (() -> Long)? = null

        fun closeSession(
            prefs: SharedPreferences, bloomPrefs: SharedPreferences, language: String?, clock: () -> Stamp,
        ): Unit = synchronized(prefs) {
            val board = prefs.all
            val edit = prefs.edit()
            edit.putInt(GENERATOR_KEY, GEN_VERSION)
            if (language != null && board[LANGUAGE_KEY] != language) edit.putString(LANGUAGE_KEY, language)
            // Boards saved by another generator version go; results and counters stay.
            fun stale(name: String, level: JSONArray.() -> JSONArray) = runCatching {
                !JSONArray(board[name] as String).level().keptFor(name.removePrefix("ru:").removePrefix("level:"))
            }.getOrDefault(false)
            val old = mutableSetOf<String>()
            for (name in board.keys) {
                val code = if (name.startsWith("ru:")) "ru:" else ""
                val key = name.removePrefix(code)
                if (key == "custom-editor:fill" && stale(name) { getJSONArray(0) }) old += name
                if (!key.startsWith("level:") || !stale(name) { this }) continue
                val route = key.removePrefix("level:")
                old += listOf(name, "${code}progress:$route", "${code}elapsed:$route")
                if (route.startsWith("daily:")) continue
                old += "${code}result:$route"
                // A solved Endless level that Next had not left yet is counted as passed.
                for (tier in Tier.entries) {
                    val counter = "${code}index:${tier.name}"
                    val index = prefs.getInt(counter, 0)
                    if (route == "endless:${tier.name}:$index" && "${code}result:$route" in board) {
                        edit.putInt(counter, index + 1)
                        old += counter
                    }
                }
            }
            old.filterNot { "index:" in it }.forEach(edit::remove)
            val unfinished = board.keys.filter { name ->
                val key = name.removePrefix("ru:")
                val prefix = name.removeSuffix(key)
                key == "active-board" || key.startsWith("elapsed:") ||
                    (key.startsWith("progress:") && prefix + "result:" + key.removePrefix("progress:") !in board)
            }
            unfinished.forEach { edit.resetDraft(it, if (it in old) null else board[it]) }
            // A board played before the marker existed gets it from the play fields, before they are reset.
            val shown = listOf("en", "ru").flatMap { code ->
                val store = ProgressStore(prefs, code)
                Tier.entries.mapNotNull { tier ->
                    val route = "endless:${tier.name}:${prefs.getInt(store.prefKey("index:${tier.name}"), 0)}"
                    val row = store.prefKey("level:$route")
                    store.shownKey(route).takeIf { row in board && row !in old && store.hasStarted(store.prefix, route) }
                        ?.also { edit.putString(it, route) }
                }
            }

            val separate = bloomPrefs !== prefs
            val bloom = if (separate) bloomPrefs.all else board
            val bloomEdit = if (separate) bloomPrefs.edit() else edit
            bloomEdit.putLong(SESSION_GENERATION, bloomPrefs.getLong(SESSION_GENERATION, 0) + 1)
            val legacy = if (separate) bloomKeys.filter(board::containsKey) else emptyList()
            if (legacy.isNotEmpty()) {
                // Commit the destination first so an interrupted migration cannot restore a consumed run.
                bloomEdit.putBoolean("migrated", true)
                legacy.forEach(edit::remove)
                if (bloom["migrated"] != true) for (key in legacy) {
                    if ("bloom-top" in key && key !in bloom) bloomEdit.putString(key, board[key] as? String)
                }
            }
            val now by lazy(clock)
            for (code in listOf("en", "ru")) {
                ProgressStore(prefs, code, bloomPrefs).closeBloom(bloomEdit, { now }) { key ->
                    val value = if (key in bloom || bloom["migrated"] == true) bloom[key] else board[key]
                    value as? String
                }
            }
            val bloomChanges = bloomKeys + listOf(SESSION_GENERATION, "migrated")
            if (separate && !bloomEdit.commitOrRestore(bloomPrefs, bloom, bloomChanges)) return@synchronized
            val boardChanges = unfinished + old + shown + LANGUAGE_KEY + GENERATOR_KEY + if (separate) legacy else bloomChanges
            edit.commitOrRestore(prefs, board, boardChanges)
        }
    }

    private inline fun <T> inSession(write: () -> T): T? = synchronized(prefs) {
        if (session == null || session == bloomPrefs.getLong(SESSION_GENERATION, 0)) write() else null
    }

    private fun endlessSalt(): Long = synchronized(prefs) {
        val saved = prefs.getLong(ENDLESS_SALT_KEY, 0L)
        if (saved != 0L) return@synchronized saved
        val entropy = endlessSaltForTests ?: SecureRandom()::nextLong
        var salt: Long
        do { salt = entropy() } while (salt == 0L)
        val drafts = mutableMapOf<String, String>()
        for ((name, value) in prefs.all) {
            val localName = name.removePrefix("ru:")
            if (value !is String || !localName.startsWith("level:endless:")) continue
            val languagePrefix = name.removeSuffix(localName)
            if (!hasStarted(languagePrefix, localName.removePrefix("level:"))) drafts[name] = value
        }
        val edit = prefs.edit().putLong(ENDLESS_SALT_KEY, salt)
        drafts.keys.forEach(edit::remove)
        if (!edit.commit()) {
            // A failed commit still changes in-memory preferences.
            prefs.edit().remove(ENDLESS_SALT_KEY).apply {
                drafts.forEach { (name, value) -> putString(name, value) }
            }.apply()
            error("Could not save the Endless install salt")
        }
        salt
    }

    private val bloomFile by lazy {
        if (bloomPrefs !== prefs) {
            val legacy = bloomKeys.filter(prefs::contains)
            if (legacy.isNotEmpty()) {
                val migrated = bloomPrefs.getBoolean("migrated", false)
                val added = if (migrated) emptyList() else legacy.filterNot(bloomPrefs::contains)
                val copy = bloomPrefs.edit().putBoolean("migrated", true)
                for (key in added) copy.putString(key, prefs.getString(key, null))
                if (!copy.commit()) {
                    // A failed commit still changes in-memory preferences.
                    if (!migrated) bloomPrefs.edit().remove("migrated").apply { added.forEach(::remove) }.apply()
                    return@lazy prefs
                }
                prefs.edit().apply { legacy.forEach(::remove) }.apply()
            }
        }
        bloomPrefs
    }

    fun settings() = GameSettings(prefs.getBoolean("tapMode", false), prefs.getBoolean("sound", true),
        prefs.getBoolean("haptics", true), prefs.getString("theme", "system") ?: "system", chaos(),
        prefs.getBoolean(LOCK_KEY, false), prefs.getInt("volume", USUAL_VOLUME).coerceIn(VOLUMES))

    /** Chaotic mode: the chaos words may appear on Endless, Custom and Bloom boards. */
    fun chaos() = BuildConfig.CHAOS && prefs.getBoolean(CHAOS_KEY, false)

    /** Whether ё is a letter of its own: null until a Russian player answers; English never asks. */
    fun yo(): Boolean? = if (!isRussian) false else if (prefs.contains(YO_KEY)) prefs.getBoolean(YO_KEY, false) else null
    private fun yoOn() = yo() == true
    // One value for the device, like the other settings.
    fun saveYo(on: Boolean) = prefs.edit().putBoolean(YO_KEY, on).apply()
    /** The dictionary of a board made now. */
    fun newDictionary() = if (yoOn()) "ru-yo" else language
    /** The dictionary of a board already made. */
    fun dictionaryOf(key: String, level: Level) = if (savedYo(key) == true) "ru-yo" else level.language

    fun difficulty() = Tier.entries.firstOrNull { it.name == prefs.getString(DIFFICULTY_KEY, null) } ?: Tier.MEDIUM

    // One value for the device: both languages share it.
    fun saveDifficulty(tier: Tier) = prefs.edit().putString(DIFFICULTY_KEY, tier.name).apply()

    fun saveSettings(settings: GameSettings) = prefs.edit().putBoolean("tapMode", settings.tapMode)
        .putBoolean("sound", settings.sound).putInt("volume", settings.volume).putBoolean("haptics", settings.haptics)
        .putString("theme", settings.theme).putBoolean(LOCK_KEY, settings.lockPortrait)
        // A build without chaos keeps the stored switch for one that has it.
        .apply { if (BuildConfig.CHAOS) putBoolean(CHAOS_KEY, settings.chaos) }.apply()

    fun editorShape() = array("custom-editor:shape") { cells().toSet() }
    fun saveEditorShape(shape: Set<Cell>) = prefs.edit()
        .putString(prefKey("custom-editor:shape"), shape.packCells().toString())
        .remove(prefKey("custom-editor:fill")).apply()

    fun editorCode() = read("custom-editor:code") { it }.orEmpty()
    fun saveEditorCode(code: String) = prefs.edit().putString(prefKey("custom-editor:code"), code).apply()
    fun editorFill() = array("custom-editor:fill") {
        getJSONArray(0).takeIf { it.currentVersion() && allowedChaos(chaoticCode(getString(1))) }
            ?.let { it.level() to getString(1) }
    }
    fun saveEditorFill(fill: Pair<Level, String>?) = prefs.edit().apply {
        if (fill == null) remove(prefKey("custom-editor:fill"))
        else putString(prefKey("custom-editor:fill"), json(JSONArray(fill.first.encode()), fill.second).toString())
    }.apply()

    fun endlessIndex(tier: Tier): Int {
        val index = prefs.getInt(prefKey("index:${tier.name}"), 0)
        val key = "endless:${tier.name}:$index"
        // A solved board of another generator that Next had not left is passed.
        return if (otherVersion(key) && prefs.contains(prefKey("result:$key"))) index + 1 else index
    }

    fun advance(tier: Tier, index: Int, key: String) = inSession {
        prefs.edit().putInt(prefKey("index:${tier.name}"), index + 1)
            .remove(prefKey("level:$key")).remove(prefKey("progress:$key"))
            .remove(prefKey("elapsed:$key")).remove(prefKey("result:$key"))
            .apply {
                // Next may be pressed before background prefetch has migrated the old draft.
                val next = "endless:${tier.name}:${index + 1}"
                if (prefs.getLong(ENDLESS_SALT_KEY, 0L) == 0L && !hasStarted(prefix, next)) remove(prefKey("level:$next"))
            }.apply()
    }

    private fun String.matchesAlphabet(): Boolean {
        val alphabet = if (isRussian) 'а'..'я' else 'a'..'z'
        return all { it.lowercaseChar().let { c -> c in alphabet || (isRussian && c == 'ё') } }
    }

    // A failed first start can leave boards of another generator: they count as absent.
    private fun otherVersion(key: String) = array("level:$key") { !keptFor(key) } == true

    // Daily results and their letters are kept whatever board is left beside them.
    private fun dropped(key: String) =
        otherVersion(key) && !(key.startsWith("daily:") && prefs.contains(prefKey("result:$key")))

    // Custom share codes can intentionally open a board in another language.
    private fun Level.belongs(key: String) =
        !otherVersion(key) && allowedChaos(savedChaotic(key) == true) &&
            (key.startsWith("custom:") || wheel.matchesAlphabet())
    private fun savedLevel(key: String) = array("level:$key", JSONArray::level)
    private fun hasStarted(languagePrefix: String, key: String): Boolean =
        prefs.contains("${languagePrefix}progress:$key") || prefs.contains("${languagePrefix}elapsed:$key") ||
            prefs.contains("${languagePrefix}result:$key")

    private fun savedFlag(key: String, field: Int) = read("level:$key") { JSONArray(it).optBoolean(field) }
    private fun savedChaotic(key: String) = savedFlag(key, CHAOTIC_FIELD)
    fun savedYo(key: String) = savedFlag(key, YO_FIELD)
    // The last board shown of a tier: unlike progress and time, it outlives a cold start.
    private fun shownKey(key: String) = prefKey("shown:" + key.substringBeforeLast(':'))
    // An Endless draft never shown nor played, made under the other switch, is made again by endless().
    internal fun stale(key: String) = key.startsWith("endless:") && prefs.getString(shownKey(key), null) != key &&
        !hasStarted(prefix, key) && (savedChaotic(key) == !chaos() || savedYo(key) == !yoOn())
    fun level(key: String) = savedLevel(key)?.takeIf { it.belongs(key) }
    suspend fun endless(engines: suspend (String) -> Engine, tier: Tier, index: Int): Level {
        val key = "endless:${tier.name}:$index"
        val chaotic = chaos()
        val dictionary = newDictionary()
        // The salt comes first: making it drops unsalted drafts. A draft made under the other switch is made again.
        val before = {
            endlessSalt()
            if (stale(key)) prefs.edit().remove(prefKey("level:$key")).apply()
        }
        return board(key, before = before, chaotic = chaotic, yo = dictionary == "ru-yo") {
            engines(dictionary).endless(tier, index, endlessSalt(), chaotic)
        }
    }
    /** A Daily is made once, stored under [key] and kept: what was seen never changes. */
    // A replay starts from the stored Daily, which it only reads.
    suspend fun daily(engine: Engine, tier: Tier, day: Int, key: String) = board(key) {
        key.takeIf { it.startsWith("replay:") }?.let { level("daily:" + it.removePrefix("replay:")) } ?: engine.daily(tier, day)
    }

    /** Opening a replay: replays outside this week go, and a finished one starts over. The only place that removes them. */
    fun openReplay(key: String, today: Int) = inSession {
        val week = today - today % 7..today
        val edit = prefs.edit()
        for (name in prefs.all.keys) {
            val day = replayKey.matchEntire(name)?.groupValues?.get(1)?.toInt()
            if (day != null && day !in week) edit.remove(name)
        }
        if (result(key) != null) for (field in listOf("progress", "elapsed", "result")) edit.remove(prefKey("$field:$key"))
        edit.apply()
    }
    // Locked and released off the caller's thread: a caller that is never resumed must not keep the lock.
    private suspend fun board(
        key: String, before: () -> Unit = {}, chaotic: Boolean = false, yo: Boolean = false, make: suspend () -> Level,
    ): Level =
        withContext(Dispatchers.Default) {
            boardLoad(prefKey(key)) {
                withContext(NonCancellable) {
                    before()
                    level(key) ?: make().also { rememberLevel(key, it, chaotic = chaotic, yo = yo) }
                }
            }
        }
    // A route stored under another generator (a failed first start) counts as absent: Home.
    fun activeRoute() = if (prefs.getInt(GENERATOR_KEY, 0) == GEN_VERSION) read("active-board") { it } else null
    /** Where to resume: a saved route that names no board or page opens Home instead. A Custom board must be saved. */
    fun resumeRoute() = activeRoute()?.let(::resumable)
    fun resumable(route: String) = route.takeIf {
        boardRoute.matches(it) && (!it.startsWith("custom:") || level(it) != null)
    }
    fun openBoard(route: String) = inSession { prefs.edit().putString(prefKey("active-board"), route).apply() }
    fun closeBoard() = inSession { prefs.edit().remove(prefKey("active-board")).apply() }

    fun rememberLevel(
        key: String, level: Level, route: String? = null, chaotic: Boolean = false, yo: Boolean = false,
    ) = inSession {
        prefs.edit().apply {
            val stored = savedLevel(key)
            val marked = chaotic || key.startsWith("custom:") && chaoticCode(key.substringAfterLast(':'))
            if (stored?.belongs(key) != true) {
                val yoMarked = yo || key.startsWith("custom:") && yoCode(key.substringAfterLast(':'))
                putString(prefKey("level:$key"), level.encode(marked, yoMarked))
                // A replaced foreign board takes its progress and result with it; a solved Daily keeps both.
                if (stored != null && !(key.startsWith("daily:") && result(key) != null)) remove(prefKey("progress:$key")).remove(prefKey("elapsed:$key")).remove(prefKey("result:$key"))
            }
            if (route != null) {
                putString(prefKey("active-board"), route)
                if (key.startsWith("endless:")) {
                    putString(shownKey(key), key)
                    if (!hasStarted(prefix, key)) putLong(prefKey("elapsed:$key"), 0L)
                }
            }
        }.apply()
    }

    private fun savedProgress(key: String) =
        if (dropped(key)) null else read("progress:$key", GameProgress::decode)
    fun progress(key: String, level: Level): GameProgress {
        val saved = savedProgress(key) ?: GameProgress(level.reveal.toSet())
        // A finished Daily is shown filled, also when its grid is newer than the saved letters.
        return if (key.startsWith("daily:") && result(key) != null)
            saved.copy(revealed = level.words.flatMapTo(HashSet()) { it.cells() }) else saved
    }
    fun saveProgress(key: String, progress: GameProgress, route: String, millis: Long) = inSession {
        prefs.edit().putString(prefKey("progress:$key"), progress.encode()).putString(prefKey("active-board"), route)
            .putLong(prefKey("elapsed:$key"), millis).apply()
    }

    fun restartBoard(key: String) = inSession {
        val name = prefKey("progress:$key")
        prefs.edit().apply { resetDraft(name, prefs.getString(name, null)) }
            .remove(prefKey("elapsed:$key")).apply()
    }

    /** Whether anything of a board's play is saved. */
    fun started(key: String) = elapsed(key) > 0 || savedProgress(key)?.let {
        it.revealed.isNotEmpty() || it.bonus.isNotEmpty() || it.inputDate != null
    } == true

    // "daily:opened" holds one id per opened Daily; 0.6.5 days are in "daily:played" only.
    fun markPlayed(day: Int, tier: Tier = weekdayTier(day)) = inSession {
        val played = days("played")
        val opened = opened().toMutableSet()
        if (day in played && opened.none { it.substringBefore(':') == "$day" }) opened += "$day"
        opened += dailyId(day, tier)
        prefs.edit().putDays("played", played + day).putStringSet(prefKey("daily:opened"), opened).apply()
    }
    private fun opened(): Set<String> = prefs.getStringSet(prefKey("daily:opened"), emptySet()).orEmpty()
    fun openedDaily(day: Int, tier: Tier): Boolean {
        val id = dailyId(day, tier)
        val opened = opened()
        return id in opened ||
            (id == "$day" && day in days("played") && opened.none { it.substringBefore(':') == "$day" })
    }
    // An unreadable result is no solve.
    fun solvedDaily(day: Int, tier: Tier) = result("daily:${dailyId(day, tier)}") != null
    fun hasDailyResult(day: Int) = Tier.entries.any { solvedDaily(day, it) }

    // Home asks in its first frame: nothing is decoded for a board without a result.
    fun result(key: String) =
        if (!prefs.contains(prefKey("result:$key")) || dropped(key)) null else array("result:$key") { GameResult(getLong(0)) }

    fun elapsed(key: String) =
        if (dropped(key)) 0L else runCatching { prefs.getLong(prefKey("elapsed:$key"), 0) }.getOrDefault(0)
    fun saveElapsed(key: String, millis: Long) = inSession {
        prefs.edit().putLong(prefKey("elapsed:$key"), millis).apply()
    }

    fun finish(key: String, day: Int?, now: LocalDate, progress: GameProgress, millis: Long) = inSession {
        result(key)?.let { return@inSession it }
        val edit = prefs.edit()
        val completed = days("completed")
        if (day != null && now == dailyDate(day) && completed.add(day)) {
            edit.putDays("completed", completed)
            if (progress.hinted.isEmpty()) edit.putDays("clean", days("clean") + day)
        }
        val result = GameResult(millis / 1000)
        edit.putString(prefKey("progress:$key"), progress.encode())
            .putString(prefKey("result:$key"), result.encode()).remove(prefKey("elapsed:$key")).apply()
        result
    }

    fun history(): Pair<DailyStats, List<Long>> {
        val played = days("played")
        val completed = days("completed")
        val results = dailyResults().mapNotNull { (key, day) -> result(key)?.let { day to it.seconds } }
        return DailyStats(played.size, (completed + results.map { it.first }).size) to results.map { it.second }
    }

    /** The boards of the Dailies that have a result, each with its day. */
    private fun dailyResults() = prefs.all.keys.filter { it.startsWith(prefix) }.mapNotNull { key ->
        dailyResult.matchEntire(key.removePrefix(prefix))?.destructured?.let { (id, day) -> "daily:$id" to day.toInt() }
    }

    /** Words found in every mode. Of the play before 0.7.5 only the solved Dailies still know theirs. */
    fun words(): Int = if (prefs.contains(prefKey("words"))) prefs.getInt(prefKey("words"), 0) else dailyResults().sumOf { (key) ->
        (savedLevel(key)?.words?.size ?: 0) + (savedProgress(key)?.bonus?.size ?: 0)
    }
    fun countWord() = inSession { prefs.edit().putInt(prefKey("words"), words() + 1).apply() }

    fun endlessSolved(tier: Tier): Int {
        val index = endlessIndex(tier)
        return if (result("endless:${tier.name}:$index") != null) index + 1 else index
    }

    // Clean if the day's marker or any solved tier's progress has no hint; false if completed or hinted; null if unreadable.
    fun dailyActivity(visibleDays: IntRange): Pair<Set<Int>, Map<Int, Boolean?>> {
        val completed = days("completed")
        val clean = days("clean")
        val hintFreeByDay = buildMap {
            for (day in visibleDays) {
                val solved = Tier.entries.filter { solvedDaily(day, it) }
                if (day !in completed && solved.isEmpty()) continue
                val progress = solved.map { savedProgress("daily:${dailyId(day, it)}") }
                put(
                    day,
                    when {
                        day in completed && day in clean || progress.any { it?.hinted?.isEmpty() == true } -> true
                        day in completed || progress.any { it?.hinted?.isNotEmpty() == true } -> false
                        else -> null
                    },
                )
            }
        }
        return days("played") to hintFreeByDay
    }

    private fun decodeBloom(text: String?) =
        decodeArray(text) { bloomSave().takeIf { it.run.stage.wheel.matchesAlphabet() } }

    // Not in decodeBloom: a cold start still banks the score of a drained chaotic run.
    private fun bloomSnapshot(key: String) = decodeBloom(bloomValue(key))?.takeIf { allowedChaos(it.run.chaotic) }
    private fun bloomValue(key: String) = runCatching { bloomFile.getString(prefKey(key), null) }.getOrNull()

    private fun savedBloom(): BloomSave? {
        val run = bloomSnapshot("bloom-run")
        if (run?.run?.ended != null) return run
        val confirmed = bloomSnapshot("bloom-confirmed") ?: return run
        return if (confirmed.run.ended == null) confirmed else writeBloom(confirmed, record = true)
    }

    suspend fun bloom() = withContext(Dispatchers.IO) {
        bloomWrites.withLock { inSession { savedBloom() } }
    }

    /** Ends [visible] outside the screen that leaves, which the caller cannot wait for. */
    fun endBloomLater(clock: () -> Stamp, visible: BloomSave) {
        bloomCheckpoints.launch { endBloom(clock, visible) }
    }

    fun leaveBloom(visible: BloomSave) {
        bloomCheckpoints.launch {
            bloomWrites.withLock {
                inSession {
                    val saved = savedBloom() ?: return@inSession
                    if (saved.run.seed != visible.run.seed || saved.run.ended != null ||
                        saved.run.at > visible.run.at) return@inSession
                    // A word can reach disk just before this board is disposed.
                    val next = if (visible.run.at > saved.run.at) visible else saved.update(saved.run, visible.stamp)
                    if (next != saved) writeBloom(next, record = false, durable = false)
                }
            }
        }
    }

    fun clearBloom(closeBoard: Boolean = false) = inSession {
        if (closeBoard) closeBoard()
        bloomFile.edit().dropBloom().apply()
    }

    /** Throws when the scores cannot be read; [bloomScores] shows none instead. */
    fun readBloomScores(tier: Tier = Tier.MEDIUM) = synchronized(prefs) { decodeScores(bloomFile.getString(prefKey(topKey(tier)), null)) }
    fun bloomScores(tier: Tier = Tier.MEDIUM) = runCatching { readBloomScores(tier) }.getOrDefault(emptyList())

    suspend fun saveBloom(state: BloomSave, record: Boolean, confirmed: ((BloomSave) -> Unit)?): BloomSave? =
        bloomWrites.withLock {
            withContext(Dispatchers.IO + NonCancellable) {
                if (confirmed == null || state.run.ended != null) {
                    val saved = inSession { writeBloom(state, record) }
                    if (saved != null) confirmed?.invoke(saved)
                    saved
                } else confirmLiveBloom(state, confirmed)
            }
        }

    private fun confirmLiveBloom(state: BloomSave, confirmed: (BloomSave) -> Unit): BloomSave? {
        val payload = state.pack().toString()
        val (file, generation) = inSession {
            val generation = bloomPrefs.getLong(SESSION_GENERATION, 0)
            val file = bloomFile
            if (!file.edit().putString(prefKey("bloom-confirmed"), payload).commit()) return@inSession null
            file to generation
        } ?: return null
        confirmed(state)
        val edit = file.edit().putString(prefKey("bloom-run"), payload).remove(prefKey("bloom-confirmed"))
        // Cold launch may have consumed the confirmation while the UI acknowledged the word.
        return inSession {
            if (generation != bloomPrefs.getLong(SESSION_GENERATION, 0)) return@inSession null
            edit.apply()
            state
        }
    }

    /** Ends the newest run of [visible]'s seed, shown or saved; false when its score could not be written. */
    suspend fun endBloom(clock: () -> Stamp, visible: BloomSave? = null, abandon: Boolean = true): Boolean =
        withContext(Dispatchers.IO) {
            bloomWrites.withLock {
                inSession {
                    // A run is recorded once: only while the saved run is still live and, for a board, the same one.
                    val saved = savedBloom()?.takeIf {
                        it.run.ended == null && (visible == null || it.run.seed == visible.run.seed)
                    } ?: return@inSession true
                    // A word can be on disk before the board shows it, so a tie goes to the saved run.
                    val current = visible?.takeIf { it.run.at > saved.run.at } ?: saved
                    if (current.run.ended != null) return@inSession true
                    val stamp = clock()
                    val run = current.run.advance(current.time(stamp))
                    if (run.ended == null && !abandon) return@inSession true
                    val ended = if (run.ended != null) run else run.copy(hp = 0.0, ended = run.at)
                    writeBloom(current.update(ended, stamp), record = true, consume = abandon) != null
                } != false
            }
        }

    private fun closeBloom(edit: SharedPreferences.Editor, clock: () -> Stamp, read: (String) -> String?) {
        edit.dropBloom()
        val run = decodeBloom(read(prefKey("bloom-run")))
        // An ended run snapshot already carries its score in the same committed image.
        if (run?.run?.ended != null) return
        val current = decodeBloom(read(prefKey("bloom-confirmed"))) ?: run ?: return
        val ended = if (current.run.ended != null) current.run else current.run.advance(current.time(clock()))
        if (ended.ended != null) edit.recordBloom(ended, decodeScores(read(prefKey(topKey(ended.tier)))))
    }

    private fun SharedPreferences.Editor.dropBloom() = remove(prefKey("bloom-run")).remove(prefKey("bloom-confirmed"))

    private fun SharedPreferences.Editor.recordBloom(run: BloomRun, top: List<BloomScore>) {
        val scores = (top + run.scoreEntry()).sortedByDescending { it.score }.take(10)
        putString(prefKey(topKey(run.tier)), JSONArray(scores.map { json(it.score, it.date) }).toString())
    }

    private fun decodeScores(text: String?) = decodeArray(text) {
        // A bad row is skipped alone, so the next record keeps the others.
        items { row -> runCatching { with(getJSONArray(row)) { BloomScore(getInt(0), get(1) as String) } }.getOrNull() }
            .filterNotNull()
    }.orEmpty()

    private fun writeBloom(
        state: BloomSave, record: Boolean, durable: Boolean = true, consume: Boolean = false,
    ): BloomSave? {
        val top = if (record) decodeScores(bloomValue(topKey(state.run.tier))) else emptyList()
        val save = state.copy(personalBest = state.personalBest ||
            (record && state.run.score > (top.firstOrNull()?.score ?: 0)))
        val file = bloomFile
        val edit = file.edit().dropBloom()
        if (!consume) edit.putString(prefKey("bloom-run"), save.pack().toString())
        if (record) edit.recordBloom(save.run, top)
        if (durable) {
            if (!edit.commitOrRestore(file, file.all, bloomFields.map(::prefKey))) return null
        } else edit.apply()
        return save
    }

    private fun <T> read(key: String, decode: (String) -> T) =
        runCatching { prefs.getString(prefKey(key), null)?.let(decode) }.getOrNull()

    private fun <T> array(key: String, decode: JSONArray.() -> T) = read(key) { JSONArray(it).decode() }

    private fun <T> decodeArray(text: String?, decode: JSONArray.() -> T) =
        runCatching { text?.let { JSONArray(it).decode() } }.getOrNull()

    private fun days(name: String) = prefs.getStringSet(prefKey("daily:$name"), emptySet()).orEmpty()
        .mapNotNullTo(mutableSetOf()) { it.toIntOrNull() }

    private fun SharedPreferences.Editor.putDays(name: String, days: Set<Int>) =
        putStringSet(prefKey("daily:$name"), days.mapTo(mutableSetOf(), Int::toString))
}

private fun SharedPreferences.Editor.commitOrRestore(
    file: SharedPreferences, before: Map<String, *>, keys: List<String>,
): Boolean {
    if (commit()) return true

    // Android updates the in-memory preferences even when the disk write fails.
    val current = file.all
    val changed = keys.filter { before[it] != current[it] }
    if (changed.isNotEmpty()) {
        file.edit().apply {
            for (key in changed) when (val value = before[key]) {
                null -> remove(key)
                is String -> putString(key, value)
                is Long -> putLong(key, value)
                is Boolean -> putBoolean(key, value)
                is Int -> putInt(key, value)
                is Float -> putFloat(key, value)
                is Set<*> -> putStringSet(key, value.filterIsInstance<String>().toSet())
            }
        }.apply()
    }
    return false
}

private val replayKey = Tier.entries.joinToString("|") { it.name }.let { tiers ->
    Regex("(?:ru:)?(?:level|progress|elapsed|result):replay:(\\d{1,9})(?::(?:$tiers))?")
}
private val dailyResult = Regex("""result:daily:((\d+)(?::[A-Z]+)?)""")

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
// The version is the last field of an encoded level; 0.6.5 wrote none.
private fun JSONArray.currentVersion() = optInt(9) == GEN_VERSION
// From 0.7.0 (generator 2) a stored Daily is the player's puzzle for good, whatever generator comes later.
// Its replay too: a regenerated one would give a second hint.
private fun JSONArray.keptFor(key: String) =
    currentVersion() || ((key.startsWith("daily:") || key.startsWith("replay:")) && optInt(9) >= 2)
internal fun JSONArray.level() = Level(Tier.valueOf(getString(0)), getString(1), getString(2), getJSONArray(3).placedWords(),
    getJSONArray(4).cells(), getJSONArray(5).ints(), getDouble(6), getInt(7), getInt(8))
// A board made in chaotic mode carries one more field; every other board is encoded as before.
private const val CHAOTIC_FIELD = 10
// A board with ё carries the chaos field, set or not, and one more.
private const val YO_FIELD = 11
internal fun Level.encode(chaotic: Boolean = false, yo: Boolean = false) = json(tier.name, wheel, root, words.packWords(), reveal.packCells(),
    JSONArray(autoFound), difficulty, step, ops, GEN_VERSION,
    *(if (yo) arrayOf(chaotic, true) else if (chaotic) arrayOf(true) else emptyArray())).toString()

/** The one gate for saved chaotic data: a build without chaos neither shows nor resumes it. */
internal fun allowedChaos(chaotic: Boolean) = BuildConfig.CHAOS || !chaotic

internal fun chaoticCode(code: String) = runCatching { ShareCode.decode(code).chaotic }.getOrDefault(false)

private fun yoCode(code: String) = runCatching { ShareCode.decode(code).yo }.getOrDefault(false)

private fun BloomSave.pack() = with(run) {
    val hints = JSONArray(hinted.map { json(it.r, it.c) })
    json(seed, stage.pack(), startedAt, hp, flow, at, score, JSONArray(found), JSONArray(solved),
        words, longest, bestFlow, ended ?: JSONObject.NULL, stamp.wall, stamp.mono, JSONArray(retired), stamp.boot, personalBest, tier.name,
        // Bloom cells can be negative, so they are stored as pairs.
        *(if (yo) arrayOf(chaotic, hints, true)
            else if (chaotic || hinted.isNotEmpty()) arrayOf(chaotic, hints) else emptyArray()))
}

private fun JSONArray.bloomSave(): BloomSave {
    val run = BloomRun(getLong(0), getJSONArray(1).bloomStage(), getLong(2), getDouble(3), getDouble(4),
        getLong(5), getInt(6), getJSONArray(7).strings().toSet(), getJSONArray(8).ints().toSet(),
        getInt(9), getString(10), getDouble(11), if (isNull(12)) null else getLong(12),
        // A save without a tier is from 0.6.5 or the first 0.7 builds: Medium.
        if (length() > 18) Tier.valueOf(getString(18)) else Tier.MEDIUM, optBoolean(19),
        optJSONArray(20)?.items { getJSONArray(it).run { Cell(getInt(0), getInt(1)) } }.orEmpty().toSet(),
        yo = optBoolean(21))
    val stage = run.stage
    require(stage.stage > 0 && BloomRules.drainPerSecond(stage.stage, run.tier).isFinite() && stage.wheel.isWord(4))
    require(stage.words.size in 1..80 && stage.words.all {
        it.word.isWord(3) && it.dir in 0..1 && it.r in -100_000..100_000 && it.c in -100_000..100_000
    })
    val cells = stage.words.flatMap(Placed::cells)
    fun span(axis: (Cell) -> Int) = cells.maxOf(axis) - cells.minOf(axis)
    require(span(Cell::r) < 8 && span(Cell::c) < 10)
    require(run.solved.all { it in stage.words.indices } && run.at >= run.startedAt &&
        run.hp in 0.0..1.0 && run.flow in 0.0..1.0 && run.bestFlow in 0.0..1.0)
    require(run.score >= 0 && run.words in 0..run.found.size && run.found.all { it.isWord(3) })
    require(run.hinted.all(cells::contains))
    require(run.longest in run.found || (run.longest.isEmpty() && run.words == 0))
    require(run.ended?.let { it == run.at && run.hp == 0.0 } ?: (run.hp > 0.0))
    val stamp = Stamp(getLong(13), getLong(14), if (isNull(16)) null else getInt(16).takeIf { it >= 0 })
    require(stamp.mono >= 0)
    return BloomSave(run, stamp, getJSONArray(15).strings().toSet(), getBoolean(17))
}

private fun String.isWord(min: Int) = length in min..8 && all { it in 'a'..'z' || it in 'а'..'я' || it == 'ё' }

private fun BloomStage.pack() = json(stage, kind.name, wheel, words.packWords(), JSONArray(added),
    JSONArray(dissolved), JSONArray(tabu), JSONArray(used), ops, tried)

private fun JSONArray.bloomStage() = BloomStage(getInt(0), BloomKind.valueOf(getString(1)), getString(2),
    getJSONArray(3).placedWords(), getJSONArray(4).strings(), getJSONArray(5).strings(),
    getJSONArray(6).strings(), getJSONArray(7).strings(), getInt(8), getInt(9))
