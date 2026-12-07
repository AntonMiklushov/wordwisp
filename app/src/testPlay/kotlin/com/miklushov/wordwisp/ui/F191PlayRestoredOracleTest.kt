package com.miklushov.wordwisp.ui

import android.content.SharedPreferences
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.text.AnnotatedString
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.*
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w412dp-h900dp-port-notnight-mdpi")
internal class F191PlayRestoredOracleTest : F191StoreFixture() {
    @Test fun restoredLiveBloomDropsChaos() = restoredBloom(ended = false)
    @Test fun restoredEndedBloomDropsChaos() = restoredBloom(ended = true)
    @Test fun restoredCustomBoardDropsChaos() = restoredCustom(solved = false)
    @Test fun restoredCustomResultDropsChaos() = restoredCustom(solved = true)

    @Test fun restoredEndlessReplacesChaoticBoard() = restored(endless, seed = { prefs, _ ->
        val old = engine.endless(tier, index, salt, true)
        val normal = engine.endless(tier, index, salt, false)
        check(old != normal)
        check(prefs.edit().putString("level:$endless", old.encode(true))
            .putString("shown:endless:MEDIUM", endless).commit())
    }) { store ->
        awaitAny("wheel", "home-screen", "result")
        if (motionTagExists("home-screen")) f101Tap("mode:endless")
        await("wheel")
        val normal = engine.endless(tier, index, salt, false)
        val actual = checkNotNull(store.level(endless))
        assertEquals("Restored Play Endless board words", normal.words.map { it.word }, actual.words.map { it.word })
        assertWheel(normal.wheel)
    }

    private fun restoredCustom(solved: Boolean) {
        val route = "custom:${ShareCode.encode(shape, 1, "en", true)}"
        restored(route, seed = { prefs, store ->
            val old = (engine.custom(shape, 1, true) as CustomResult.Filled).level
            check(prefs.edit().putString("level:$route", old.encode(true)).commit())
            if (solved) store.finish(route, null, launchDate, GameProgress(shape), 10_000)
        }) {
            awaitAny("wheel", "result", "home-screen", "custom-screen")
            assertFalse("Restored Play exposed a chaotic Custom ${if (solved) "result" else "board"}",
                motionTagExists("wheel") || motionTagExists("result"))
        }
    }

    private fun restoredBloom(ended: Boolean) {
        val oldSeed = 104L
        val oldScore = 315
        var before = emptyList<List<Int>>()
        restored("bloom", seed = { prefs, store ->
            val now = Stamp(wallTimeMillis(), SystemClock.elapsedRealtime(), app.bootCount())
            runBlocking {
                for (t in Tier.entries) {
                    val prior = BloomRun.start(engine, 51L + t.ordinal, now.wall, t)
                        .copy(score = 125 + t.ordinal, hp = 0.0, ended = now.wall)
                    checkNotNull(store.saveBloom(BloomSave(prior, now), true, null))
                }
                val checkpoint = BloomRun.start(engine, oldSeed, now.wall, tier, true).copy(
                    score = oldScore, hp = if (ended) 0.0 else 1.0, ended = now.wall.takeIf { ended })
                val file = app.bloomPreferences(prefs)
                checkNotNull(store.saveBloom(BloomSave(checkpoint.copy(chaotic = false), now), false, null))
                val raw = JSONArray(checkNotNull(file.getString("bloom-run", null))).put(19, true)
                check(raw.isNull(12) == !ended)
                check(file.edit().putString("bloom-run", raw.toString()).commit())
            }
            before = Tier.entries.map { t -> store.bloomScores(t).map { it.score } }
            check(before == Tier.entries.map { listOf(125 + it.ordinal) })
        }) { store ->
            awaitAny("home-screen", "wheel", "bloom-result", "bloom-unavailable")
            val actual = runBlocking { store.bloom() }?.run
            assertEquals("Restored Play Bloom score histories in every tier",
                before, Tier.entries.map { t -> store.bloomScores(t).map { it.score } })
            assertFalse("Restored Play resumed the chaotic ${if (ended) "ended" else "live"} Bloom checkpoint",
                actual?.seed == oldSeed || actual?.chaotic == true || motionTagExists("bloom-result"))
            if (motionTagExists("wheel")) assertWheel(checkNotNull(actual).stage.wheel)
        }
    }

    private fun restored(
        route: String, seed: (SharedPreferences, ProgressStore) -> Unit,
        verify: ComposeUiTest.(ProgressStore) -> Unit,
    ) = androidx.compose.ui.test.v2.runEmptyComposeUiTest {
        val prefs = preferences()
        val store = ProgressStore(prefs, "en", app.bloomPreferences(prefs))
        seed(prefs, store)
        check(prefs.edit().putString("active-board", route).commit())
        // The saved Bundle preserves the current generator stamp; App consumes the stored route.
        restoreActivityWithSeededRoute().use { verify(store) }
    }

    private fun ComposeUiTest.awaitAny(vararg tags: String) =
        waitUntil("restored route reaches ${tags.toList()}", 20_000) { tags.any { motionTagExists(it) } }

    private fun ComposeUiTest.assertWheel(expected: String) {
        val matcher = SemanticsMatcher("wheel letter") {
            it.config.getOrElse(SemanticsProperties.TestTag) { "" }.startsWith("letter:")
        }
        fun SemanticsNode.letters(): String = config.getOrElse(SemanticsProperties.Text) { emptyList() }
            .joinToString("", transform = AnnotatedString::text) + children.joinToString("") { it.letters() }
        val actual = onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().joinToString("") { it.letters() }
        assertEquals("Restored Play wheel letters", expected.uppercase().toList().sorted(), actual.toList().sorted())
    }
}
