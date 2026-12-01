package com.miklushov.wordwisp.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w360dp-h640dp-port-notnight-mdpi")
class F48BonusDismissFeedbackOracleTest {
    @Test fun dailyBonusListProvidesFeedbackOnDismissal() = checkDismissal(tutorial = false)

    @Test fun tutorialBonusListProvidesFeedbackOnDismissal() = checkDismissal(tutorial = true)

    private fun checkDismissal(tutorial: Boolean) = runAndroidComposeUiTest<ComponentActivity> {
        val host = requireNotNull(activity)
        val prefs = host.getSharedPreferences("f48-feedback", Context.MODE_PRIVATE)
        check(prefs.edit().putString(LANGUAGE_KEY, "en").commit())
        val en = host.assets.readEngine("en")
        val ru = host.assets.readEngine("ru")
        val beats = mutableListOf<Beat>()
        val record: (Beat, Int) -> Unit = { beat, _ -> beats.add(beat) }
        setContent {
            CompositionLocalProvider(LocalFeedback provides record) {
                App(prefs, { launchDate }) { lang -> Result.success(if (lang == "ru") ru else en) }
            }
        }

        if (tutorial) {
            touch("settings", scroll = true)
            touch("setting:howto", scroll = true)
        } else touch("daily", scroll = true)
        waitUntilAtLeastOneExists(hasTestTag("wheel"), useUnmergedTree = true)

        runOnIdle { beats.clear() }
        touch("bonus words")
        val title = onNodeWithText("Bonus words", useUnmergedTree = true).assertIsDisplayed()
        val opening = runOnIdle { beats.toList().also { beats.clear() } }
        assertTrue("Bonus-list opener should provide feedback", opening.isNotEmpty())
        title.performTouchInput { click() }
        title.assertDoesNotExist()
        val closing = runOnIdle { beats.toList() }
        assertTrue("Tapping the bonus list to close it should provide feedback. Open: $opening, close: $closing",
            closing.isNotEmpty())
    }

    private fun ComposeUiTest.touch(tag: String, scroll: Boolean = false) {
        waitUntilAtLeastOneExists(hasTestTag(tag), timeoutMillis = 10_000, useUnmergedTree = true)
        val node = onNodeWithTag(tag, useUnmergedTree = true)
        if (scroll) node.performScrollTo()
        node.performTouchInput { click() }
        waitForIdle()
    }
}
