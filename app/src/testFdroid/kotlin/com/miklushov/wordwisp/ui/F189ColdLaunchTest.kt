package com.miklushov.wordwisp.ui

import android.content.Context.MODE_PRIVATE
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.test.core.app.ActivityScenario
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.ENDLESS_SALT_KEY
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.MainActivity
import com.miklushov.wordwisp.PROGRESS_PREFS
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.bloomPreferences
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.readEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w412dp-h900dp-port-notnight-mdpi")
class F189ColdLaunchTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val stamp = Stamp(1_796_241_600_000L, 100L, 1)
    private val salt = 777L
    private val tier = Tier.MEDIUM

    @Test fun startedChaoticEnglishEndlessKeepsItsWordsAfterColdLaunch() = endless("en", 607, true)
    @Test fun startedChaoticRussianEndlessKeepsItsWordsAfterColdLaunch() = endless("ru", 455, true)
    @Test fun startedNormalEnglishEndlessKeepsItsWordsAfterColdLaunch() = endless("en", 607, false)
    @Test fun startedNormalRussianEndlessKeepsItsWordsAfterColdLaunch() = endless("ru", 455, false)

    private fun endless(language: String, index: Int, startedChaotic: Boolean) = runEmptyComposeUiTest {
        val prefs = app.getSharedPreferences(PROGRESS_PREFS, MODE_PRIVATE)
        val bloom = app.bloomPreferences(prefs)
        val store = ProgressStore(prefs, language, bloom)
        val engine = app.assets.readEngine(language)
        val route = "endless:${tier.name}:$index"
        val prefix = if (language == "en") "" else "$language:"
        val elapsed = "${prefix}elapsed:$route"
        val progress = "${prefix}progress:$route"
        val normal = engine.endless(tier, index, salt)
        val chaotic = engine.endless(tier, index, salt, true)
        val started = if (startedChaotic) chaotic else normal
        check(normal.displayedBoard() != chaotic.displayedBoard())
        check(bloom.edit().clear().commit())
        check(prefs.edit().clear().putBoolean("yo", false).currentTestInstall().putLong(ENDLESS_SALT_KEY, salt)
            .putString(LANGUAGE_KEY, language).putInt("${prefix}index:${tier.name}", index)
            .putBoolean("tutorial-done", true).commit())
        store.saveSettings(GameSettings(sound = false, haptics = false, chaos = startedChaotic))
        check(store.level(route) == null && !prefs.contains(elapsed) && !prefs.contains(progress))

        ActivityScenario.launch(MainActivity::class.java).use {
            await("home-screen")
            f101Tap("mode:endless")
            await("wheel")
            waitUntil("first Endless board saved", 10_000) { store.activeRoute() == route }
            assertEquals("first saved board", started, store.level(route))
            assertEquals("first displayed board", started.displayedBoard(), shownBoard())
            f101RevealHint()
            waitUntil("unfinished progress saved", 10_000) { prefs.contains(elapsed) && prefs.contains(progress) }
            check(store.result(route) == null)
            f101Tap("game-menu")
            f101Tap("menu-home")
            await("home-screen")
            f101Tap("settings")
            f101Tap("setting:chaos")
            if (!startedChaotic) f101Tap("chaos-on")
            check(store.chaos() == !startedChaotic)
            assertEquals("saved board after changing the switch", started, store.level(route))
            assertFalse("a started board is current before relaunch", store.stale(route))
        }

        // Launch a fresh MainActivity with no saved instance state to run closeSession().
        ActivityScenario.launch(MainActivity::class.java).use {
            await("home-screen")
            assertFalse("D2 cold relaunch clears unfinished board time", prefs.contains(elapsed))
            assertFalse("D2 cold relaunch clears unfinished board progress", prefs.contains(progress))
            assertEquals("cold relaunch still has the board before reopening it", started, store.level(route))
            f101Tap("mode:endless")
            await("wheel")
            waitUntil("reopened Endless board saved", 10_000) { store.activeRoute() == route }
            val stored = checkNotNull(store.level(route))
            val expected = "stored=${started.words.map { it.word }.sorted()}, shown=${started.displayedBoard()}"
            val actual = "stored=${stored.words.map { it.word }.sorted()}, shown=${shownBoard()}"
            assertEquals("$language started Endless after chaos=$startedChaotic was toggled and relaunched cold",
                expected, actual)
        }
    }

    private fun ComposeUiTest.await(tag: String) = waitUntil("visible $tag", 10_000) { motionTagExists(tag) }

    private fun Level.displayedBoard() = wheel.uppercase() to words.flatMap { it.cells() }
        .map { "cell:${it.r}:${it.c}" }.toSortedSet()

    private fun ComposeUiTest.shownBoard(): Pair<String, Set<String>> {
        fun tag(node: SemanticsNode) = node.config[SemanticsProperties.TestTag]
        fun label(node: SemanticsNode): String =
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("") { it.text } +
                node.children.joinToString("") { label(it) }
        fun nodes(prefix: String) = onAllNodes(SemanticsMatcher("tag starts with $prefix") {
            it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true
        }, useUnmergedTree = true).fetchSemanticsNodes()
        val wheel = nodes("letter:").sortedBy(::tag).joinToString("") { label(it) }
        return wheel to nodes("cell:").map(::tag).toSortedSet()
    }

    @Test fun coldLaunchTreatsUnexpiredBloomRunsTheSameInBothModes() = runBlocking {
        suspend fun coldLaunch(chaotic: Boolean) = run {
            val prefs = app.getSharedPreferences("f189-bloom-main", MODE_PRIVATE)
            val bloom = app.getSharedPreferences("f189-bloom-checkpoints", MODE_PRIVATE)
            check(prefs.edit().clear().commit() && bloom.edit().clear().commit())
            val stores = listOf("en", "ru").associateWith { ProgressStore(prefs, it, bloom) }
            fun scores() = stores.mapValues { (_, store) -> Tier.entries.map(store::bloomScores) }
            for ((language, store) in stores) {
                val engine = app.assets.readEngine(language)
                val run = BloomRun.start(engine, 104L, stamp.wall, Tier.HARD, chaotic).copy(score = 315)
                val prior = run.copy(seed = 103L, score = if (language == "en") 125 else 225, hp = 0.0, ended = stamp.wall)
                checkNotNull(store.saveBloom(BloomSave(prior, stamp), true, null))
                checkNotNull(store.saveBloom(BloomSave(run, stamp), false, null))
                check(store.bloom()?.run == run && run.advance(stamp.wall).ended == null)
            }
            val history = scores()
            ProgressStore.closeSession(prefs, bloom, "en") { stamp }
            val checkpoints = bloom.all.keys.filter { it.substringAfterLast(':') in setOf("bloom-run", "bloom-confirmed") }.toSortedSet()
            val after = scores()
            println("Bloom cold launch chaos=$chaotic: scores=$after, checkpoints=$checkpoints")
            Triple(history, after, checkpoints)
        }

        val normal = coldLaunch(false)
        assertEquals("D2 keeps the existing scores", normal.first, normal.second)
        assertEquals("D2 drops live checkpoints", emptySet<String>(), normal.third)
        assertEquals("Unexpired chaotic and normal runs have identical cold-launch outcomes", normal, coldLaunch(true))
    }
}
