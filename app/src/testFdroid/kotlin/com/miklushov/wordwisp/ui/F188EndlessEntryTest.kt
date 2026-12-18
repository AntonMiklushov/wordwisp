package com.miklushov.wordwisp.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.miklushov.wordwisp.ENDLESS_SALT_KEY
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w412dp-h900dp-port-notnight-mdpi")
class F188EndlessEntryTest {
    @Test fun unstartedNormalEn() = openFromHome("en", cachedChaos = false, started = false)
    @Test fun unstartedNormalRu() = openFromHome("ru", cachedChaos = false, started = false)
    @Test fun unstartedChaoticEn() = openFromHome("en", cachedChaos = true, started = false)
    @Test fun unstartedChaoticRu() = openFromHome("ru", cachedChaos = true, started = false)
    @Test fun startedNormalEn() = openFromHome("en", cachedChaos = false, started = true)
    @Test fun startedNormalRu() = openFromHome("ru", cachedChaos = false, started = true)
    @Test fun startedChaoticEn() = openFromHome("en", cachedChaos = true, started = true)
    @Test fun startedChaoticRu() = openFromHome("ru", cachedChaos = true, started = true)

    private fun openFromHome(language: String, cachedChaos: Boolean, started: Boolean) =
        runAndroidComposeUiTest<ComponentActivity> {
            val app = RuntimeEnvironment.getApplication()
            val tier = Tier.MEDIUM
            val salt = 777L
            val index = if (language == "en") 607 else 455
            val route = "endless:${tier.name}:$index"
            val prefix = if (language == "en") "" else "$language:"
            val prefs = app.getSharedPreferences("f188-endless", Context.MODE_PRIVATE)
            check(prefs.edit().clear().putBoolean("yo", false).currentTestInstall()
                .putString(LANGUAGE_KEY, language).putLong(ENDLESS_SALT_KEY, salt)
                .putInt("${prefix}index:${tier.name}", index).putBoolean("chaos", cachedChaos)
                .putBoolean("tutorial-done", true).putBoolean("tapMode", true)
                .putBoolean("sound", false).putBoolean("haptics", false).commit())
            val store = ProgressStore(prefs, language)
            val engine = app.assets.readEngine(language)
            val normal = engine.endless(tier, index, salt, chaotic = false)
            val chaotic = engine.endless(tier, index, salt, chaotic = true)
            check(normal.words.map { it.word }.toSet() != chaotic.words.map { it.word }.toSet())
            val cached = if (cachedChaos) chaotic else normal
            store.rememberLevel(route, cached, chaotic = cachedChaos)
            if (started) store.saveElapsed(route, 713L)

            setContent { App(prefs, { launchDate.plusDays(5) }, { 1796461200000L }, { 100L }, { 1 }) { Result.success(engine) } }
            await("home-screen")
            f101Tap("settings")
            f101Tap("setting:chaos")
            if (!cachedChaos) {
                await("chaos-confirm")
                f101Tap("chaos-on")
            }
            motionTag("setting:chaos").assert(
                SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState(!cachedChaos))
            )
            f101Tap("home")
            await("home-screen")
            check(store.activeRoute() == null && store.level(route) == cached)
            check(!prefs.contains("${prefix}progress:$route") && !prefs.contains("${prefix}result:$route"))
            check(prefs.contains("${prefix}elapsed:$route") == started)

            f101Tap("mode:endless")
            await("wheel")
            waitUntil("Endless board recorded", 10_000) { store.activeRoute() == route }

            val wheel = tagged("letter:").sortedBy { it.config[SemanticsProperties.TestTag] }
                .joinToString("") { it.labelText() }
            val cells = tagged("cell:").map { it.config[SemanticsProperties.TestTag] }.toSet()
            val normalCells = normal.cellTags()
            val chaoticCells = chaotic.cellTags()
            check(normal.wheel != chaotic.wheel || normalCells != chaoticCells)
            val shown = when {
                wheel == normal.wheel.uppercase() && cells == normalCells -> "normal"
                wheel == chaotic.wheel.uppercase() && cells == chaoticCells -> "chaotic"
                else -> "unknown (wheel $wheel, cells ${cells.sorted()})"
            }
            val saved = when (store.level(route)) {
                normal -> "normal"
                chaotic -> "chaotic"
                else -> "unknown"
            }
            val expectChaos = if (started) cachedChaos else !cachedChaos
            val expected = if (expectChaos) "chaotic" else "normal"
            assertEquals("$language Endless board", "shown=$expected, saved=$expected", "shown=$shown, saved=$saved")
        }

    private fun Level.cellTags() = words.flatMap { it.cells() }.map { "cell:${it.r}:${it.c}" }.toSet()

    private fun ComposeUiTest.tagged(prefix: String) = onAllNodes(
        SemanticsMatcher("tag starts with $prefix") {
            it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true
        },
        useUnmergedTree = true,
    ).fetchSemanticsNodes()

    private fun SemanticsNode.labelText(): String =
        config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("") { it.text } +
            children.joinToString("") { it.labelText() }

    private fun ComposeUiTest.await(tag: String) = waitUntil("visible $tag", 10_000) { motionTagExists(tag) }
}
