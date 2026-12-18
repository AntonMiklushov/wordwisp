@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
package com.miklushov.wordwisp.ui

import android.content.SharedPreferences
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.*
import org.json.JSONArray
import org.robolectric.RuntimeEnvironment
import androidx.compose.runtime.tooling.CompositionData
import androidx.compose.ui.Modifier
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn

internal typealias Engines = suspend (String) -> Engine

private fun ProgressStore.member(name: String, count: Int) =
    javaClass.declaredMethods.singleOrNull { it.name.substringBefore('$') == name && it.parameterCount == count }
        ?.apply { isAccessible = true } ?: error("Missing ProgressStore.$name/$count")

internal fun ProgressStore.answer() = member("yo", 0).invoke(this) as Boolean?
internal fun ProgressStore.choose(on: Boolean) { member("saveYo", 1).invoke(this, on) }
internal fun ProgressStore.marker(key: String) = member("savedYo", 1).invoke(this, key) as Boolean?
internal fun ProgressStore.dictionary() = member("newDictionary", 0).invoke(this) as String
internal suspend fun ProgressStore.make(provider: Engines, index: Int) =
    suspendCoroutineUninterceptedOrReturn<Level> {
        val method = member("endless", 4)
        check(method.parameterTypes.first() != Engine::class.java) { "Missing endless(engines, tier, index)" }
        method.invoke(this, provider, Tier.MEDIUM, index, it)
    }

@Composable
internal fun WithBloom(store: ProgressStore, time: () -> Long, boot: Int?, provider: Engines?) {
    if (provider == null) BloomScreen(ru, store, time, time, { boot }, {}, {})
    else {
        val screen = Class.forName("com.miklushov.wordwisp.ui.BloomScreenKt").declaredMethods
            .singleOrNull { it.name == "BloomScreen" && it.parameterTypes.indexOf(Composer::class.java) == 9 }
            ?: error("Missing BloomScreen(..., tier, engines)")
        val count = { boot }
        val leave: () -> Unit = {}
        screen.invoke(null, ru, store, time, time, count, leave, leave, Tier.MEDIUM, provider, currentComposer, 0, 0)
    }
}

internal val app34 get() = RuntimeEnvironment.getApplication()
internal val ru by lazy { app34.assets.readEngine("ru") }
internal val yoRu by lazy {
    fun bytes(name: String) = app34.assets.open("ru/$name.bin").use { it.readBytes() }
    Engine(bytes("lexicon"), bytes("yo-certified"), bytes("yo"))
}
internal val engines34: Engines = { when (it) {
    "ru" -> ru
    "ru-yo" -> yoRu
    else -> error("Unexpected dictionary $it")
} }
internal const val first = "endless:MEDIUM:0"
internal const val second = "endless:MEDIUM:1"
internal fun SharedPreferences.raw(key: String) = JSONArray(getString("ru:level:$key", null)!!)
internal fun SharedPreferences.cold(now: Long = 1) =
    ProgressStore.closeSession(this, this, gameLanguage()) { Stamp(now, now, 1) }

private val en by lazy { app34.assets.readEngine("en") }
@Composable internal fun Session(prefs: SharedPreferences, now: () -> Long = { 1L }) {
    App(prefs, { launchDate }, now, now, { 1 }) { Result.success(if (it == "ru") ru else en) }
}

internal fun ComposeUiTest.await34(tag: String) =
    waitUntil("Waiting for $tag", 5000) { motionTagExists(tag) }

// Inspect the actual PlayGame restart scope, including the callbacks still mounted during a fade.
internal class Mounted {
    private lateinit var tree: CompositionData
    @Composable fun watch() { tree = currentComposer.compositionData }

    private fun CompositionData.slots(): Sequence<Any?> = sequence {
        for (group in compositionGroups) {
            yieldAll(group.data)
            yieldAll(group.slots())
        }
    }

    private fun Any.fields() = javaClass.declaredFields.filterNot { java.lang.reflect.Modifier.isStatic(it.modifiers) }
        .map { it.isAccessible = true; it.get(this) }
    private fun scopes() = tree.slots().filterIsInstance<RecomposeScope>().mapNotNull {
        it.fields().filterIsInstance<Function2<*, *, *>>().firstOrNull()?.fields()
    }
    private fun play() = scopes().firstOrNull { args ->
        args.any { it is Level } && args.any { it is Modifier } && args.any { it is Function3<*, *, *, *> }
    } ?: error("No mounted PlayGame")
    fun level() = play().filterIsInstance<Level>().single()
    fun definitions() = tree.slots().filterIsInstance<Definitions>().first()
    fun engine() = play().filterIsInstance<Engine>().firstOrNull()
        ?: play().filterIsInstance<Function3<*, *, *, *>>().last().fields().filterIsInstance<Engine>().firstOrNull()
        ?: error("PlayGame has no dictionary")
    fun save(): BloomSave {
        val board = level()
        return tree.slots().filterIsInstance<MutableState<*>>().mapNotNull { it.value as? BloomSave }
            .first { it.run.stage.wheel == board.wheel && it.run.stage.words == board.words }
    }
    @Suppress("UNCHECKED_CAST")
    fun word(word: String, reply: (Trace) -> Unit) {
        val submit = play().filterIsInstance<Function3<*, *, *, *>>().last() as (String, Set<String>, (Trace) -> Unit) -> Unit
        submit(word, emptySet(), reply)
    }
    @Suppress("UNCHECKED_CAST")
    fun hint(cell: Cell, reply: (Boolean, Boolean) -> Unit) {
        val hint = play().filterIsInstance<Function2<*, *, *>>().last() as (Cell, (Boolean, Boolean) -> Unit) -> Unit
        hint(cell, reply)
    }
}

// Release the paused generator only once the opener has actually reached the shared lock.
internal fun waitingForDraft(): Boolean {
    val field = Class.forName("com.miklushov.wordwisp.MainActivityKt").getDeclaredField("boardLoads")
    field.isAccessible = true
    val locks = field.get(null) as Map<*, *>
    return synchronized(locks) {
        val entry = locks["ru:$second"] ?: return@synchronized false
        entry.javaClass.getDeclaredField("users").apply { isAccessible = true }.getInt(entry) == 2
    }
}
