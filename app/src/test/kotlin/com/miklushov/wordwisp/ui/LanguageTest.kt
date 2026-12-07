package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import androidx.activity.ComponentActivity
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.BuildConfig
import com.miklushov.wordwisp.ENDLESS_SALT_KEY
import com.miklushov.wordwisp.gameLanguage
import com.miklushov.wordwisp.readEngine
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Tier
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w450dp-h1100dp-port-notnight-mdpi")
class LanguageTest {
    private val endlessSalt = 1L
    private val monday = LocalDate.of(2026, 11, 30)
    private val latin = Regex("\\p{IsLatin}")
    private val cyrillic = Regex("\\p{IsCyrillic}")
    // The wordmark, the owner's tagline and the licence identifier stay in Latin script by design.
    private val wordmark = Regex("\\bwordwisp\\b|\\bthe clean one\\b|\\bGPL-3\\.0\\b", RegexOption.IGNORE_CASE)
    private val textNode = SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)

    @Test fun o1FreshPickerPersistsAndLegacyProgressDefaultsToEnglish() {
        val failures = mutableListOf<String>()
        withApp { app ->
            val options = mapOf("lang:en" to "English", "lang:ru" to "Русский")
            fun checkPicker() {
                if (exists("home-screen")) failures += "Fresh install showed home before a language choice"
                for ((name, label) in options) {
                    if (!exists(name)) failures += "Missing first-launch option $name ('$label')"
                    else {
                        tag(name).assertIsDisplayed().assertHasClickAction()
                        assertEquals(listOf(label), texts(name))
                    }
                }
                if (options.keys.all { exists(it) }) {
                    assertEquals("Picker must be the only interactive screen before choosing",
                        options.values.toSet(), onAllNodes(hasClickAction()).fetchSemanticsNodes()
                            .map { it.texts.joinToString(" ") }.toSet())
                }
            }
            checkPicker()
            if (options.keys.all { exists(it) }) {
                back()
                checkPicker()
                click("lang:ru")
                closeTutorial()
                assertRussianHome()
                app.restart()
                assertRussianHome()
                tag("lang:en").assertDoesNotExist()
                tag("lang:ru").assertDoesNotExist()
            }
        }
        withApp(seed = { it.putInt("index:EASY", 3) }) {
            tag("lang:en").assertDoesNotExist()
            tag("lang:ru").assertDoesNotExist()
            assertTrue("Legacy progress should open English home", "Settings" in texts("settings"))
            assertTrue("Legacy Endless progress should survive", texts(f101Route("tier:EASY")).any { number(4).containsMatchIn(it) })
        }
        assertTrue(failures.distinct().joinToString("; "), failures.isEmpty())
    }

    @Test fun o2RussianScreensHaveNoLatinUiText() = withApp(date = monday.plusDays(1)) { app ->
        selectIfOffered("ru")
        val leaks = linkedMapOf<String, List<String>>()
        fun inspect(page: String, name: String, level: Level? = null, longest: String = "", letters: String = level?.wheel.orEmpty()) {
            await(name)
            val visibleText = textNodes().flatMap { node ->
                val tag = generateSequence(node) { it.parent }.mapNotNull { it.tag }.firstOrNull()
                node.texts.map { text ->
                    when {
                        (tag?.startsWith("letter:") == true || tag?.startsWith("cell:") == true) &&
                            text.length == 1 && letters.contains(text, ignoreCase = true) -> ""
                        level?.words?.any { it.word.equals(text, ignoreCase = true) } == true -> ""
                        longest.isNotEmpty() -> text.replace(Regex("\\b${Regex.escape(longest)}\\b", RegexOption.IGNORE_CASE), "")
                        else -> text
                    }
                }
            }
            assertTrue("$page should expose Text semantics", visibleText.any { it.isNotBlank() })
            // Director ruling 2026-12-01: the About source-code URL is an address, not UI copy.
            val sourceUrl = "https://github.com/AntonMiklushov/wordwisp"
            val playSettings = BuildConfig.FLAVOR == "play" && page == "settings"
            val bad = visibleText.distinct().filter {
                !(playSettings && it == "Недоступно в версии из Google Play") &&
                    latin.containsMatchIn(it.replace(sourceUrl, "").replace(wordmark, ""))
            }
            if (bad.isNotEmpty()) leaks[page] = bad
        }

        inspect("home", "home-screen")
        click("settings")
        inspect("settings", "settings-screen")
        click("about")
        inspect("about", "about-screen")
        home()
        click("stats")
        inspect("stats", "stats-screen")
        home()
        click("archive")
        inspect("archive", "archive-screen")
        home()
        click(f101Route("mode:custom"))
        inspect("Custom grid", "custom-screen")
        click("import")
        inspect("Custom grid error", "code-error")
        home()
        val start = startBloom(app)
        inspect("Bloom puzzle", "hp", letters = start.stage.wheel)
        val end = finishBloom(app, start, 1)
        inspect("Bloom result", "bloom-result", longest = end.longest)
        home()
        click("daily")
        val daily = app.engine.daily(Tier.MEDIUM, 1)
        inspect("Daily puzzle", "wheel", daily)
        solve(daily)
        inspect("Daily result", "result", daily)
        assertTrue("Latin UI text ${leaks.entries.joinToString { "${it.key}=${it.value}" }}", leaks.isEmpty())
    }

    @Test fun o3RussianCountsInflectOnResultsAndShares() = withApp { app ->
        selectIfOffered("ru")
        val failures = mutableListOf<String>()
        val words = mapOf(1 to "слово", 2 to "слова", 5 to "слов")
        val days = mapOf(1 to "день", 2 to "дня", 5 to "дней")
        val dayCount = Regex("(?<![\\d#])\\d+\\s+(?:день|дн\\p{L}+)(?!\\p{L})", RegexOption.IGNORE_CASE)
        fun expect(label: String, text: String, n: Int, form: String) {
            if (!Regex("(?<!\\d)$n\\s+${Regex.escape(form)}(?!\\p{L})", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
                failures += "$label expected '$n $form' in '${text.replace('\n', ' ')}'"
            }
        }
        for (day in 1..5) {
            runOnIdle { app.today.value = monday.plusDays(day - 1L) }
            click("daily")
            await("wheel")
            // Owner decision 2026-12-02: a Daily has no hints.
            assertFalse("A Daily must not offer a hint", exists("hint"))
            solve(app.engine.daily(Tier.MEDIUM, day - 1))
            if (day in days) {
                for ((where, text) in listOf("Daily result" to texts("result").joinToString(" "), "Daily share" to share())) {
                    if (dayCount.containsMatchIn(text)) {
                        expect(where, text, day, days.getValue(day))
                    }
                }
            }
            home()
        }
        for ((n, form) in words) {
            finishBloom(app, startBloom(app), n)
            expect("Bloom result", texts("bloom-result").joinToString(" "), n, form)
            expect("Bloom share", share(), n, form)
            home()
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun o4SettingsSwitchAnimatesInPlaceAndPersists() = withApp { app ->
        selectIfOffered("en")
        click("settings")
        await("settings-screen")
        assertTrue("Settings is missing setting:language", exists("setting:language"))
        tag("setting:language").assertIsDisplayed()
        val host = activity
        val frames = mutableSetOf<List<Triple<String, Float, Offset>>>()
        fun frame() = textNodes()
            .filter { node ->
                val ancestors = generateSequence(node) { it.parent }.mapNotNull { it.tag }.toList()
                ancestors.any { it == "settings-screen" || it == "home-screen" } &&
                    ancestors.none { it == "setting:language" || it.startsWith("lang:") }
            }
            .flatMap { node ->
                val (alpha, position) = runOnUiThread { node.computeEffectiveAlpha() to node.positionInRoot }
                node.texts.filter { alpha > 0f && it !in listOf("English", "Русский") }
                    .map { Triple(it, alpha, position) }
            }

        frames += frame()
        mainClock.autoAdvance = false
        try {
            var selected = selectIfOffered("ru")
            if (!selected) click("setting:language")
            repeat(36) {
                mainClock.advanceTimeByFrame()
                if (!selected) selected = selectIfOffered("ru")
                if (selected || !languageChoiceExists("en")) frames += frame()
            }
        } finally {
            mainClock.autoAdvance = true
        }
        waitForIdle()
        assertSame("Language switch recreated the activity", host, activity)
        val after = frame().map { it.first }
        assertTrue("Language switch did not replace the English screen: $after",
            after.any(cyrillic::containsMatchIn) && after.none { it == "Settings" })
        val movingLabel = frames.flatten().groupBy { it.first }.values.any { it.toSet().size >= 3 }
        assertTrue("Expected the language change to animate the screen text across at least three frames", movingLabel)
        app.restart()
        assertRussianHome()
        tag("lang:ru").assertDoesNotExist()
    }

    @Test fun o5ProgressAndScoresAreIsolatedInBothDirections() = withApp(
        date = monday.plusDays(1),
        seed = {
            it.putInt("index:EASY", 3)
                .putStringSet("daily:played", setOf("0"))
                .putStringSet("daily:completed", setOf("0"))
                .putStringSet("daily:clean", setOf("0"))
                .putString("result:daily:0", "[31,1]")
                .putString("bloom-top", """[[925,"2026-11-30"]]""")
        },
    ) { app ->
        assertHomeProgress("English legacy", 4, 1, 925, Tier.MEDIUM)
        val englishHistory = stats()
        switchFromHome("ru")
        assertHomeProgress("Russian before play", 1, 0)
        val emptyHistory = stats()
        val counts = emptyHistory.mapNotNull(String::toIntOrNull)
        assertTrue("Russian stats must start at zero: $emptyHistory", counts.isNotEmpty() && counts.all { it == 0 })

        click(f101Route("tier:EASY"))
        solve(app.engine.endless(Tier.EASY, 0, endlessSalt))
        click("next")
        await("wheel")
        home()
        click("daily")
        solve(app.engine.daily(Tier.EASY, 1))
        home()
        val russianScore = finishBloom(app, startBloom(app), 1).score
        home()
        assertHomeProgress("Russian after play", 2, 1, russianScore)
        val russianHistory = stats()
        assertNotEquals("Russian Daily stats did not record its solve", emptyHistory, russianHistory)

        assertTrue("Could not switch back to English", switchFromHome("en"))
        assertHomeProgress("English restored", 4, 1, 925, Tier.MEDIUM)
        assertEquals("Russian Daily progress leaked into English stats", englishHistory, stats())
        click("archive")
        click("archive:1")
        await("result")
        home()
        click("daily")
        await("wheel")
        tag("result").assertDoesNotExist()
        home()

        assertTrue("Could not switch back to Russian", switchFromHome("ru"))
        assertHomeProgress("Russian restored", 2, 1, russianScore)
        assertEquals("Russian stats were lost after switching back", russianHistory, stats())
        click("daily")
        await("result")
        home()
        click("archive")
        click("archive:1")
        await("wheel")
        tag("result").assertDoesNotExist()
    }

    @Test fun o6DailyAndBloomSharePayloadsUseTheUiLanguage() = withApp { app ->
        selectIfOffered("en")
        val failures = mutableListOf<String>()
        for (language in listOf("en", "ru")) {
            if (language == "ru") switchFromHome(language)
            click("daily")
            solve(app.engine.daily(Tier.MEDIUM, 0))
            val daily = share()
            home()
            finishBloom(app, startBloom(app), 1)
            val bloom = share()
            home()
            for ((mode, payload) in mapOf("Daily" to daily, "Bloom" to bloom)) {
                val copy = payload.replace(wordmark, "")
                val localized = if (language == "ru") cyrillic.containsMatchIn(copy) && !latin.containsMatchIn(copy)
                    else latin.containsMatchIn(copy) && !cyrillic.containsMatchIn(copy)
                if (!localized) failures += "$mode $language share was '${payload.replace('\n', ' ')}'"
            }
        }
        assertTrue(failures.joinToString("; "), failures.isEmpty())
    }

    private class Session(
        private val selectedEngine: () -> Engine, val today: MutableState<LocalDate>,
        val clock: MutableState<Long>, val restart: () -> Unit,
    ) {
        val engine get() = selectedEngine()
    }

    private fun withApp(
        date: LocalDate = monday,
        seed: (SharedPreferences.Editor) -> Unit = {},
        test: AndroidComposeUiTest<ComponentActivity>.(Session) -> Unit,
    ) = runAndroidComposeUiTest<ComponentActivity> {
        val host = requireNotNull(activity)
        runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
        val prefs: SharedPreferences = host.getSharedPreferences("language-oracle", Context.MODE_PRIVATE)
        check(prefs.edit().clear().commit())
        val engines = listOf("en", "ru").associateWith(host.assets::readEngine)
        val mounted = mutableStateOf(true)
        val today = mutableStateOf(date)
        val clock = mutableStateOf(1_800_000_000_000L)
        val session = Session({ engines.getValue(prefs.gameLanguage() ?: "en") }, today, clock) {
            runOnIdle { mounted.value = false }
            waitForIdle()
            runOnIdle { mounted.value = true }
            waitForIdle()
        }
        check(prefs.edit().putLong(ENDLESS_SALT_KEY, endlessSalt).also(seed).commit())
        setContent {
            if (mounted.value) App(prefs, today = { today.value }, now = { clock.value }, monotonic = { clock.value }) {
                Result.success(engines.getValue(it))
            }
        }
        test(session)
    }

    private fun ComposeUiTest.tag(name: String) = onNodeWithTag(name, useUnmergedTree = true)
    private fun ComposeUiTest.exists(name: String) =
        onAllNodes(hasTestTag(name), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.await(name: String) =
        waitUntilAtLeastOneExists(hasTestTag(name), timeoutMillis = 5_000, useUnmergedTree = true)
    private fun ComposeUiTest.click(name: String) {
        await(name)
        tag(name).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.textNodes() = onAllNodes(textNode, useUnmergedTree = true).fetchSemanticsNodes()
    private val SemanticsNode.tag get() = config.getOrNull(SemanticsProperties.TestTag)
    private val SemanticsNode.texts get() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    private fun SemanticsNode.allTexts(): List<String> = texts + children.flatMap { it.allTexts() }
    private fun ComposeUiTest.texts(name: String) = tag(name).fetchSemanticsNode().allTexts()

    private fun ComposeUiTest.languageChoice(code: String) = onAllNodes(hasClickAction() and
        (hasTestTag("lang:$code") or hasText(if (code == "en") "English" else "Русский")))
    private fun ComposeUiTest.languageChoiceExists(code: String) = languageChoice(code).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.selectIfOffered(code: String): Boolean {
        if (exists("lang:$code")) click("lang:$code")
        else if (languageChoiceExists(code)) languageChoice(code).onFirst().performClick()
        else return false
        closeTutorial()
        return true
    }

    private fun AndroidComposeUiTest<ComponentActivity>.back() {
        runOnUiThread { requireNotNull(activity).onBackPressedDispatcher.onBackPressed() }
        waitForIdle()
    }
    private fun AndroidComposeUiTest<ComponentActivity>.home() {
        back()
        await("home-screen")
        waitForIdle()
    }
    private fun AndroidComposeUiTest<ComponentActivity>.switchFromHome(code: String): Boolean {
        click("settings")
        val found = exists("setting:language")
        if (found && !selectIfOffered(code)) {
            click("setting:language")
            selectIfOffered(code)
        }
        if (!exists("home-screen")) home()
        return found
    }
    private fun ComposeUiTest.assertRussianHome() {
        await("home-screen")
        val labels = texts("settings")
        assertTrue("Expected Russian home settings label, got $labels",
            labels.any(cyrillic::containsMatchIn) && labels.none(latin::containsMatchIn))
    }

    private fun ComposeUiTest.assertHomeProgress(label: String, next: Int, streak: Int, best: Int? = null, bloomTier: Tier = Tier.EASY) {
        val levelText = texts(f101Route("tier:EASY"))
        val streakText = texts("streak")
        // The level row reads on Easy; the Bloom best belongs to the tier it was played in (the legacy score is Medium).
        f101SelectTier(bloomTier)
        val bloom = texts("mode:bloom")
        f101SelectTier(Tier.EASY) // later steps solve the Easy Daily and archive on this stop
        val scores = bloom.flatMap { Regex("\\d+").findAll(it).map { match -> match.value.toInt() }.toList() }
        assertTrue("$label expected Endless #$next, streak $streak, Bloom best $best. " +
            "Actual $levelText, $streakText, $bloom",
            levelText.any { number(next).containsMatchIn(it) } &&
                streakText.any { number(streak).containsMatchIn(it) } &&
                scores.filter { it > 0 } == listOfNotNull(best))
    }
    private fun number(n: Int) = Regex("(?<!\\d)$n(?!\\d)")

    private fun AndroidComposeUiTest<ComponentActivity>.stats(): List<String> {
        click("stats")
        await("stats-screen")
        val result = texts("stats-screen")
        home()
        return result
    }

    private fun AndroidComposeUiTest<ComponentActivity>.share(): String {
        click("share")
        val chooser = requireNotNull(shadowOf(requireNotNull(activity)).nextStartedActivity)
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        @Suppress("DEPRECATION")
        val send = requireNotNull(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
        assertEquals(Intent.ACTION_SEND, send.action)
        return requireNotNull(send.getStringExtra(Intent.EXTRA_TEXT))
    }

    private fun ComposeUiTest.startBloom(app: Session): BloomRun {
        click("mode:bloom")
        await("wheel")
        // The app starts its run at the slider's saved tier.
        val saved = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
            .getSharedPreferences("language-oracle", android.content.Context.MODE_PRIVATE).getString("difficulty", null)
        return BloomRun.start(app.engine, app.clock.value, app.clock.value, Tier.entries.firstOrNull { it.name == saved } ?: Tier.MEDIUM)
    }

    private fun ComposeUiTest.finishBloom(app: Session, start: BloomRun, words: Int): BloomRun {
        var run = start
        repeat(words) {
            val word = run.stage.words.withIndex().first { it.index !in run.solved }.value.word
            drag(word, run.stage.wheel.length)
            run = run.submit(app.engine, word, app.clock.value).first
            val expectedScore = run.score.toString()
            waitUntil(timeoutMillis = 5_000) { expectedScore in texts("score") }
        }
        assertEquals("Bloom fixture word count", words, run.words)
        runOnIdle { app.clock.value += run.msUntilEmpty() + 1_000 }
        mainClock.advanceTimeBy(1_000)
        await("bloom-result")
        return run
    }

    private fun ComposeUiTest.solve(level: Level) {
        waitUntilAtLeastOneExists(hasTestTag("wheel") or hasTestTag("result"),
            timeoutMillis = 5_000, useUnmergedTree = true)
        if (!exists("result")) {
            for (word in level.words) {
                if (exists("result")) break
                if (word.cells().any { texts("cell:${it.r}:${it.c}").all(String::isBlank) }) {
                    drag(word.word, level.wheel.length)
                }
            }
        }
        await("result")
    }

    private fun ComposeUiTest.drag(word: String, size: Int) {
        val wheel = tag("wheel")
        val origin = wheel.fetchSemanticsNode().boundsInRoot.topLeft
        val slots = (0 until size).toMutableList()
        val centres = word.uppercase().map { letter ->
            val index = slots.first { texts("letter:$it") == listOf(letter.toString()) }
            slots.remove(index)
            tag("letter:$index").fetchSemanticsNode().boundsInRoot.center - origin
        }
        wheel.performTouchInput {
            down(centres.first())
            for ((from, to) in centres.zipWithNext()) {
                for (i in 1..4) moveTo(lerp(from, center, i / 4f))
                for (i in 1..4) moveTo(lerp(center, to, i / 4f))
            }
            up()
        }
        waitForIdle()
    }
}
