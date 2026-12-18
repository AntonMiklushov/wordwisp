package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
class AboutSourceOracleTest {
    private val url = "https://github.com/AntonMiklushov/wordwisp"

    @Test fun sourceCodeOpensTheRepository() = checkSource("en", "Source code", browser = true)

    @Test fun sourceCodeIsSafeWithoutABrowser() = checkSource("ru", "Исходный код", browser = false)

    private fun checkSource(language: String, title: String, browser: Boolean) = runAndroidComposeUiTest<ComponentActivity> {
        val host = requireNotNull(activity)
        val app = RuntimeEnvironment.getApplication()
        val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        if (browser) {
            shadowOf(app.packageManager).addResolveInfoForIntent(viewIntent, ResolveInfo().apply {
                activityInfo = ActivityInfo().apply {
                    packageName = "test.browser"
                    name = "test.browser.MainActivity"
                    exported = true
                }
            })
            assertNotNull(viewIntent.resolveActivity(app.packageManager))
        } else assertNull(viewIntent.resolveActivity(app.packageManager))
        val android = shadowOf(app)
        android.checkActivities(true)

        val engine = host.assets.readEngine(language)
        val prefs = host.getSharedPreferences("about-source-oracle", Context.MODE_PRIVATE)
        check(prefs.edit().putBoolean("yo", false).currentTestInstall().putString("game-language", language).commit())
        ProgressStore(prefs, language).openBoard("about")
        setContent { App(engine, prefs, today = { launchDate }) }
        waitUntilAtLeastOneExists(hasTestTag("about-screen"), useUnmergedTree = true)
        val button = onNodeWithTag("source-code", useUnmergedTree = true).assertIsDisplayed().assertTextContains(title)
        onNodeWithText(url, useUnmergedTree = true).assertIsDisplayed()
        button.performClick()
        waitForIdle()
        if (browser) {
            val started = requireNotNull(android.nextStartedActivity)
            assertEquals(Intent.ACTION_VIEW, started.action)
            assertEquals(url, started.dataString)
        } else onNodeWithTag("about-screen", useUnmergedTree = true).assertIsDisplayed()
    }
}
