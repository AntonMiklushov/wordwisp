package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.*
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.engine.Cell
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.ShareCode
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
import java.io.File
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.w3c.dom.Element

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
class F6PlayerTest {
    @Test fun coldLaunchReturnsToTheActiveEndlessBoard() = withApp { session ->
        open("tier:EASY", "game")
        tag("hint").performClick()
        assertTrue("Fixture should save at least one visible letter", shownCells() > 0)
        session.remount()
        assertTrue("Cold launch sent the player to Home instead of resuming the active board", exists("game"))
    }

    @Test fun previewSolveDoesNotConsumeLaunchDayStreak() = withApp(launch.minusDays(1)) { session ->
        open("daily", "game")
        finishWithHints()
        session.date = launch
        tag("home").performClick()
        tag("daily").performClick()
        waitUntil(timeoutMillis = 5_000) { exists("game") || exists("result") }
        if (exists("game")) finishWithHints()
        tag("home").performClick()
        assertEquals("The launch-day puzzle must still be eligible for a streak", "Streak 1", tag("streak").text())
    }

    @Test fun finalInputBeforeMidnightGetsCreditEvenIfTheResultRendersAfterMidnight() = withApp { session ->
        open("daily", "game")
        val total = session.engine.daily(0).words.flatMap { it.cells() }.toSet().size
        while (shownCells() < total - 1) tag("hint").performClick()
        val lastHint = checkNotNull(tag("hint").fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        runOnIdle {
            lastHint()
            session.date = launch.plusDays(1)
        }
        await("result")
        tag("home").performClick()
        assertEquals("Completion uses the local date of the last accepted input", "Streak 1", tag("streak").text())
    }

    @Test fun anArchiveSolveCountsInStatsButDoesNotExtendTheStreak() = withApp(launch.plusDays(1)) {
        open("archive", "archive-screen")
        open("archive:1", "game")
        finishWithHints()
        tag("home").performClick()
        open("stats", "stats-screen")
        for ((id, value) in mapOf("played" to "1", "completed" to "1", "streak" to "0")) {
            onNode(hasText(value) and hasAnyAncestor(hasTestTag("stats-tile:$id")), useUnmergedTree = true).assertExists()
        }
        val times = tag("stats-chart:time").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
        assertTrue("Archive solves should appear in the solve-time distribution: $times", "<1: 1," in times)
    }

    @Test fun customCodeSpellingVariantsResumeTheSamePuzzle() = withApp { session ->
        val code = ShareCode.encode((0..3).mapTo(mutableSetOf()) { Cell(0, it) }, 17)
        fun import(text: String) {
            tag("mode:custom").performClick()
            tag("code-input").performTextInput(text)
            open("import", "game")
        }
        import(code)
        assertEquals(0, shownCells())
        tag("hint").performClick()
        assertEquals(1, shownCells())
        runOnIdle { requireNotNull(activity).onBackPressedDispatcher.onBackPressed() }
        await("home-screen")
        import(code.lowercase().chunked(4).joinToString("-"))
        assertEquals("Equivalent share codes should reopen saved Custom progress", 1, shownCells())
    }

    @Test fun customCodeFromAnotherGeneratorVersionWarnsBeforePlaying() = withApp {
        val foreignCode = "44RY0002730"
        assertEquals(2, ShareCode.decode(foreignCode).genVersion)
        tag("mode:custom").performClick()
        tag("code-input").performTextInput(foreignCode)
        tag("import").performClick()
        val warning = onAllNodes(hasText("version", substring = true, ignoreCase = true) or
            hasText("may differ", substring = true, ignoreCase = true))
        waitUntil(timeoutMillis = 5_000) { exists("game") || warning.fetchSemanticsNodes().isNotEmpty() }
        assertTrue("A generator-v2 code silently opened on generator v1", warning.fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun aBloomWordVisibleBeforeLeavingIsStillScoredWhenReopened() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        try {
            withApp(wrapPrefs = { prefs -> object : SharedPreferences by prefs {
                override fun edit(): SharedPreferences.Editor {
                    val delegate = prefs.edit()
                    return object : SharedPreferences.Editor by delegate {
                        override fun putString(key: String, value: String?): SharedPreferences.Editor {
                            if (key == "bloom-run" && value != null && org.json.JSONArray(value).getInt(6) > 0) {
                                entered.countDown()
                                check(release.await(15, TimeUnit.SECONDS))
                            }
                            return delegate.putString(key, value)
                        }
                    }
                }
            } }) { session ->
                open("mode:bloom", "hp")
                val stage = session.engine.bloomStart(bloomNow)
                val word = stage.words.first()
                val slots = stage.wheel.uppercase().toCharArray()
                for (letter in word.word.uppercase()) {
                    val slot = slots.indexOf(letter)
                    check(slot >= 0)
                    slots[slot] = ' '
                    tag("letter:$slot").performClick()
                }
                tag("submit").performClick()
                waitUntil(timeoutMillis = 5_000) { entered.count == 0L && shownCells() > 0 }
                runOnIdle { requireNotNull(activity).onBackPressedDispatcher.onBackPressed() }
                await("home-screen")
                release.countDown()
                open("mode:bloom", "hp")
                assertTrue("Bloom lost the visible word after Back during a save", shownCells() >= word.word.length)
            }
        } finally {
            release.countDown()
        }
    }

    @Test fun aRebootCanReturnWithLargerUptimeAndAnExpiredBloomRun() = withApp { session ->
        val resolver = requireNotNull(activity).contentResolver
        runOnIdle { Settings.Global.putInt(resolver, Settings.Global.BOOT_COUNT, 14) }
        open("mode:bloom", "hp")
        runOnIdle {
            Settings.Global.putInt(resolver, Settings.Global.BOOT_COUNT, 15)
            session.wall += 3_600_000
            session.uptime += 1_000
        }
        session.remount()
        if (exists("mode:bloom")) tag("mode:bloom").performClick() // cold launch may resume Bloom directly
        waitUntil(timeoutMillis = 5_000) { exists("bloom-result") || exists("hp") }
        assertTrue("Bloom is still playable two minutes later on a new boot with higher uptime", exists("bloom-result"))
    }

    @Test fun emptyCrosswordCellsIdentifyTheirPositionToTalkBack() = withApp { session ->
        open("daily", "game")
        val cell = session.engine.daily(0).let { level -> level.words.flatMap { it.cells() }.first { it !in level.reveal } }
        val node = tag("cell:${cell.r}:${cell.c}").fetchSemanticsNode()
        val label = node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        val state = node.config.getOrNull(SemanticsProperties.StateDescription)
        assertTrue("An empty square has no accessible position (description=$label, state=$state)", label.isNotEmpty())
    }

    @Test fun lightThemeEmptyGridOutlinesHaveThreeToOneContrast() = runAndroidComposeUiTest<ComponentActivity> {
        var contrast = 0f
        setContent {
            CompositionLocalProvider(LocalGameSettings provides GameSettings(theme = "light")) {
                val palette = rememberPalette(Tier.EASY.ordinal)
                contrast = (palette.bg.luminance() + .05f) / (palette.hairline.luminance() + .05f)
            }
        }
        runOnIdle { assertTrue("Light empty-cell outline contrast is $contrast:1", contrast >= 3f) }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun longTracedWordsFitTheSubmitControlAtTwoHundredPercentTextSize() = runAndroidComposeUiTest<ComponentActivity> {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 2f), LocalGameSettings provides GameSettings(tapMode = true)) {
                Box(Modifier.fillMaxSize()) {
                    PlayArea("SWIMMING", 258.dp, 390.dp, 48.dp, false, 0, rememberPalette(Tier.EXPERT.ordinal),
                        { _, _ -> }, Modifier, null, {}) { _, _, reply -> reply(Trace.None) }
                }
            }
        }
        repeat(8) { tag("letter:$it").performClick() }
        val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        tag("submit").performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        val text = results.single()
        assertFalse("At 200% text size the submitted word clips (${text.size})", text.hasVisualOverflow)
    }

    @Test fun crosswordRemainsVisibleInACompactSplitWindow() {
        RuntimeEnvironment.setQualifiers("en-rUS-w280dp-h270dp-land-notnight-mdpi")
        runAndroidComposeUiTest<ComponentActivity> {
            val level = realEngine(requireNotNull(activity)).endless(Tier.EXPERT, 0)
            val cell = level.words.first().cells().first()
            setContent { GameScreen(level, { _, _ -> Trace.None }, {}) }
            val bounds = tag("cell:${cell.r}:${cell.c}").getUnclippedBoundsInRoot()
            assertTrue("The crossword cell collapsed to ${bounds.width} × ${bounds.height} in split screen",
                bounds.width > 0.dp && bounds.height > 0.dp)
        }
    }

    @Test fun cloudBackupIsExcludedAndDeviceTransferCanCarryGameSaves() {
        val source = listOf(File("src/main"), File("app/src/main")).first { it.resolve("AndroidManifest.xml").isFile }
        val xml = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
        val manifest = xml.parse(source.resolve("AndroidManifest.xml")).documentElement
        val app = manifest.getElementsByTagName("application").item(0) as Element
        val android = "http://schemas.android.com/apk/res/android"
        fun resource(attribute: String): String {
            val reference = app.getAttributeNS(android, attribute)
            assertTrue("android:$attribute must reference an XML rules resource", reference.matches(Regex("@xml/[a-z0-9_]+")))
            return reference.removePrefix("@xml/") + ".xml"
        }
        assertTrue("Device transfer must be allowed", app.getAttributeNS(android, "allowBackup") in listOf("", "true"))

        val legacyName = resource("fullBackupContent")
        val legacyBase = source.resolve("res/xml/$legacyName")
        val legacyV28 = source.resolve("res/xml-v28/$legacyName")
        val baseRules = backupRules(xml.parse(legacyBase).documentElement)
        val legacyRules = backupRules(xml.parse(legacyV28.takeIf(File::isFile) ?: legacyBase).documentElement)
        val modernRules = xml.parse(source.resolve("res/xml/${resource("dataExtractionRules")}")).documentElement
        assertEquals("data-extraction-rules", modernRules.tagName)
        val cloud = modernRules.getElementsByTagName("cloud-backup").item(0) as? Element
        val transfer = modernRules.getElementsByTagName("device-transfer").item(0) as? Element
        val cloudRules = backupRules(cloud)
        val deviceRules = backupRules(transfer)
        assertEquals("Android 8 and 8.1 permit cloud backup", emptySet<String>(), backupLocations(baseRules, cloud = false))
        assertEquals("Android 9 through 11 permit cloud backup", emptySet<String>(), backupLocations(legacyRules, cloud = true))
        assertEquals("Android 12 and later permit cloud backup", emptySet<String>(), backupLocations(cloudRules, cloud = true))
        for (rules in listOf(legacyRules, deviceRules)) {
            val locations = backupLocations(rules, cloud = false)
            assertTrue("Device transfer must include wordwisp.xml",
                ("shared_prefs" in locations || "shared_prefs/wordwisp.xml" in locations) &&
                    rules.none { !it.include && it.location == "shared_prefs/wordwisp.xml" })
        }
    }

    private data class BackupRule(val include: Boolean, val location: String, val deviceOnly: Boolean)

    private fun backupRules(section: Element?): List<BackupRule> =
        generateSequence(section?.firstChild) { it.nextSibling }.filterIsInstance<Element>()
            .filter { it.tagName == "include" || it.tagName == "exclude" }.map { rule ->
                val domain = backupDomains.getValue(rule.getAttribute("domain"))
                val path = rule.getAttribute("path").split('/').filter { it.isNotEmpty() && it != "." }
                val location = (listOf(domain).filter(String::isNotEmpty) + path).joinToString("/")
                val flags = rule.getAttribute("requireFlags").split('|')
                val deviceOnly = section?.tagName == "full-backup-content" && "deviceToDeviceTransfer" in flags
                BackupRule(rule.tagName == "include", location, deviceOnly)
            }.toList()

    private fun backupLocations(rules: List<BackupRule>, cloud: Boolean): Set<String> {
        val includes = rules.filter { it.include }
        // Android scans each default domain separately unless an include list replaces it.
        val candidates = if (includes.isEmpty()) backupDomains.values.toSet()
            else includes.filterNot { cloud && it.deviceOnly }.mapTo(mutableSetOf()) { it.location }
        return candidates - rules.filterNot { it.include }.map { it.location }.toSet()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun submitLabelIsVerticallyCenteredLikeOtherControls() = runAndroidComposeUiTest<ComponentActivity> {
        setContent {
            CompositionLocalProvider(LocalGameSettings provides GameSettings(tapMode = true, theme = "light")) {
                val palette = rememberPalette(Tier.EXPERT.ordinal)
                Column {
                    PlayArea("MARK", 220.dp, 270.dp, 48.dp, false, 0, palette,
                        { _, _ -> }, Modifier, null, {}) { _, _, reply -> reply(Trace.None) }
                    Box(Modifier.width(75.dp).height(48.dp).background(palette.accent).testTag("reference"),
                        contentAlignment = Alignment.Center) { Label("M", 24, palette.onAccent, spaced = true) }
                }
            }
        }
        tag("letter:0").performClick()
        fun inkCenter(name: String): Float {
            val pixels = tag(name).captureToImage().toPixelMap()
            val rows = (0 until pixels.height).filter { y ->
                (0 until pixels.width).any { x -> pixels[x, y].luminance() < .15f }
            }
            return (rows.first() + rows.last()) / 2f
        }
        val actual = inkCenter("submit")
        val centered = inkCenter("reference")
        assertTrue("Submit glyph center is $actual px, same-height centered control is $centered px", abs(actual - centered) <= 1)
    }

    @Test fun statsDoesNotDecodeEveryDailyResultOnTheUiThread() = withApp(observeStatsReads = true) { session ->
        session.prefs.edit().also { edit ->
            edit.putStringSet("daily:completed", (0 until 1_000).mapTo(mutableSetOf(), Int::toString))
            repeat(1_000) { edit.putString("result:daily:$it", "[60,1]") }
        }.commit()
        open("stats", "stats-screen")
        val times = tag("stats-chart:time").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
        assertTrue("The solve-time histogram should include the 1,000 results: $times", "1–2: 1000," in times)
        assertEquals("Opening Stats decoded saved Daily results on the UI thread", 0, session.mainResultReads.get())
    }

    private class Session(val engine: Engine, val prefs: SharedPreferences, @Volatile var date: LocalDate) {
        val mainResultReads = AtomicInteger()
        var wall = bloomNow
        var uptime = 30_000L
        lateinit var remount: () -> Unit
    }

    private fun withApp(
        date: LocalDate = launch, observeStatsReads: Boolean = false,
        wrapPrefs: (SharedPreferences) -> SharedPreferences = { it },
        test: AndroidComposeUiTest<ComponentActivity>.(Session) -> Unit,
    ) = runAndroidComposeUiTest<ComponentActivity> {
        val host = requireNotNull(activity)
        val prefs = host.getSharedPreferences("F6", Context.MODE_PRIVATE)
        prefs.edit().clear().putString(LANGUAGE_KEY, "en").putBoolean("tapMode", true).putBoolean("sound", false).putBoolean("haptics", false).commit()
        val session = Session(realEngine(host), prefs, date)
        val observedPrefs = if (!observeStatsReads) prefs else object : SharedPreferences by prefs {
            override fun getString(key: String, defValue: String?): String? {
                if (key.startsWith("result:daily:") && Looper.myLooper() == Looper.getMainLooper()) session.mainResultReads.incrementAndGet()
                return prefs.getString(key, defValue)
            }
        }
        val mounted = mutableStateOf(true)
        val appPrefs = wrapPrefs(observedPrefs)
        setContent { if (mounted.value) App(session.engine, appPrefs, { session.date }, { session.wall }, { session.uptime }) }
        session.remount = {
            runOnIdle { mounted.value = false }
            waitForIdle()
            runOnIdle { mounted.value = true }
            waitForIdle()
        }
        test(session)
    }

    private fun realEngine(context: Context): Engine {
        fun read(name: String) = context.assets.open("$name.bin").use { it.readBytes() }
        return Engine(read("lexicon"), read("certified"), read("dailies"))
    }

    private fun ComposeUiTest.finishWithHints() {
        repeat(80) {
            if (exists("result")) return
            tag("hint").performClick()
        }
        await("result")
    }

    private fun ComposeUiTest.tag(name: String) = onNodeWithTag(name, useUnmergedTree = true)
    private fun ComposeUiTest.exists(name: String) = onAllNodes(hasTestTag(name), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.await(name: String) = waitUntil(timeoutMillis = 5_000) { exists(name) }
    private fun ComposeUiTest.open(from: String, to: String) { tag(from).performClick(); await(to) }
    private fun SemanticsNodeInteraction.text() = fetchSemanticsNode().config[SemanticsProperties.Text].joinToString(" ") { it.text }
    private fun ComposeUiTest.shownCells() = onAllNodes(SemanticsMatcher("visible grid letter") {
        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("cell:") == true &&
            it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { text -> text.isNotEmpty() }
    }, useUnmergedTree = true).fetchSemanticsNodes().size

    private companion object {
        val launch: LocalDate = LocalDate.of(2026, 11, 30)
        const val bloomNow = 1_800_000_000_000L
        val backupDomains = mapOf(
            "root" to "", "file" to "files", "database" to "databases", "sharedpref" to "shared_prefs",
            "external" to "/external", "device_root" to "/device", "device_file" to "/device/files",
            "device_database" to "/device/databases", "device_sharedpref" to "/device/shared_prefs",
        )
    }
}
