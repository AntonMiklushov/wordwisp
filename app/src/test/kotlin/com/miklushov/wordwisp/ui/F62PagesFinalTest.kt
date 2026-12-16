package com.miklushov.wordwisp.ui

import com.miklushov.wordwisp.engine.Tier
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Insets
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.core.view.WindowCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.test.core.app.ActivityScenario
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.MainActivity
import com.miklushov.wordwisp.PROGRESS_PREFS
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import java.io.File
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.Shadows.shadowOf

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w320dp-h720dp-port-notnight-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F62PagesFinalTest {
    @Test fun retiredSettingsHelpersHaveNoDeadCode() {
        val app = listOf(File("."), File("app")).first { it.resolve("src/main/AndroidManifest.xml").isFile }
        val files = app.resolve("src/main/kotlin").walkTopDown().filter { it.extension == "kt" }.toList()
        val source = files.joinToString("\n") { it.readText() }
        val game = files.single { it.name == "GameScreen.kt" }.readText()
        val dead = listOf(
            "Toggle" to Regex("""\bToggle\s*\("""),
            "themeTitle" to Regex("""\bthemeTitle\s*\("""),
            "bottomAligned" to Regex("""\bbottomAligned\b"""),
        ).mapNotNull { (name, references) ->
            val uses = references.findAll(source).count()
            when {
                name == "bottomAligned" && uses == 2 -> name
                name != "bottomAligned" && uses == 1 -> name
                else -> null
            }
        }
        val lazyColumn = "LazyColumn"
        val unused = dead + listOf(lazyColumn).filter {
            Regex("""\bLazyColumn\b""").findAll(game).count() == 1 &&
                game.contains("import androidx.compose.foundation.lazy.LazyColumn")
        }
        assertTrue("AGENTS.md says to delete unused code. Unreferenced: $unused", unused.isEmpty())
    }

    @Test fun settingsCycleAndSurviveActivityRecreation() = runEmptyComposeUiTest {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)
        check(prefs.edit().clear().putString(LANGUAGE_KEY, "en").putBoolean("sound", false).commit())
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            click("settings")
            await("settings-screen")
            motionTag("setting:tapMode").assertIsOff()
            motionTag("setting:sound").assertIsOff()
            motionTag("setting:haptics").assertIsOn()
            for (name in listOf("tapMode", "sound", "haptics")) {
                click("setting:$name")
                click("setting:$name")
                click("setting:$name")
            }
            for (theme in listOf("Light", "Dark", "System", "Light")) {
                click("setting:theme")
                value("setting:theme", theme)
            }
            click("setting:language")
            value("setting:language", "Русский")
            click("setting:language")
            value("setting:language", "English")
            click("setting:language")
            scenario.recreate()
            await("settings-screen")
            value("setting:language", "Русский")
            value("setting:theme", "Светлая")
            motionTag("setting:tapMode").assertIsOn()
            motionTag("setting:sound").assertIsOn()
            motionTag("setting:haptics").assertIsOff()
            for ((tag, page, exit) in listOf(
                Triple("setting:howto", "tutorial-screen", "tutorial-close"),
                Triple("about", "about-screen", "home"),
                Triple("licences", "notices", "home"),
            )) {
                click(tag)
                await(page)
                click(exit)
                await("home-screen")
                click("settings")
            }
            click("home")
            await("home-screen")
        }
    }

    @Test fun archiveRefreshesAfterStartingAndSolvingADaily() {
        var date = launchDate.plusDays(2)
        app("en", "light", { date }) { engine, _ ->
            click("archive")
            archiveState(2, "Unplayed")
            archiveState(1, "Unplayed")
            click("archive:1")
            await("wheel")
            motionTag("hints-left").assertTextEquals("1")
            motionTrace(engine.daily(Tier.MEDIUM, 0).words.first().word)
            back()
            click("archive")
            archiveState(1, "Started")
            archiveState(2, "Unplayed")
            click("archive:1")
            await("wheel")
            for (word in engine.daily(Tier.MEDIUM, 0).words) {
                if (motionTagExists("result")) break
                motionTrace(word.word)
            }
            await("result")
            click("home")
            click("archive")
            archiveState(1, "Solved")
            archiveState(2, "Unplayed")
            click("home")
            click("daily")
            await("wheel")
            motionTrace(engine.daily(Tier.MEDIUM, 2).words.first().word)
            runOnIdle { date = date.plusDays(1) }
            back()
            click("archive")
            archiveState(3, "Started")
            archiveState(2, "Unplayed")
            archiveState(1, "Solved")
        }
    }

    @Test fun emptyArchiveIsCenteredAndReturnsHome() = app("en", "light", { launchDate }) { _, _ ->
        click("archive")
        val label = onNodeWithText("No past dailies").assertIsDisplayed().getUnclippedBoundsInRoot()
        val page = motionTag("archive-screen").getUnclippedBoundsInRoot()
        val title = onNodeWithText("Archive").getUnclippedBoundsInRoot()
        val home = motionTag("home").getUnclippedBoundsInRoot()
        assertEquals((page.left.value + page.right.value) / 2, (label.left.value + label.right.value) / 2, 1f)
        assertEquals((title.bottom.value + home.top.value) / 2, (label.top.value + label.bottom.value) / 2, 2f)
        motionTag("archive:1").assertDoesNotExist()
        click("home")
        await("home-screen")
    }

    @Test fun settingsExposeAndroidAccessibilityLabelsAndValues() = app("en", "light") { _, view ->
        click("settings")
        val violations = mutableListOf<String>()
        val childId = AccessibilityNodeInfo::class.java.getMethod("getChildId", Int::class.javaPrimitiveType)
        val virtualId = AccessibilityNodeInfo::class.java.getMethod("getVirtualDescendantId", Long::class.javaPrimitiveType)
        for ((tag, label, value) in listOf(
            Triple("tapMode", "Tap mode", "Off"),
            Triple("sound", "Sound", "Off"),
            Triple("haptics", "Haptics", "Off"),
            Triple("theme", "Theme", "Light"),
            Triple("language", "Game language", "English"),
        )) {
            val tile = onNodeWithTag("setting:$tag").performScrollTo().assertIsDisplayed()
            val id = tile.fetchSemanticsNode().id
            runOnIdle {
                val provider = view().accessibilityNodeProvider
                val node = requireNotNull(provider.createAccessibilityNodeInfo(id))
                val children = (0 until node.childCount).mapNotNull { index ->
                    val idForChild = childId.invoke(node, index) as Long
                    provider.createAccessibilityNodeInfo(virtualId.invoke(null, idForChild) as Int)
                }
                // TalkBack also reads visible, non-focusable label children of a clickable tile.
                val words = (listOf(node) + children.filter { it.isVisibleToUser && !it.isScreenReaderFocusable })
                    .flatMap { listOfNotNull(it.text, it.contentDescription) }.joinToString()
                if (!words.contains(label)) violations += "$tag label '$words' omits '$label'"
                if (node.stateDescription?.toString() != value) {
                    violations += "$tag state was '${node.stateDescription}', expected '$value'"
                }
                val roles = (listOf(node) + children).mapNotNull {
                    AccessibilityNodeInfoCompat.wrap(it).roleDescription
                }
                if (tag in listOf("tapMode", "sound", "haptics") &&
                    (!node.isCheckable || roles.none { it.toString().equals("switch", ignoreCase = true) })) {
                    violations += "$tag role descriptions $roles, checkable=${node.isCheckable}"
                }
                println("$tag label='$words' state='${node.stateDescription}' roles=$roles")
            }
        }
        assertTrue(violations.joinToString("\n"), violations.isEmpty())
    }

    @Test fun archiveAllowsFewerColumnsBelow320dpOfContent() = with320dpSideInset {
        click("archive")
        val page = motionTag("archive-screen").getUnclippedBoundsInRoot()
        assertEquals(312f, (page.right - page.left).value, 1f)
        val firstRow = motionTag("archive:6").getUnclippedBoundsInRoot().top
        val count = (3..6).count { motionTag("archive:$it").getUnclippedBoundsInRoot().top == firstRow }
        assertTrue("Archive first row has $count columns in 312dp of content", count in 1..3)
    }

    @Test fun settingsAllowsOneColumnBelow320dpOfContent() = with320dpSideInset {
        click("settings")
        val page = motionTag("settings-screen").getUnclippedBoundsInRoot()
        assertEquals(312f, (page.right - page.left).value, 1f)
        val first = motionTag("setting:tapMode").getUnclippedBoundsInRoot()
        val second = motionTag("setting:sound").getUnclippedBoundsInRoot()
        assertTrue("Tap mode and Sound overlap or are out of order in 312dp of content",
            (first.top == second.top && first.right <= second.left) || first.bottom <= second.top)
    }

    private fun with320dpSideInset(verify: ComposeUiTest.() -> Unit) {
        RuntimeEnvironment.setFontScale(1.3f)
        try {
            app("en", "light") { _, _ ->
                val host = requireNotNull(activity)
                runOnUiThread {
                    assertEquals(320, host.window.decorView.width)
                    assertEquals(1.3f, host.resources.configuration.fontScale, .001f)
                    host.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
                        .dispatchApplyWindowInsets(WindowInsets.Builder()
                            .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 8, 0))
                            .setVisible(WindowInsets.Type.navigationBars(), true)
                            .build())
                }
                verify()
            }
        } finally {
            RuntimeEnvironment.setFontScale(1f)
        }
    }

    @Test
    @Config(shadows = [HomeClickRequestShadow::class], instrumentedPackages = ["com.miklushov.wordwisp.ui"])
    fun languageAndTutorialPressesRequestSoundAndHaptics() {
        // App needs the dictionary for both languages after switching.
        app("en", "light", feedbackEnabled = true) { _, view ->
            click("settings")
            for (tag in listOf("setting:language", "setting:howto")) {
                val before = runOnIdle {
                    view().performHapticFeedback(-1)
                    HomeClickRequestShadow.requests
                }
                click(tag)
                runOnIdle {
                    assertTrue("$tag did not request a click", HomeClickRequestShadow.requests > before)
                    assertEquals("$tag haptic request", softTick, shadowOf(view()).lastHapticFeedbackPerformed())
                }
            }
            await("tutorial-screen")
        }
    }

    @Test fun pressesShrinkAndRebound() = app("en", "light") { _, _ ->
        for ((page, tag) in listOf("settings" to "setting:theme", "archive" to "archive:6")) {
            click(page)
            val tile = motionTag(tag).assertIsDisplayed()
            val resting = tile.fetchSemanticsNode().boundsInRoot.width
            mainClock.autoAdvance = false
            try {
                tile.performTouchInput { down(center) }
                mainClock.advanceTimeBy(300)
                assertTrue("$tag did not shrink on press", tile.fetchSemanticsNode().boundsInRoot.width < resting)
                tile.performTouchInput { cancel() }
                mainClock.advanceTimeBy(400)
                assertEquals("$tag did not rebound", resting, tile.fetchSemanticsNode().boundsInRoot.width, 1f)
            } finally {
                mainClock.autoAdvance = true
            }
            click("home")
        }
    }

    @Test fun render320dpPages() {
        val path = System.getenv("WORDWISP_F62_SHOTS")
        assumeNotNull(path)
        val destination = File(requireNotNull(path))
        check(destination.isDirectory || destination.mkdirs())
        try {
            for (scale in listOf(1f, 1.3f)) {
                RuntimeEnvironment.setFontScale(scale)
                for (language in listOf("en", "ru")) for (theme in listOf("light", "dark")) {
                    app(language, theme, mixArchive = true) { _, _ ->
                        val host = requireNotNull(activity)
                        runOnIdle { assertEquals(scale, host.resources.configuration.fontScale, .001f) }
                        for (page in listOf("settings", "archive")) {
                            click(page)
                            await("$page-screen")
                            val image = onRoot().captureToImage().asAndroidBitmap()
                            assertEquals(320, image.width)
                            assertEquals(720, image.height)
                            val target = destination.resolve("$page-$language-$theme-320dp-${scale}x.png")
                            target.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                            println("PNG ${target.absolutePath}")
                            click("home")
                        }
                    }
                }
            }
        } finally {
            RuntimeEnvironment.setFontScale(1f)
        }
    }

    private fun app(
        language: String, theme: String, today: () -> LocalDate = { launchDate.plusDays(6) },
        mixArchive: Boolean = false, feedbackEnabled: Boolean = false,
        verify: AndroidComposeUiTest<ComponentActivity>.(Engine, () -> View) -> Unit,
    ) = runAndroidComposeUiTest<ComponentActivity> {
        val host = requireNotNull(activity)
        runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
        val prefs = host.getSharedPreferences("f62", Context.MODE_PRIVATE)
        check(prefs.edit().clear().putString(LANGUAGE_KEY, language).commit())
        val store = ProgressStore(prefs, language)
        store.saveSettings(GameSettings(sound = feedbackEnabled, haptics = feedbackEnabled, theme = theme))
        if (mixArchive) {
            for (day in listOf(5, 4, 2, 0)) store.markPlayed(day)
            for (day in listOf(5, 0)) store.finish("daily:$day", null, today(), GameProgress(emptySet()), 60_000)
        }
        val engines = if (feedbackEnabled) listOf("en", "ru").associateWith(host.assets::readEngine)
            else mapOf(language to host.assets.readEngine(language))
        lateinit var view: View
        setContent {
            val currentView = LocalView.current
            SideEffect { view = currentView }
            App(prefs, today) { Result.success(engines.getValue(it)) }
        }
        await("home-screen")
        verify(engines.getValue(language)) { view }
    }

    private fun ComposeUiTest.click(tag: String) {
        await(tag)
        if (tag in listOf("settings", "archive", "setting:language", "about", "licences", "setting:howto")) {
            motionTag(tag).performScrollTo()
        }
        motionTag(tag).assertIsDisplayed().performTouchInput { click() }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.back() {
        runOnUiThread { requireNotNull(activity).onBackPressedDispatcher.onBackPressed() }
        await("home-screen")
    }

    private fun ComposeUiTest.await(tag: String) {
        waitUntilAtLeastOneExists(hasTestTag(tag), timeoutMillis = 8_000, useUnmergedTree = true)
        waitForIdle()
    }

    private fun ComposeUiTest.value(tag: String, value: String) =
        onNode(hasAnyAncestor(hasTestTag(tag)) and hasText(value), useUnmergedTree = true).assertExists()

    private fun ComposeUiTest.archiveState(number: Int, state: String) {
        await("archive:$number")
        onNodeWithTag("archive:$number").assertIsDisplayed().assertTextContains(state)
    }
}
