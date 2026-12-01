package com.miklushov.wordwisp.ui

import android.content.Context
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.miklushov.wordwisp.MainActivity
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

// Owner, 2026-11-30: "расцвет в русском языке все еще запустился на английском".
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w450dp-h1100dp-port-notnight-mdpi")
class F30PlayerTest {
    @Test fun russianFirstLaunchBloomIsCyrillic() = app {
        selectFirstLaunchLanguage("ru")
        assertCyrillicBloom("first launch")
    }

    @Test fun bloomAfterSwitchingFromEnglishIsCyrillic() = app {
        selectFirstLaunchLanguage("en")
        open("mode:bloom"); await("wheel")
        back()
        click("settings"); click("setting:language"); back()
        assertCyrillicBloom("after switching from English")
    }

    @Test @Config(qualifiers = "ru-rRU-w450dp-h1100dp-port-notnight-mdpi")
    fun russianPhoneBloomIsCyrillic() = app {
        selectFirstLaunchLanguage("ru")
        assertCyrillicBloom("on a Russian-locale phone")
    }

    @Test fun bloomAfterRestartIsCyrillic() = app {
        selectFirstLaunchLanguage("ru")
        await("home-screen")
        runOnUiThread { requireNotNull(activity).recreate() }
        waitForIdle()
        assertCyrillicBloom("after the activity restarts")
    }

    @Test @Config(qualifiers = "ru-rRU-w450dp-h1100dp-port-notnight-mdpi")
    fun englishGameOnRussianPhoneShowsEnglishUi() = app {
        selectFirstLaunchLanguage("en")
        await("home-screen"); waitForIdle()
        val texts = onAllNodes(SemanticsMatcher("any text") { it.config.getOrNull(SemanticsProperties.Text) != null }, useUnmergedTree = true)
            .fetchSemanticsNodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { t -> t.text } }
        val cyrillic = texts.filter { Regex("[А-Яа-яЁё]").containsMatchIn(it) && it != "Русский" }
        assertTrue("English game on a Russian phone shows Russian UI: $cyrillic", cyrillic.isEmpty())
    }

    private fun app(test: AndroidComposeUiTest<MainActivity>.() -> Unit) {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("wordwisp", Context.MODE_PRIVATE)
        check(prefs.edit().clear().putBoolean("sound", false).putBoolean("haptics", false).commit())
        check(RuntimeEnvironment.getApplication().getSharedPreferences("wordwisp-bloom", Context.MODE_PRIVATE).edit().clear().commit())
        SystemClock.setCurrentTimeMillis(LocalDate.of(2026, 11, 30).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
        runAndroidComposeUiTest<MainActivity> { test() }
    }

    private fun AndroidComposeUiTest<MainActivity>.assertCyrillicBloom(where: String) {
        open("mode:bloom"); await("wheel"); waitForIdle()
        val wheel = letters("letter:").joinToString("")
        assertTrue("Russian Bloom $where shows wheel '$wheel'", Regex("[А-Яа-яЁё]+").matches(wheel))
    }

    private fun AndroidComposeUiTest<MainActivity>.open(tag: String) { await(tag); waitForIdle(); motionTag(tag).performScrollTo().performClick(); waitForIdle() }
    private fun AndroidComposeUiTest<MainActivity>.click(tag: String) { await(tag); waitForIdle(); motionTag(tag).performClick(); waitForIdle() }
    private fun AndroidComposeUiTest<MainActivity>.back() {
        runOnUiThread { requireNotNull(activity).onBackPressedDispatcher.onBackPressed() }
        waitForIdle()
    }
    private fun ComposeUiTest.await(tag: String) =
        waitUntilAtLeastOneExists(hasTestTag(tag), timeoutMillis = 10_000, useUnmergedTree = true)
    private fun ComposeUiTest.letters(prefix: String) = onAllNodes(SemanticsMatcher("tags starting with $prefix") {
        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true
    }, useUnmergedTree = true).fetchSemanticsNodes().map { node ->
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("") { it.text }
    }
}
