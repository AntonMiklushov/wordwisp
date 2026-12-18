@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
package com.miklushov.wordwisp.ui

import androidx.compose.ui.test.*
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.*
import kotlinx.coroutines.*
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import android.content.Context
import java.io.IOException

internal val row34 = (0..4).map { Cell(0, it) }.toSet()
internal const val unavailable34 = "Словарь для этой сетки недоступен."

// Supply a failed or pending provider at the same cache boundary that App and CustomScreen use.
internal fun cache34(name: String, engine: Deferred<Result<Engine>>) = synchronized(EngineAssets) {
    val field = EngineAssets.javaClass.getDeclaredField("applications").apply { isAccessible = true }
    @Suppress("UNCHECKED_CAST")
    val cache = field.get(EngineAssets) as MutableMap<Context, MutableMap<String, Deferred<Result<Engine>>>>
    cache.getOrPut(app34) { mutableMapOf() }[name] = engine
}

@RunWith(RobolectricTestRunner::class)
class F34ErrorTest {
    private val failure = Result.failure<Engine>(IOException("missing dictionary"))
    @Test fun newFillUnlocks() = custom(null)
    @Test fun v6Unlocks() = custom("ru-yo")
    @Test fun englishUnlocks() = custom("en")
    @Test fun leavingNewFillCancels() = custom(null, true)
    @Test fun leavingV6Cancels() = custom("ru-yo", true)
    @Test fun leavingEnglishCancels() = custom("en", true)

    private fun custom(dictionary: String?, leave: Boolean = false) = f101Window { prefs ->
        val pending = CompletableDeferred<Result<Engine>>()
        val entered = CompletableDeferred<Unit>()
        cache34(dictionary ?: "ru-yo", CoroutineScope(Dispatchers.Unconfined).async(start = CoroutineStart.LAZY) {
            entered.complete(Unit)
            pending.await()
        })
        prefs.edit().putString(LANGUAGE_KEY, "ru").putBoolean("yo", true).apply()
        val store = ProgressStore(prefs, "ru")
        store.saveEditorShape(row34)
        store.openBoard("custom")
        if (dictionary != null) store.saveEditorCode(ShareCode.encode(row34, 2,
            if (dictionary == "en") "en" else "ru", yo = dictionary != "en"))
        setContent { Session(prefs) }
        val action = if (dictionary == null) "generate" else "import"
        try {
            f101Tap(action)
            waitUntil("Custom must await ${dictionary ?: "ru-yo"}", 5000) {
                entered.isCompleted || motionTagExists("game") || motionTagExists("play-custom") || motionTagExists("code-error")
            }
            assertTrue("Custom bypassed ${dictionary ?: "ru-yo"}", entered.isCompleted)
            motionTag(action).assertIsNotEnabled()
            if (leave) runOnUiThread { requireNotNull(activity).onBackPressedDispatcher.onBackPressed() }
            if (leave) await34("home-screen")
            pending.complete(failure)
            if (leave) {
                motionTag("code-error").assertDoesNotExist()
                motionTag("home-screen").assertExists()
            } else {
                await34("code-error")
                onNodeWithText(unavailable34, useUnmergedTree = true).assertExists()
                motionTag(action).assertIsEnabled()
                motionTag("code-input").assertIsEnabled()
            }
            assertNull(store.editorFill())
            assertFalse(prefs.all.keys.any { it.startsWith("ru:level:custom:") })
        } finally { pending.complete(failure) }
    }

    @Test fun failedSavedEndlessPreservesBytes() = endless(true)
    @Test fun failedFreshEndlessSavesNothing() = endless(false)
    private fun endless(saved: Boolean) = f101Window { prefs ->
        cache34("ru-yo", CompletableDeferred(failure))
        prefs.edit().putString(LANGUAGE_KEY, "ru").putBoolean("yo", !saved).apply()
        val store = ProgressStore(prefs, "ru")
        store.openBoard(first)
        val bytes = if (saved) JSONArray(yoRu.endless(Tier.MEDIUM, 0, 1L).encode()).put(false).put(true).toString() else null
        prefs.edit().putString("ru:level:$first", bytes).putString("ru:shown:endless:MEDIUM", first).apply()
        setContent { Session(prefs) }
        val message = if (saved) unavailable34 else "Головоломка недоступна"
        waitUntil("Expected $message", 5000) {
            motionTagExists("game") || onAllNodesWithText(message, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        onNodeWithText(message, useUnmergedTree = true).assertExists()
        motionTag("game").assertDoesNotExist()
        runOnUiThread { requireNotNull(activity).onBackPressedDispatcher.onBackPressed() }
        await34("home-screen")
        assertEquals(bytes, prefs.getString("ru:level:$first", null))
        assertFalse(prefs.contains("ru:level:$second"))
    }
}
