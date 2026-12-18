package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.R
import com.miklushov.wordwisp.engine.Cell
import com.miklushov.wordwisp.engine.CustomResult
import com.miklushov.wordwisp.engine.ShareCode
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class F132ResultShareOracleTest {
    @Test
    @Config(qualifiers = "w360dp-h640dp-port-notnight-mdpi")
    fun english360ActionsStayReachable() = solved("en", check = ::checkActions)

    @Test
    @Config(qualifiers = "w360dp-h640dp-port-notnight-mdpi")
    fun russian360ActionsStayReachable() = solved("ru", check = ::checkActions)

    @Test
    @Config(qualifiers = "w390dp-h844dp-port-notnight-mdpi")
    fun english390ActionsStayReachable() = solved("en", check = ::checkActions)

    @Test
    @Config(qualifiers = "w390dp-h844dp-port-notnight-mdpi")
    fun russian390ActionsStayReachable() = solved("ru", check = ::checkActions)

    @Test
    @Config(qualifiers = "w390dp-h844dp-port-notnight-mdpi")
    fun unhintedCustomResultSharesZeroHints() = solved("en") { ui ->
        ui.onNodeWithTag("share", useUnmergedTree = true).performClick()
        val chooser = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        @Suppress("DEPRECATION")
        val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        val text = send.getStringExtra(Intent.EXTRA_TEXT)!!
        assertTrue("Result must report zero hints. Chooser text was <$text>", "0 hints" in text)
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-port-notnight-mdpi")
    fun senderCanPlaySavedRussianGridWithLegacyEnglishCode() = solved("ru", legacy = true) { ui ->
        ui.onNodeWithTag("game", useUnmergedTree = true).assertIsDisplayed()
    }

    private fun checkActions(ui: ComposeUiTest) {
        val page = ui.onNodeWithTag("result", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val buttons = listOf("home", "share", "share-code").map { tag ->
            val action = ui.onNodeWithTag(tag, useUnmergedTree = true).assertIsDisplayed().assertHasClickAction()
            val results = mutableListOf<TextLayoutResult>()
            action.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(results)) }
            val layout = results.single()
            val text = layout.layoutInput.text.text
            assertFalse("$tag overflows at $page", layout.hasVisualOverflow)
            for (line in 1 until layout.lineCount) {
                val start = layout.getLineStart(line)
                assertTrue("$tag wraps inside a word: $text", text[start - 1].isWhitespace() || text[start].isWhitespace())
            }
            action.fetchSemanticsNode().boundsInRoot.also {
                assertTrue("$tag outside thumb zone: $it in $page",
                    it.top >= page.top + page.height * .55f && it.bottom <= page.bottom)
            }
        }
        assertTrue("Expected one bottom row, got $buttons", buttons.all { it.top == buttons.first().top })
    }

    private fun solved(language: String, legacy: Boolean = false, check: (ComposeUiTest) -> Unit) =
        runAndroidComposeUiTest<ComponentActivity> {
            val activity = requireNotNull(activity)
            val prefs = activity.getSharedPreferences("f132", Context.MODE_PRIVATE)
            assertTrue(prefs.edit().clear().putBoolean("yo", false).currentTestInstall().putString(LANGUAGE_KEY, language)
                .putBoolean("sound", false).commit())
            val engine = activity.assets.readEngine(language)
            val shape = (0..3).flatMap { listOf(Cell(0, it), Cell(it, 0)) }.toSet()
            val level = (engine.custom(shape, 0) as CustomResult.Filled).level
            val code = ShareCode.encode(shape, 0, if (legacy) "en" else language)
            val route = "custom:$code"
            val store = ProgressStore(prefs, language)
            store.rememberLevel(route, level)
            if (!legacy) store.finish(route, null, launchDate, GameProgress(shape), 10_000)
            store.openBoard(route)
            setContent { App(engine, prefs, { launchDate }) }
            waitUntilAtLeastOneExists(hasTestTag(if (legacy) "game" else "result"),
                timeoutMillis = 10_000, useUnmergedTree = true)
            check(this)
        }
}
