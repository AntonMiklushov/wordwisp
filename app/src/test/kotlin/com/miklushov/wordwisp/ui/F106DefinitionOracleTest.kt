package com.miklushov.wordwisp.ui

import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.AssetManager
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.*
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextLayoutResult
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Cell
import com.miklushov.wordwisp.engine.CustomResult
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.ShareCode
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.GZIPInputStream
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.annotation.ResourcesMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowArscAssetManager14
import org.robolectric.util.ReflectionHelpers.ClassParameter

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F106DefinitionOracleTest {
    @Test fun w1SmallEnglish() = endlessGeometry(320, 568, "en")
    @Test fun w1SmallRussian() = endlessGeometry(320, 568, "ru")
    @Test fun w1MediumEnglish() = endlessGeometry(360, 640, "en")
    @Test fun w1MediumRussian() = endlessGeometry(360, 640, "ru")
    @Test fun w1LargeEnglish() = endlessGeometry(411, 891, "en")
    @Test fun w1LargeRussian() = endlessGeometry(411, 891, "ru")
    @Test fun w1LandscapeEnglish() = endlessGeometry(640, 360, "en")
    @Test fun w1LandscapeRussian() = endlessGeometry(640, 360, "ru")
    @Test fun w1LargeTextEnglish() = endlessGeometry(320, 568, "en", 2f)
    @Test fun w1LargeTextRussian() = endlessGeometry(320, 568, "ru", 2f)

    @Test fun w1Daily() = calendar("daily")
    @Test fun w1Archive() = calendar("archive")

    @Test fun w1BloomKeepsDrainingWithTheCardOpen() = f101Window { prefs ->
        val engine = requireNotNull(activity).assets.readEngine("en")
        val start = 1_800_000_000_000L
        val time = AtomicLong(start)
        setContent { App(engine, prefs, { launchDate }, now = time::get, monotonic = time::get) }
        f101Tap("mode:bloom")
        await("wheel")
        val words = BloomRun.start(engine, start, start).stage.words
        val first = words.first { word -> word.cells().any { cell -> words.count { cell in it.cells() } == 1 } }
        motionTrace(first.word)
        // Bloom acknowledges a trace after the background evaluation and checkpoint.
        waitUntilAtLeastOneExists(hasTestTag(tag(first.cells().first())) and hasText(first.word.first().uppercase()),
            5_000, useUnmergedTree = true)
        assertWordLetters(first)
        tapCell(first.cells().first { cell -> words.count { cell in it.cells() } == 1 })
        expectCard(first.word, "en")
        fun hp() = motionTag("hp").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
        val before = hp()
        runOnIdle { time.addAndGet(10_000) }
        mainClock.advanceTimeBy(1_000)
        waitUntil("Bloom energy drops while the definition stays open", 5_000) { hp() < before }
        motionTag("definition").assertIsDisplayed()
    }

    @Test fun w2CrossingHidesTheUnfoundWordInPixelsAndBothSemanticsTrees() = f101Window { prefs ->
        f101App(prefs)
        val (level, store) = openEndless(prefs)
        val data = definitions("en")
        val (found, hidden) = level.words.firstPair { a, b ->
            a.cells().intersect(b.cells().toSet()).size == 1 && exclusive(level, a).isNotEmpty() &&
                a.word.lowercase() in data && b.word.lowercase() in data && a.word !in b.word && b.word !in a.word &&
                (b.cells() - a.cells().toSet() - level.reveal.toSet()).isNotEmpty() &&
                level.words.any { third -> third.cells().any { it !in a.cells() + b.cells() + level.reveal } }
        }
        val crossing = found.cells().intersect(hidden.cells().toSet()).single()
        find(found)
        val revealed = runOnIdle { store.progress(requireNotNull(store.activeRoute()), level).revealed }
        assertTrue("The traced word is complete", revealed.containsAll(found.cells()))
        assertFalse("The crossing answer is still unfound", revealed.containsAll(hidden.cells()))
        val unopened = (hidden.cells() - found.cells().toSet()).filter { f101Letters().getValue(tag(it)).isEmpty() }
        assertTrue("Fixture has a concealed part of the crossing answer", unopened.isNotEmpty())
        val before = unopened.associateWith { pixels(motionTag(tag(it))) }

        tapCell(crossing)
        val card = expectCard(found.word, "en", data)
        val hiddenText = data.getValue(hidden.word.lowercase()).second
        for (unmerged in listOf(false, true)) {
            val exposed = onAllNodes(SemanticsMatcher("any node") { true }, useUnmergedTree = unmerged)
                .fetchSemanticsNodes().flatMap(::spokenText)
            val leak = exposed.filter { it.contains(hidden.word, ignoreCase = true) || it.contains(hiddenText) }
            assertTrue("Unfound answer or definition in semantics (unmerged=$unmerged): $leak", leak.isEmpty())
        }
        val visible = unopened.filter { !screenBounds(motionTag(tag(it)).fetchSemanticsNode()).overlaps(card) }
        for (cell in visible) {
            assertTrue("Unfound cell $cell changed on screen", before.getValue(cell).contentEquals(pixels(motionTag(tag(cell)))))
        }

        fun cardLabels() = onAllNodes(cardContents, useUnmergedTree = true).fetchSemanticsNodes()
            .flatMap(::spokenText).sorted()
        val crossingLabels = cardLabels()
        pressBack()
        tapCell(exclusive(level, found).first())
        expectCard(found.word, "en", data)
        assertEquals("The crossing card does not announce even that there is another word", crossingLabels, cardLabels())
        pressBack()
        find(hidden)
        tapCell(crossing)
        expectEntries(listOf(found.word, hidden.word).map { it.lowercase() to data.getValue(it.lowercase()).second })
    }

    @Test fun w2AndW3HintOnlyCellDoesNothingAndPickingTakesPrecedence() = f101Window { prefs ->
        f101App(prefs)
        val (level) = openEndless(prefs)
        val solved = level.words.first { exclusive(level, it).isNotEmpty() }
        val anchor = exclusive(level, solved).first()
        find(solved)
        val letters = f101Letters()
        val empty = letters.entries.first { (cellTag, value) ->
            value.isEmpty() && level.words.filter { word -> word.cells().any { tag(it) == cellTag } }
                .all { word -> word.cells().count { letters.getValue(tag(it)).isEmpty() } >= 2 }
        }.key
        tapCell(anchor)
        expectCard(solved.word, "en")
        f101Tap("hint")
        motionTag(empty).performTouchInput { click() }
        noCard()
        assertTrue("Picking opens the selected letter", f101Letters().getValue(empty).isNotEmpty())
        motionTag(empty).performTouchInput { click() }
        noCard()
        f101Tap("hint")
        tapCell(anchor)
        noCard()
    }

    @Test fun w3MovesToAnotherWordAndDismissesOnBlankTapBackMenuAndTraceDown() = f101Window { prefs ->
        f101App(prefs)
        val (level) = openEndless(prefs)
        val (first, second) = level.words.filter { exclusive(level, it).isNotEmpty() }
        val a = exclusive(level, first).first()
        find(first)
        find(second)
        val lettersBeforeTrace = f101Letters()
        val next = level.words.first { word -> word.cells().any { lettersBeforeTrace.getValue(tag(it)).isEmpty() } }
        fun open(): Rect { tapCell(a); return expectCard(first.word, "en") }
        val firstCard = open()
        val b = exclusive(level, second).first { cell ->
            !firstCard.contains(screenBounds(motionTag(tag(cell)).fetchSemanticsNode()).center)
        }
        tapCell(b)
        val secondCard = expectCard(second.word, "en")
        val game = motionTag("game")
        val frame = screenBounds(game.fetchSemanticsNode())
        val controls = listOf("grid", "wheel", "game-menu").map { screenBounds(motionTag(it).fetchSemanticsNode()) }
        val blank = listOf(frame.topLeft + Offset(8f, 8f), frame.bottomLeft + Offset(8f, -8f))
            .first { point -> !secondCard.contains(point) && controls.none { it.contains(point) } }
        game.performTouchInput { click(blank - frame.topLeft) }
        noCard()
        open()
        pressBack()
        noCard()
        motionTag("wheel").assertIsDisplayed()
        open()
        motionTag("game-menu").performTouchInput { click() }
        motionTag("menu-continue").assertIsDisplayed()
        noCard()
        pressBack()
        open()
        val wheel = motionTag("wheel")
        val letters = onAllNodes(SemanticsMatcher("wheel letter") {
            it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("letter:") == true
        }, useUnmergedTree = true).fetchSemanticsNodes().toMutableList()
        val origin = wheel.fetchSemanticsNode().boundsInRoot.topLeft
        val points = next.word.uppercase().map { letter ->
            val match = letters.first { letter.toString() in f101Labels(it) }
            letters.remove(match)
            match.boundsInRoot.center - origin
        }
        wheel.performTouchInput { down(points.first()) }
        noCard()
        wheel.performTouchInput { points.drop(1).forEach { moveTo(it) }; up() }
        waitForIdle()
        assertWordLetters(next)
    }

    @Test fun w3SolvingTheLevelLeavesTheDefinitionClosed() = f101Window { prefs ->
        f101App(prefs)
        val (level) = openEndless(prefs)
        val first = level.words.first { exclusive(level, it).isNotEmpty() }
        val last = level.words.first { it != first && exclusive(level, it).any { cell -> cell !in level.reveal } }
        level.words.filterNot { it == last }.forEach { find(it) }
        tapCell(exclusive(level, first).first())
        expectCard(first.word, "en")
        motionTrace(last.word)
        await("result")
        noCard()
    }

    @Test fun w5LastWordIsReadableAndTappableOnTheResult() = f101Window { prefs ->
        f101App(prefs)
        val (level) = openEndless(prefs)
        val last = level.words.first { exclusive(level, it).any { cell -> cell !in level.reveal } }
        level.words.filterNot { it == last }.forEach { find(it) }
        motionTrace(last.word)
        await("result")
        val lastCell = exclusive(level, last).first()
        val cell = motionTag(tag(lastCell)).assertExists("W5 solved result exposes readable cells")
        val expectedLetter = last.word.uppercase()[last.cells().indexOf(lastCell)].toString()
        cell.assertIsDisplayed().assertTextEquals(expectedLetter)
        cell.performTouchInput { click() }
        expectCard(last.word, "en")
    }

    @Test fun w4EnglishMissingBonusStillOpensCard() = missingBonus("en", "nos", "No definition")
    @Test fun w4RussianMissingBonusStillOpensCard() =
        missingBonus("ru", "хачапури", "Нет определения")

    @Test fun w4AndW5LinkedListedBonusShowsTheTappedFormAndItsBase() = f101Window { prefs ->
        val level = fixture("stone", "note", "net")
        val engine = requireNotNull(activity).assets.readEngine("en")
        assertEquals(Trace.Bonus, engine.classify(level, "notes", emptySet()))
        openSaved(prefs, level)
        motionTrace("notes")
        f101Tap("bonus words")
        onNodeWithText("NOTES", useUnmergedTree = true).assertIsDisplayed().assertHasClickAction()
            .performTouchInput { click() }
        val data = definitions("en")
        val (kind, base) = data.getValue("notes")
        assertEquals("=", kind)
        expectEntries(listOf("notes → $base" to data.getValue(base).second))
    }

    @Test fun w5DirectBonusOpensTheSameDefinitionFromTheList() = f101Window { prefs ->
        val level = fixture("stone", "note", "net")
        val engine = requireNotNull(activity).assets.readEngine("en")
        assertEquals(Trace.Bonus, engine.classify(level, "tone", emptySet()))
        openSaved(prefs, level)
        motionTrace("tone")
        f101Tap("bonus words")
        onNodeWithText("TONE", useUnmergedTree = true).assertIsDisplayed().assertHasClickAction()
            .performTouchInput { click() }
        expectCard("tone", "en")
    }

    @Test fun w5RussianDailyResultPavOpensPavaDefinition() = f101Window(F101Window(390, 844, 1f, "ru")) { prefs ->
        val engine = requireNotNull(activity).assets.readEngine("ru")
        val day = 11
        val date = launchDate.plusDays(day.toLong())
        val tier = Tier.MEDIUM
        val route = dailyKey(day, tier)
        val store = ProgressStore(prefs, "ru")
        val level = engine.daily(tier, day)
        val expected = mapOf(
            "пав" to ("пава" to "Самка павлина"),
            "лаи" to ("лай" to "Короткие, отрывистые звуки, издаваемые собаками и некоторыми другими животными"),
            "лап" to ("лапа" to "Ступня либо вся конечность, нога у некоторых животных и птиц"),
            "лав" to ("лава" to "Раскалённая жидкая масса, изливающаяся из вулкана"),
        )
        expected.keys.forEach { assertEquals(Trace.Bonus, engine.classify(level, it, emptySet())) }
        store.rememberLevel(route, level)
        val cells = level.words.flatMap { it.cells() }.toSet()
        store.finish(route, day, date, GameProgress(cells, bonus = expected.keys.map(String::uppercase),
            inputDate = date, dailyEligible = true), 154_000)
        store.openBoard(route)
        setContent { App(engine, prefs, { date }) }
        await("result")
        expected.forEach { (word, definition) ->
            onNode(hasTestTag("result-bonus-word") and hasText(word.uppercase()) and hasClickAction(),
                useUnmergedTree = true)
                .assertExists("Russian Daily result must offer an actionable ${word.uppercase()} chip")
                .performTouchInput { click() }
            expectEntries(listOf("$word → ${definition.first}" to definition.second))
            motionTag("definition").performTouchInput { click() }
            waitUntil("Definition is closed", 5_000) { onAllNodes(hasTestTag("definition"), useUnmergedTree = true).fetchSemanticsNodes().isEmpty() }
        }
    }

    @Test fun w6RussianCustomCodeUsesRussianDataWithEnglishChrome() = f101Window { prefs ->
        val russian = requireNotNull(activity).assets.readEngine("ru")
        val shape = (0..4).flatMap { listOf(Cell(2, it), Cell(it, 2)) }.toSet()
        val seed = (1..12).first { russian.custom(shape, it) is CustomResult.Filled }
        f101App(prefs)
        f101Tap("custom")
        motionTag("code-input").performTextReplacement(ShareCode.encode(shape, seed, "ru"))
        f101Tap("import")
        await("wheel")
        val store = ProgressStore(prefs)
        val level = requireNotNull(store.activeRoute()?.let(store::level))
        assertEquals("ru", level.language)
        val word = level.words.first()
        find(word)
        val cell = motionTag(tag(word.cells().first()))
        cell.performTouchInput { click() }
        expectCard(word.word, "ru")
        assertTrue("The Russian board did not change the English UI",
            cell.fetchSemanticsNode().config[SemanticsActions.OnClick].label.orEmpty().contains("definition", true))
    }

    @Test
    @Config(sdk = [35], shadows = [F106AssetOpenShadow::class])
    @ResourcesMode(ResourcesMode.Mode.BINARY)
    fun w6AndW8DefinitionFileStreamsOnlyOnDemandOffTheMainThread() = f101Window { prefs ->
        val assets = requireNotNull(activity).assets
        F106AssetOpenShadow.opens.clear()
        // Verify the probe intercepts the Android asset API before relying on an empty log.
        runCatching { assets.open("definitions.bin").close() }
        assertTrue("Asset-open probe did not receive the test call", F106AssetOpenShadow.opens.isNotEmpty())
        F106AssetOpenShadow.opens.clear()
        val level = fixture("trace", "ace", "cat")
        openSaved(prefs, level)
        val early = level.words[1]
        find(early)
        assertTrue("No definition asset opens before the player asks for a definition", F106AssetOpenShadow.opens.isEmpty())
        tapCell(early.cells().first())
        expectCard(early.word, "en", definitions("en", preferPackaged = false))
        val reads = F106AssetOpenShadow.opens.toList()
        assertTrue("Opening one definition uses the English gzip asset only", reads.isNotEmpty() &&
            reads.all { it.path == "definitions.bin" })
        assertFalse("No definition asset opens or reads on the main thread", reads.any { it.onMainThread.get() })
        assertTrue("Finding 'ace' near the start reads only a prefix of the gzip file", reads.all {
            it.bytesRead.get() in 1 until it.size / 2
        })
        assertOfflineManifest()
    }

    @Suppress("DEPRECATION")
    private fun assertOfflineManifest() {
        val context = RuntimeEnvironment.getApplication()
        val requested = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions.orEmpty()
        assertTrue("Definitions add no app permissions: ${requested.toList()}",
            requested.all { it == "${context.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION" })
    }

    @Suppress("DEPRECATION")
    @Test fun w7DarkLargeTextHasAccessibleOpenAnnouncementScrollAndClose() =
        f101Window(F101Window(320, 568, 2f, "ru")) { prefs ->
            prefs.edit().putString("theme", "dark").commit()
            val accessibility = requireNotNull(requireNotNull(activity).getSystemService(AccessibilityManager::class.java))
            val service = shadowOf(accessibility)
            service.setEnabled(true)
            service.setTouchExplorationEnabled(true)
            val data = definitions("ru")
            val engine = requireNotNull(activity).assets.readEngine("ru")
            val (level, word) = (0..60).asSequence().map { engine.daily(Tier.MEDIUM, it) }.firstNotNullOf { candidate ->
                candidate.words.firstOrNull {
                    (data[it.word.lowercase()]?.second?.length ?: 0) >= 130 && exclusive(candidate, it).isNotEmpty()
                }?.let { candidate to it }
            }
            openSaved(prefs, level)
            find(word)
            val cell = motionTag(tag(exclusive(level, word).first())).assertHasClickAction()
            assertTrue("Russian solved cell action says definition",
                cell.fetchSemanticsNode().config[SemanticsActions.OnClick].label.orEmpty().contains("определение", true))
            val original = cell.fetchSemanticsNode()
            val root = original.root as ViewRootForTest
            val provider = runOnUiThread { checkNotNull(root.view.accessibilityNodeProvider) }
            val priorEvents = runOnUiThread {
                assertTrue("TalkBack can focus the solved cell",
                    provider.performAction(original.id, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null))
                service.sentAccessibilityEvents.size.also {
                    assertTrue("TalkBack can open the definition",
                        provider.performAction(original.id, AccessibilityNodeInfo.ACTION_CLICK, null))
                }
            }
            expectCard(word.word, "ru", data)
            val card = motionTag("definition")
            val node = card.fetchSemanticsNode()
            val elements = onAllNodes(cardContents, useUnmergedTree = true).fetchSemanticsNodes()
            val announced = runOnUiThread {
                service.sentAccessibilityEvents.drop(priorEvents).any { event ->
                    event.eventType == AccessibilityEvent.TYPE_ANNOUNCEMENT &&
                        event.text.any { it.contains(word.word, ignoreCase = true) }
                }
            }
            assertTrue("The card exposes an accessibility announcement", announced ||
                elements.any { SemanticsProperties.PaneTitle in it.config || SemanticsProperties.LiveRegion in it.config })
            val text = onNode(cardContents and hasTestTag("definition-text"), useUnmergedTree = true)
            val layouts = mutableListOf<TextLayoutResult>()
            text.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertTrue("The definition is laid out without ellipsis", layouts.isNotEmpty() &&
                layouts.all { layout -> (0 until layout.lineCount).none(layout::isLineEllipsized) })
            val scroller = onAllNodes(cardContents and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange),
                useUnmergedTree = true).fetchSemanticsNodes().firstOrNull {
                it.config[SemanticsProperties.VerticalScrollAxisRange].maxValue() > 0
            }
            assertTrue("The definition respects the 200% font scale", layouts.all { it.layoutInput.density.fontScale == 2f })
            val overflow = layouts.any { it.didOverflowHeight || it.size.height > node.size.height }
            if (overflow) assertNotNull("Overflowing text must scroll inside the card", scroller)
            if (scroller != null) {
                val scroll = onNode(SemanticsMatcher("definition scroller") { it.id == scroller.id }, useUnmergedTree = true)
                scroll.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100f) }
                waitForIdle()
                assertTrue(scroll.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value() > 0)
            }

            val close = elements.firstOrNull { SemanticsActions.Dismiss in it.config }
            if (close != null) {
                onNode(SemanticsMatcher("definition dismiss action") { it.id == close.id }, useUnmergedTree = true)
                    .performSemanticsAction(SemanticsActions.Dismiss) { assertTrue(it()) }
            } else {
                onNode(cardContents and hasClickAction() and
                    (hasText("Закрыть", ignoreCase = true) or hasContentDescription("Закрыть", ignoreCase = true)),
                    useUnmergedTree = true).assertHasClickAction().performClick()
            }
            noCard()
            val returned = cell.assertHasClickAction().fetchSemanticsNode()
            assertTrue("Accessibility focus returns to the initiating cell", runOnUiThread {
                provider.createAccessibilityNodeInfo(returned.id)?.isAccessibilityFocused == true
            })
        }

    @Test fun w7PressFeedbackAndFiniteMotion() = motionAndFeedback(1f)
    @Test fun w7ReducedMotionAndPressFeedback() = motionAndFeedback(0f)

    @Test fun w8PackagesOneSortedGzipTsvPerLanguage() {
        val assets = RuntimeEnvironment.getApplication().assets
        val limits = mapOf("definitions.bin" to 900_000, "ru/definitions.bin" to 2_000_000)
        val missing = limits.keys.filter { path -> runCatching { assets.open(path).use { it.read() } }.isFailure }
        assertTrue("W8 missing packaged gzip TSV assets: $missing", missing.isEmpty())
        for ((path, limit) in limits) {
            val compressed = assets.open(path).use { it.readBytes() }
            assertTrue("$path exceeds $limit bytes: ${compressed.size}", compressed.size <= limit)
            val rows = GZIPInputStream(compressed.inputStream()).bufferedReader(Charsets.UTF_8)
                .useLines { lines -> lines.map { it.split('\t') }.toList() }
            assertTrue("$path has gzip TSV definitions", rows.isNotEmpty() &&
                rows.all { it.size == 3 && it[0].isNotBlank() && it[1] in setOf("S", "O", "E", "R", "W", "=") && it[2].isNotBlank() })
            val keys = rows.map { it.first() }
            assertTrue("$path has sorted unique keys", keys.zipWithNext().all { (a, b) -> a < b })
            val russian = path.startsWith("ru/")
            val direct = rows.filter { if (russian) it[1] in setOf("R", "W") else it[1] != "=" }
                .mapTo(mutableSetOf()) { it[0] }
            assertTrue("$path links point directly to text", rows.filter { it[1] == "=" }.all { it[2] in direct })
            if (russian) {
                assertEquals("S3 retains the number of Russian text rows at b5854e3", 28_422, rows.count { it[1] != "=" })
                val byWord = rows.associateBy { it[0] }
                assertRussianBaseDefinitions(byWord)
                assertRussianLinkPolicy(rows)
                val expected = mapOf("пав" to "пава", "лаи" to "лай", "лап" to "лапа", "лав" to "лава")
                val engine = assets.readEngine("ru")
                val daily = engine.daily(Tier.EXPERT, 55)
                assertEquals("АНАЛЕ is a listed bonus on Russian Daily #56 Expert",
                    Trace.Bonus, engine.classify(daily, "анале", emptySet()))
                val day79 = engine.daily(Tier.EXPERT, 78)
                assertEquals("ДРОЧА is a listed bonus on Russian Daily #79 Expert",
                    Trace.Bonus, engine.classify(day79, "дроча", emptySet()))
                val endless = engine.endless(Tier.EASY, 91)
                assertEquals("СОСКИ is a listed bonus on Russian Endless Easy level 92",
                    Trace.Bonus, engine.classify(endless, "соски", emptySet()))
                val violations = buildList {
                    if (byWord["соски"] == listOf("соски", "=", "соска")) {
                        add("СОСКИ is on the crude list and shows the infant-teat definition of СОСКА")
                    }
                    if (byWord["анале"] == listOf("анале", "=", "анал")) {
                        add("АНАЛЕ exposes the crude heading АНАЛ")
                    }
                    val lemma = byWord["дроча"]?.takeIf { it[1] == "=" }?.get(2)
                    val displayed = byWord[lemma]?.get(2)
                    if (displayed == "Искать заработки прогуливаясь по улицам") {
                        add("ДРОЧА displays the unrelated poetic sense of ГРИНДИТЬ")
                    }
                }
                assertEquals("Russian bonus links must respect the word filter and preserve the sense", emptyList<String>(), violations)
                assertEquals("S3 owner bonus forms must link to their first eligible lemma",
                    expected.mapValues { (word, lemma) -> listOf(word, "=", lemma) },
                    expected.keys.associateWith { byWord[it] })
            }
        }
        assertFalse("English definitions must have a single packaged name", assets.list("").orEmpty().any { it == "en.tsv.gz" })
        assertFalse("Russian definitions must have a single packaged name", assets.list("ru").orEmpty().any { it == "ru.tsv.gz" })
        val duplicates = listOf("en", "ru").filter { File(repository(), "design/definitions/$it.tsv.gz").isFile }
        assertTrue("The definition data has no second source copy: $duplicates", duplicates.isEmpty())
    }

    private fun assertRussianBaseDefinitions(byWord: Map<String, List<String>>) {
        // Sorted b5854e3 keys (спеть updated for 0.7.4) and first 128 bits of SHA-256 of its UTF-8 displayed text, in unpadded Base64.
        val baseline = GZIPInputStream(requireNotNull(javaClass.getResourceAsStream("/f106-ru-base.tsv.gz")))
            .bufferedReader().useLines { lines ->
                lines.map { it.substringBefore('\t') to it.substringAfter('\t') }.toMap()
            }
        assertEquals("E7 baseline covers all b5854e3 Russian keys", 28_422, baseline.size)
        val missing = baseline.keys - byWord.keys
        assertTrue("E7 missing ${missing.size} b5854e3 Russian definition keys: ${missing.take(16)}", missing.isEmpty())

        // E7: only дрочить is exempt from the text pins. бага became a link and must still show its base text.
        val allowlist = setOf("дрочить")
        assertEquals("E7 бага must point to баг", listOf("бага", "=", "баг"), byWord["бага"])
        val sha = MessageDigest.getInstance("SHA-256")
        val base64 = Base64.getEncoder().withoutPadding()
        for ((word, expectedHash) in baseline) {
            if (word in allowlist) continue
            val (_, source, value) = byWord.getValue(word)
            val displayed = if (source == "=") byWord.getValue(value)[2] else value
            val actualHash = base64.encodeToString(sha.digest(displayed.toByteArray()).copyOf(16))
            assertEquals("E7 changed b5854e3 displayed Russian definition for $word", expectedHash, actualHash)
        }
    }

    private fun assertRussianLinkPolicy(rows: List<List<String>>) {
        val root = repository()
        fun dataLines(lines: List<String>) = lines.filter { it.isNotBlank() && !it.startsWith("#") }
        fun terms(lines: List<String>) = dataLines(lines).map { it.substringBefore('\t').replace('ё', 'е') }
        fun grid(kind: String) = terms(File(root, "tools/data/grid/$kind-ru.txt").readLines())

        val crude = (grid("crude") + grid("chaos")).toSet()
        val review = dataLines(File(root, "design/russian/reviewed.tsv").readLines())
            .map { it.split('\t') }.groupBy({ it[0] }, { it[1].replace('ё', 'е') })
        // A clean checkout may lack the downloaded source. The fallback is the same pinned upstream list.
        val ldnoobw = File(root, "design/russian/data/ldnoobw-ru").takeIf { it.isFile }?.readLines()
            ?: requireNotNull(javaClass.getResourceAsStream("/f106-ldnoobw-ru")).bufferedReader().readLines()
        val slurs = grid("never") + review["slur"].orEmpty()
        val blocked = (terms(ldnoobw) + review["hidden"].orEmpty() - review["allow"].orEmpty().toSet() + slurs)
        // A Russian endpoint is a single word, so only single-token blocklist entries can match it.
        val token = Regex("[\\p{L}\\p{N}]+(?:['’][\\p{L}\\p{N}]+)*")
        val forbidden = blocked.mapNotNull { token.findAll(it.lowercase()).singleOrNull()?.value }.toSet()

        val violations = rows.filter { (form, source, target) ->
            source == "=" && ((form in crude) != (target in crude) || form in forbidden || target in forbidden)
        }
        val examples = violations.take(16).joinToString { (form, _, target) -> "$form → $target" }
        assertTrue("E5 Russian links must match crude status and exclude blocked words and slurs. " +
            "${violations.size} violations: $examples", violations.isEmpty())
    }

    private fun endlessGeometry(width: Int, height: Int, language: String, font: Float = 1f) =
        f101Window(F101Window(width, height, font, language)) { prefs ->
            f101App(prefs)
            val (level) = openEndless(prefs, language)
            val word = level.words.first { candidate ->
                candidate.cells().any { cell -> level.words.count { cell in it.cells() } == 1 }
            }
            find(word)
            val anchor = word.cells().first { cell -> level.words.count { cell in it.cells() } == 1 }
            tapCell(anchor)
            val card = expectCard(word.word, language)
            val decor = requireNotNull(activity).window.decorView
            val origin = IntArray(2)
            runOnUiThread { decor.getLocationOnScreen(origin) }
            val window = Rect(origin[0].toFloat(), origin[1].toFloat(), (origin[0] + width).toFloat(), (origin[1] + height).toFloat())
            assertTrue("W1 $width×$height at $font× ($language): card $card escapes window $window",
                card.left >= window.left && card.top >= window.top && card.right <= window.right && card.bottom <= window.bottom)
            val protected = word.cells().map { screenBounds(motionTag(tag(it)).fetchSemanticsNode()) } +
                screenBounds(motionTag("wheel").fetchSemanticsNode())
            assertTrue("W1 $width×$height at $font× ($language): card $card overlaps word or wheel $protected",
                protected.none { it.overlaps(card) })
        }

    private fun calendar(start: String) = f101Window { prefs ->
        f101App(prefs)
        f101Tap(start)
        if (start == "archive") f101Tap("archive:1")
        await("wheel")
        val store = ProgressStore(prefs)
        val index = if (start == "archive") 0 else 5
        val level = requireNotNull(store.level(dailyKey(index, Tier.MEDIUM)))
        val word = level.words.first()
        find(word)
        tapCell(word.cells().first())
        expectCard(word.word, "en")
    }

    private fun missingBonus(language: String, word: String, message: String) =
        f101Window(F101Window(390, 844, 1f, language)) { prefs ->
            val level = if (language == "en") fixture("stone", "note", "net")
                else fixture("пахучари", "пух", "рак")
            val engine = requireNotNull(activity).assets.readEngine(language)
            assertEquals("Fallback fixture is an accepted bonus", Trace.Bonus, engine.classify(level, word, emptySet()))
            assertFalse("Fallback fixture has no definition row", word in definitions(language))
            val store = ProgressStore(prefs, language)
            store.rememberLevel("endless:MEDIUM:0", level)
            val beats = mutableListOf<Beat>()
            setContent {
                CompositionLocalProvider(LocalFeedback provides { beat, _ -> beats += beat }) {
                    App(engine, prefs, { launchDate })
                }
            }
            f101Tap("mode:endless")
            await("wheel")
            motionTrace(word)
            f101Tap("bonus words")
            val chip = onNode(hasText(word.uppercase()) and hasClickAction(), useUnmergedTree = true)
                .assertExists("The missing definition must leave the $word bonus chip actionable ($language)")
                .assertIsDisplayed()
            runOnIdle { beats.clear() }
            val entrance = cardEntrance { chip.performTouchInput { click() } }
            expectEntries(listOf(word to message))
            assertTrue("Missing definition uses the existing card entrance motion", entrance.size > 1)
            assertEquals("Missing bonus definition", listOf(Beat.Tap, Beat.Dead), runOnIdle { beats.toList() })
        }

    private fun motionAndFeedback(scale: Float) = f101Window(motionScale = scale) { prefs ->
        val engine = requireNotNull(activity).assets.readEngine("en")
        val beats = mutableListOf<Beat>()
        val feedback: (Beat, Int) -> Unit = { beat, _ -> beats += beat }
        setContent {
            CompositionLocalProvider(LocalFeedback provides feedback) {
                App(engine, prefs, { launchDate })
            }
        }
        val (level) = openEndless(prefs)
        val found = level.words.first()
        find(found)
        runOnIdle { beats.clear() }
        val anchor = found.cells().first()
        val data = definitions("en")
        val card = motionTag("definition")
        val entrance = cardEntrance { tapCell(anchor) }
        expectCard(found.word, "en", data)
        if (scale != 0f) assertTrue("Card entrance has intermediate rendered frames", entrance.size > 1)
        assertEquals("Open definition", listOf(Beat.Tap), runOnIdle { beats.toList() })
        val settled = pixels(card)
        mainClock.advanceTimeBy(400)
        assertTrue("Entrance settles", settled.contentEquals(pixels(card)))
        val bounds = screenBounds(card.fetchSemanticsNode())
        mainClock.autoAdvance = false
        try {
            runOnIdle { beats.clear() }
            card.performTouchInput { click() }
            mainClock.advanceTimeByFrame()
            // Reduced motion can fade or dismiss immediately, with no travel.
            if (scale != 0f) card.assertExists("Exit has an intermediate frame")
            if (scale == 0f && motionTagExists("definition")) {
                assertEquals("Reduced-motion exit does not move the card", bounds, screenBounds(card.fetchSemanticsNode()))
            }
            mainClock.advanceTimeBy(500)
            noCard()
        } finally {
            mainClock.autoAdvance = true
        }
        assertEquals("Close definition", listOf(Beat.Close), runOnIdle { beats.toList() })
    }

    private fun ComposeUiTest.cardEntrance(open: () -> Unit): Set<Int> {
        val card = motionTag("definition")
        val entrance = mutableSetOf<Int>()
        mainClock.autoAdvance = false
        try {
            open()
            waitUntil("The completed definition is ready to animate", 5_000) {
                mainClock.advanceTimeByFrame()
                motionTag("definition-text").isDisplayed()
            }
            repeat(24) {
                if (card.isDisplayed()) entrance += pixels(card).contentHashCode()
                mainClock.advanceTimeByFrame()
            }
        } finally {
            mainClock.autoAdvance = true
        }
        return entrance
    }

    private fun AndroidComposeUiTest<ComponentActivity>.openSaved(prefs: SharedPreferences, level: Level) {
        val store = ProgressStore(prefs, level.language)
        store.rememberLevel("endless:MEDIUM:0", level)
        f101App(prefs)
        f101Tap("mode:endless")
        await("wheel")
    }

    private fun ComposeUiTest.openEndless(prefs: SharedPreferences, language: String = "en"): Pair<Level, ProgressStore> {
        f101OpenEndless(Tier.EASY)
        await("wheel")
        val store = ProgressStore(prefs, language)
        return requireNotNull(store.activeRoute()?.let(store::level)) to store
    }

    private fun List<Placed>.firstPair(matches: (Placed, Placed) -> Boolean): Pair<Placed, Placed> =
        firstNotNullOf { a -> firstOrNull { b -> a != b && matches(a, b) }?.let { a to it } }

    private fun fixture(root: String, second: String, third: String): Level {
        fun crossings(word: String) = root.indices.flatMap { column ->
            word.indices.filter { word[it] == root[column] }.map { Placed(word, -it, column, 1) }
        }
        val (a, b) = crossings(second).firstNotNullOf { first ->
            crossings(third).firstOrNull { kotlin.math.abs(it.c - first.c) > 1 }?.let { first to it }
        }
        return Level(Tier.MEDIUM, root, root, listOf(Placed(root, 0, 0, 0), a, b),
            emptyList(), emptyList(), 0.0, 0, 0)
    }

    private fun ComposeUiTest.find(word: Placed) { motionTrace(word.word); assertWordLetters(word) }

    private fun ComposeUiTest.assertWordLetters(word: Placed) {
        word.cells().zip(word.word.uppercase().toList()).forEach { (cell, letter) ->
            motionTag(tag(cell)).assertTextEquals(letter.toString())
        }
    }

    private fun exclusive(level: Level, word: Placed) =
        word.cells().filter { cell -> level.words.count { cell in it.cells() } == 1 }

    private fun tag(cell: Cell) = "cell:${cell.r}:${cell.c}"
    private fun ComposeUiTest.tapCell(cell: Cell) = motionTag(tag(cell)).performTouchInput { click() }
    private fun ComposeUiTest.await(tag: String) =
        waitUntilAtLeastOneExists(hasTestTag(tag), 5_000, useUnmergedTree = true)

    private fun AndroidComposeUiTest<ComponentActivity>.pressBack() {
        val host = requireNotNull(activity)
        runOnUiThread { host.onBackPressedDispatcher.onBackPressed() }
        waitForIdle()
    }

    private fun ComposeUiTest.noCard() = motionTag("definition").assertDoesNotExist()
    private fun pixels(node: SemanticsNodeInteraction) = node.captureToImage().toPixelMap().buffer

    private val cardContents = hasTestTag("definition") or hasAnyAncestor(hasTestTag("definition"))

    private fun ComposeUiTest.expectCard(
        word: String, language: String, data: Map<String, Pair<String, String>> = definitions(language),
    ): Rect {
        val key = word.lowercase()
        val (source, value) = data.getValue(key)
        return if (source == "=") expectEntries(listOf("$key → $value" to data.getValue(value).second))
        else expectEntries(listOf(key to value))
    }

    private fun ComposeUiTest.expectEntries(expected: List<Pair<String, String>>): Rect {
        val card = motionTag("definition")
        waitUntil("Expected definition card for ${expected.map { it.first }}", 3_000) { motionTagExists("definition") }
        fun nodes(tag: String) = onAllNodes(cardContents and hasTestTag(tag), useUnmergedTree = true)
            .fetchSemanticsNodes()
        fun text(node: SemanticsNode) = node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("") { it.text }
        waitUntil("Definition text is loaded for ${expected.map { it.first }}", 5_000) {
            nodes("definition-text").any { text(it).isNotBlank() }
        }
        val words = nodes("definition-word")
        val texts = nodes("definition-text")
        assertEquals("No extra word headings", expected.size, words.size)
        assertEquals("No extra definition texts", expected.size, texts.size)
        assertEquals("The card contains exactly the expected headwords and definitions",
            expected.toSet(), words.map(::text).zip(texts.map(::text)).toSet())
        for ((word, body) in words.zip(texts)) {
            assertTrue("The definition text is below its word", screenBounds(word).bottom <= screenBounds(body).top + 1f)
        }
        return screenBounds(card.assertIsDisplayed().fetchSemanticsNode())
    }

    private fun spokenText(node: SemanticsNode) = f101Labels(node) + listOfNotNull(
        node.config.getOrNull(SemanticsProperties.StateDescription),
        node.config.getOrNull(SemanticsProperties.PaneTitle),
        node.config.getOrNull(SemanticsActions.OnClick)?.label,
        node.config.getOrNull(SemanticsActions.OnLongClick)?.label,
        node.config.getOrNull(SemanticsActions.Dismiss)?.label,
    ) + node.config.getOrNull(SemanticsActions.CustomActions).orEmpty().map { it.label }

    private fun screenBounds(node: SemanticsNode): Rect {
        val origin = node.layoutInfo.coordinates.localToScreen(Offset.Zero)
        return Rect(origin.x, origin.y, origin.x + node.size.width, origin.y + node.size.height)
    }

    private fun repository(): File = generateSequence(File(".").absoluteFile) { it.parentFile }
        .first { File(it, "design/definitions").isDirectory }

    private fun definitions(language: String, preferPackaged: Boolean = true): Map<String, Pair<String, String>> {
        val path = if (language == "ru") "ru/definitions.bin" else "definitions.bin"
        val root = repository()
        val source = File(root, "design/definitions/$language.tsv.gz")
        val packed = File(root, "app/src/main/assets/$path")
        val input = if (!preferPackaged && packed.isFile) packed.inputStream()
            else if (preferPackaged) runCatching { RuntimeEnvironment.getApplication().assets.open(path) }
                .getOrElse { source.inputStream() }
            else source.inputStream()
        return GZIPInputStream(input).bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.associate { line ->
                val (word, source, text) = line.split('\t', limit = 3)
                word to (source to text)
            }
        }
    }
}

@Implements(AssetManager::class)
class F106AssetOpenShadow : ShadowArscAssetManager14() {
    @RealObject private lateinit var assets: AssetManager

    @Implementation
    fun open(fileName: String, accessMode: Int): InputStream {
        fun original(): InputStream = Shadow.directlyOn(assets, AssetManager::class.java, "open",
            ClassParameter.from(String::class.java, fileName), ClassParameter.from(Int::class.javaPrimitiveType, accessMode))
        if (fileName != "definitions.bin" && !fileName.endsWith("/definitions.bin")) return original()
        val read = AssetRead(fileName)
        opens.add(read)
        gate?.await(15, java.util.concurrent.TimeUnit.SECONDS)
        val stream = original()
        read.size = stream.available().toLong()
        return object : FilterInputStream(stream) {
            override fun read(): Int = super.read().also { if (it >= 0) read.record(1) }
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                super.read(buffer, offset, length).also { if (it > 0) read.record(it.toLong()) }
        }
    }

    internal class AssetRead(val path: String) {
        val onMainThread = AtomicBoolean(Looper.myLooper() == Looper.getMainLooper())
        val bytesRead = AtomicLong()
        @Volatile var size = 0L

        fun record(count: Long) {
            if (Looper.myLooper() == Looper.getMainLooper()) onMainThread.set(true)
            bytesRead.addAndGet(count)
        }
    }

    companion object {
        @Volatile var gate: java.util.concurrent.CountDownLatch? = null
        internal val opens = ConcurrentLinkedQueue<AssetRead>()
    }
}
