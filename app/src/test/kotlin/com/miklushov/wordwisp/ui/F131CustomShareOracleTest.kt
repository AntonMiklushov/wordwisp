package com.miklushov.wordwisp.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.content.res.Configuration
import android.content.res.Resources
import android.net.Uri
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.R
import com.miklushov.wordwisp.engine.Cell
import com.miklushov.wordwisp.engine.CustomResult
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.ShareCode
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h900dp-port-notnight-mdpi")
class F131CustomShareOracleTest {
    private val url = "https://github.com/AntonMiklushov/wordwisp"
    private val shape = (0..3).flatMap { listOf(Cell(0, it), Cell(it, 0)) }.toSet()
    private val app get() = RuntimeEnvironment.getApplication()

    @Test fun englishResultShare() = resultShare("en")
    @Test fun russianResultShare() = resultShare("ru")
    @Test fun englishResultCodeShare() = codeShare("en", fromResult = true)
    @Test fun russianResultCodeShare() = codeShare("ru", fromResult = true)
    @Test fun englishEditorCodeShare() = codeShare("en", fromResult = false)
    @Test fun russianEditorCodeShare() = codeShare("ru", fromResult = false)

    @Test fun englishAboutLinkOpensBrowser() = about("en", browser = true)
    @Test fun russianAboutLinkOpensBrowser() = about("ru", browser = true)
    @Test fun englishAboutLinkShowsNoBrowserToast() = about("en", browser = false)
    @Test fun russianAboutLinkShowsNoBrowserToast() = about("ru", browser = false)

    @Test fun englishImportAcceptsWholeMessages() = importMessages("en")
    @Test fun russianImportAcceptsWholeMessages() = importMessages("ru")

    private fun resultShare(language: String) = custom(language, "result") { fixture ->
        val page = tag("result").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val actions = listOf("share", "share-code").map { name ->
            val action = tag(name)
            assertTrue("$language Custom result is missing the $name action", exists(name))
            action.assertIsDisplayed().assertHasClickAction().fetchSemanticsNode().boundsInRoot
        }
        val (result, code) = actions
        val bottomInset = with(density) { 24.dp.toPx() }
        assertTrue("$language shares must sit side by side in the bottom tile row: $actions within $page",
            !result.overlaps(code) && actions.all {
                it.left >= page.left && it.right <= page.right &&
                    it.center.y > page.center.y && it.bottom in (page.bottom - bottomInset)..page.bottom
            } && result.top < code.bottom && code.top < result.bottom)

        val message = share(tag("share"))
        assertShareInstructions(fixture, message)
        val squares = Regex("[🟨🟩]").findAll(message).map { it.value }.toList()
        assertEquals("$language first word was hinted and the others were unhinted: $message",
            listOf("🟨") + List(fixture.level.words.size - 1) { "🟩" }, squares)
        val n = fixture.level.words.size
        val fraction = Regex("(?<!\\d)$n\\s*/\\s*$n(?!\\d)")
        assertTrue("$language result must say $n/$n: $message", fraction.containsMatchIn(message))
        val counts = fraction.replace(message.replace(fixture.code, "").replace(expectedCustomShareUrl(), ""), "")
        for (count in listOf(1, 2)) {
            assertTrue("$language result must include the hint (1) and bonus (2) counts: $message",
                Regex("(?<!\\d)$count(?!\\d)").containsMatchIn(counts))
        }
    }

    private fun codeShare(language: String, fromResult: Boolean) =
        custom(language, if (fromResult) "result" else "editor") { fixture ->
            val action = tag("share-code")
            action.assertTextContains(fixture.label(R.string.share_code))
            val message = share(action)
            assertShareInstructions(fixture, message)
        }

    private fun assertShareInstructions(fixture: Fixture, message: String) {
        val expected = listOf(fixture.code, fixture.label(R.string.custom_grid), fixture.label(R.string.import_code), expectedCustomShareUrl())
        val missing = expected.filterNot { it in message }
        assertTrue("${fixture.language} share payload is missing $missing. ACTION_SEND EXTRA_TEXT was <$message>",
            missing.isEmpty())
    }

    private fun about(language: String, browser: Boolean) = runAndroidComposeUiTest<ComponentActivity> {
        val host = requireNotNull(activity)
        val prefs = preferences(host, language)
        ProgressStore(prefs, language).openBoard("about")
        val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        val pm = shadowOf(app.packageManager)
        if (browser) {
            @Suppress("DEPRECATION")
            pm.addResolveInfoForIntent(viewIntent, ResolveInfo().apply {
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
        lateinit var view: View
        setContent {
            view = LocalView.current
            App(engine, prefs, { launchDate })
        }
        await("about-screen")
        val link = onNodeWithText(url, useUnmergedTree = true).assertIsDisplayed()
        val linkText = hasText(url)
        val clickableLink = onAllNodes(hasClickAction() and (linkText or hasAnyAncestor(linkText) or
            hasAnyDescendant(linkText)), useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue("$language About URL text has no click action", clickableLink.isNotEmpty())
        runOnIdle { view.performHapticFeedback(-1) }
        val sourceTile = tag("source-code").fetchSemanticsNode().boundsInRoot
        assertFalse("The URL must be a separate target from Source code",
            sourceTile.overlaps(link.fetchSemanticsNode().boundsInRoot))
        link.performTouchInput { click() }
        waitForIdle()
        if (browser) {
            val started = android.nextStartedActivity
            assertEquals(Intent.ACTION_VIEW, started?.action)
            assertEquals(url, started?.dataString)
        } else {
            assertNull(android.nextStartedActivity)
            assertEquals(localized(host, language).getString(R.string.no_browser), ShadowToast.getTextOfLatestToast())
        }
        runOnIdle {
            assertNotEquals("$language About URL press must request haptic feedback",
                -1, shadowOf(view).lastHapticFeedbackPerformed())
        }
    }

    private fun importMessages(language: String) = runAndroidComposeUiTest<ComponentActivity> {
        val host = requireNotNull(activity)
        val fixture = fixture(host, language)
        val engine = host.assets.readEngine(language)
        val played = ConcurrentLinkedQueue<Pair<Level, String>>()
        val prefs = preferences(host, language)
        val store = ProgressStore(prefs, language)
        val resources = localized(host, language)
        setContent {
            CompositionLocalProvider(LocalResources provides resources) {
                CustomScreen(engine, { level, code -> played.add(level to code) },
                    Modifier, previewFill = true, store = store)
            }
        }
        val menu = fixture.label(R.string.custom_grid)
        val open = fixture.label(R.string.import_code)
        val code = fixture.code
        val instructions = if (language == "en") "Open $menu → $open and paste this message."
            else "Откройте «$menu» → «$open» и вставьте сообщение."
        val caption = if (language == "en") "Wordwisp grid code" else "Код сетки Wordwisp"
        val clipboard = host.getSystemService(ClipboardManager::class.java)
        fun paste(input: String) {
            val field = tag("code-input")
            field.performTextReplacement("")
            field.performTouchInput { click() }
            runOnIdle { clipboard.setPrimaryClip(ClipData.newPlainText("shared message", input)) }
            field.performSemanticsAction(SemanticsActions.PasteText) { assertTrue(it()) }
            tag("import").performClick()
            waitUntil(timeoutMillis = 10_000) { played.isNotEmpty() || exists("code-error") }
        }
        fun invalid(input: String) {
            paste(input)
            tag("code-error").assertIsDisplayed().assertTextEquals(fixture.label(R.string.invalid_code))
            assertTrue("$language invalid paste opened a grid: $input", played.isEmpty())
        }
        invalid("Wordwisp! $url")
        invalid("$caption: $code\n$instructions\nArchive: ${ShareCode.encode(shape, 1, language)}")
        paste(code)
        val bare = played.poll()
        assertEquals("$language bare code must open the exact grid", fixture.level to code, bare)
        val errors = mutableListOf<String>()
        for ((kind, input) in listOf(
            "code-share message" to "$caption: «$code»\n$instructions\n$url",
            "result-share message" to "$menu · Wordwisp\n🟨🟩 2/2\n$instructions ($code).\n$url",
            "message repeating the same code" to "$caption: $code\n$instructions ($code).\n$url",
        )) {
            paste(input)
            val actual = played.poll()
            if (actual != bare) {
                val error = if (exists("code-error")) tag("code-error").fetchSemanticsNode().config
                    .getOrNull(SemanticsProperties.Text)?.joinToString { it.text } else null
                errors += "$language $kind did not open the bare-code grid. Error: <$error>, opened: <$actual>"
            }
        }
        assertTrue(errors.joinToString("\n"), errors.isEmpty())
    }

    private fun custom(language: String, screen: String, check: ComposeUiTest.(Fixture) -> Unit) =
        runAndroidComposeUiTest<ComponentActivity> {
            val host = requireNotNull(activity)
            val fixture = fixture(host, language)
            val prefs = preferences(host, language)
            val store = ProgressStore(prefs, language)
            if (screen == "result") {
                val route = "custom:${fixture.code}"
                val words = fixture.level.words.map { it.cells().toSet() }
                val hinted = (words[0] - words[1]).first()
                val progress = GameProgress(shape, hinted = setOf(hinted),
                    bonus = if (language == "en") listOf("ARE", "TEA") else listOf("ТОК", "КОТ"))
                store.rememberLevel(route, fixture.level)
                store.saveProgress(route, progress, route, 10_000)
                store.finish(route, null, launchDate, progress, 10_000)
                store.openBoard(route)
            } else {
                store.saveEditorShape(shape)
                store.saveEditorFill(fixture.level to fixture.code)
                store.openBoard("custom")
            }
            val engine = host.assets.readEngine(language)
            setContent { App(engine, prefs, { launchDate }) }
            await(if (screen == "result") "result" else "custom-screen")
            check(fixture)
        }

    private fun fixture(host: Context, language: String): Fixture {
        val seed = 0
        val level = (host.assets.readEngine(language).custom(shape, seed) as CustomResult.Filled).level
        return Fixture(language, ShareCode.encode(shape, seed, language), level, localized(host, language))
    }

    private fun localized(host: Context, language: String) =
        host.createConfigurationContext(Configuration(host.resources.configuration).apply {
            setLocale(Locale.forLanguageTag(language))
        }).resources

    private fun preferences(host: Context, language: String) =
        host.getSharedPreferences("f131-$language", Context.MODE_PRIVATE).also {
            assertTrue(it.edit().clear().currentTestInstall().putString(LANGUAGE_KEY, language)
                .putBoolean("sound", false).putBoolean("haptics", true).commit())
        }

    private fun ComposeUiTest.tag(name: String) = onNodeWithTag(name, useUnmergedTree = true)
    private fun ComposeUiTest.exists(name: String) =
        onAllNodesWithTag(name, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.await(name: String) =
        waitUntilAtLeastOneExists(hasTestTag(name), timeoutMillis = 10_000, useUnmergedTree = true)

    private fun share(action: SemanticsNodeInteraction): String {
        action.assertIsDisplayed().assertHasClickAction().performClick()
        val chooser = requireNotNull(shadowOf(app).nextStartedActivity) { "Share must launch the Android chooser" }
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        @Suppress("DEPRECATION")
        val send = requireNotNull(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("text/plain", send.type)
        return requireNotNull(send.getStringExtra(Intent.EXTRA_TEXT))
    }

    private data class Fixture(
        val language: String, val code: String, val level: Level,
        val resources: Resources,
    ) {
        fun label(id: Int) = resources.getString(id)
    }
}
