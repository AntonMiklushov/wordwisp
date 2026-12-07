package com.miklushov.wordwisp.ui

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
import java.io.File
import java.time.Duration
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F195BloomUnsolvedTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val wall = 1796256000000L
    private val deadline = 300_000L
    private val english = "Not found"
    private val russian = "Не найдены"
    private val readingOrder = compareBy<Placed>({ it.r }, { it.c })

    @Test fun englishLiveExpiryListsExactlyTheGridWordsInReadingOrder() = liveExpiry("en", english)

    @Test fun russianLiveExpiryListsExactlyTheGridWordsInReadingOrder() = liveExpiry("ru", russian)

    private fun liveExpiry(language: String, heading: String) = f101Window(F101Window(390, 844, 1f, language)) { prefs ->
        val engine = context.assets.readEngine(language)
        val run = opening(engine, wall)
        val expected = run.stage.words.sortedWith(readingOrder).map { it.word }
        assertTrue("Fixture needs at least two words whose storage and reading orders differ",
            expected.size >= 2 && expected != run.stage.words.map { it.word })
        val elapsed = mutableLongStateOf(0)
        save(ProgressStore(prefs, language), run)
        setContent { App(engine, prefs, { launchDate }, { wall + elapsed.longValue }, { elapsed.longValue }, { null }) }
        await("wheel")
        runOnIdle { elapsed.longValue = deadline }
        await("bloom-result")
        assertPanel("live HP expiry ($language)", heading, expected)
    }

    @Test fun aReturningBonusAppearsOnlyBeforeItFillsItsSlot() = f101Window { prefs ->
        val engine = context.assets.readEngine("en")
        val (before, after, word) = returningBonus(engine)
        assertTrue("Bonus had never filled a slot before this stage", word in before.found &&
            before.stage.words.indexOfFirst { it.word == word } !in before.solved)
        val expectedBefore = expectedUnsolved(before)
        val expectedAfter = expectedUnsolved(after)
        assertTrue("The same nonfinal slot is filled without scoring twice",
            before.stage == after.stage && before.score == after.score && word in expectedBefore && word !in expectedAfter)
        assertTrue("The final board on both paths has an already filled word",
            before.solved.isNotEmpty() && expectedAfter.isNotEmpty())

        val afterPrefs = context.getSharedPreferences("f195-after-filling", Context.MODE_PRIVATE)
        check(afterPrefs.edit().clear().currentTestInstall().putString(LANGUAGE_KEY, "en")
            .putBoolean("sound", false).putBoolean("haptics", false).commit())
        save(ProgressStore(prefs), expire(before))
        save(ProgressStore(afterPrefs), expire(after))
        val filled = mutableStateOf(false)
        setContent {
            key(filled.value) {
                App(engine, if (filled.value) afterPrefs else prefs, { launchDate }, { wall }, { 0L }, { null })
            }
        }
        await("bloom-result")
        val first = panelWords(english, expectedBefore)
        runOnIdle { filled.value = true }
        await("bloom-result")
        val second = panelWords(english, expectedAfter)
        assertEquals("unfilled and filled returning bonus '$word'", listOf(expectedBefore, expectedAfter), listOf(first, second))
    }

    @Test fun noHeadingOrChipsWhenSavedFinalGridIsFull() = f101Window { prefs ->
        val engine = context.assets.readEngine("en")
        val run = opening(engine, wall)
        // Gameplay immediately advances a full board. The save reader still accepts a full finished board.
        val words = run.stage.words.map { it.word }
        val full = expire(run.copy(found = words.toSet(), solved = run.stage.words.indices.toSet(),
            words = words.size, longest = words.maxBy(String::length)))
        val store = ProgressStore(prefs)
        save(store, full)
        assertEquals(full, runBlocking { store.bloom()?.run })
        setContent { App(engine, prefs, { launchDate }, { wall }, { 0L }, { null }) }
        await("bloom-result")
        assertNoPanel(words)
        println("Full accepted result shows neither heading nor grid-word chips")
    }

    @Test fun tappingAnUnfoundChipOpensItsDefinition() = f101Window { prefs ->
        val engine = context.assets.readEngine("en")
        val definitions = context.assets.open("definitions.bin").let(::GZIPInputStream).bufferedReader().useLines { rows ->
            rows.map { it.split('\t', limit = 3) }.filter { it.size == 3 && it[1] != "=" }
                .associate { it[0] to it[2] }
        }
        val run = (0L..100L).asSequence().map { BloomRun.start(engine, it, wall) }
            .first { state -> state.stage.words.any { it.word in definitions } }
        val word = run.stage.words.first { it.word in definitions }.word
        save(ProgressStore(prefs), expire(run))
        setContent { App(engine, prefs, { launchDate }, { wall }, { 0L }, { null }) }
        await("bloom-result")
        val chip = onNode(inResult and hasText(word.uppercase(), ignoreCase = true) and hasClickAction(), useUnmergedTree = true)
        chip.assertExists("Missing actionable unfound chip for '$word'")
        chip.performScrollTo().performTouchInput { click() }
        await("definition")
        waitUntil("Definition text for '$word' loaded", 5_000) { motionTagExists("definition-text") }
        motionTag("definition-word").assertTextEquals(word)
        motionTag("definition-text").assertTextEquals(definitions.getValue(word))
    }

    @Test fun backgroundExpiryAndActivityRecreationShowTheSameFinalList() = runEmptyComposeUiTest {
        val prefs = context.getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)
        val bloom = context.bloomPreferences(prefs)
        check(bloom.edit().clear().commit())
        check(prefs.edit().clear().currentTestInstall().putString(LANGUAGE_KEY, "en")
            .putBoolean("tutorial-done", true).putBoolean("sound", false).putBoolean("haptics", false).commit())
        val store = ProgressStore(prefs, "en", bloom)
        val now = wallTimeMillis()
        val run = opening(context.assets.readEngine("en"), now)
        val expected = expectedUnsolved(run)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            await("home-screen")
            save(store, run, Stamp(now, SystemClock.elapsedRealtime(), context.bootCount()), open = false)
            f101Tap("mode:bloom")
            await("wheel")
            scenario.moveToState(Lifecycle.State.CREATED)
            ShadowSystemClock.advanceBy(Duration.ofMillis(deadline))
            assertNull("The checkpoint is still live before the Activity returns", runBlocking { store.bloom()?.run?.ended })
            scenario.moveToState(Lifecycle.State.RESUMED)
            await("bloom-result")
            val returned = panelWords(english, expected)
            val persisted = runBlocking { checkNotNull(store.bloom()).run }
            assertEquals("Finished checkpoint retains the final board", run.stage, persisted.stage)
            assertNotNull("Result persisted the end", persisted.ended)
            scenario.recreate()
            await("bloom-result")
            assertEquals("return from background and recreated Activity", listOf(expected, expected),
                listOf(returned, panelWords(english, expected)))
        }
    }

    @Test fun englishPanelWrapsAndAnimatesAt320DpWithLargeText() =
        narrowPanel("en", english, listOf("triangle", "integral", "altering", "relating"))

    @Test fun russianPanelWrapsAndAnimatesAt320DpWithLargeText() =
        narrowPanel("ru", russian, listOf("картина", "картин", "крантик", "нитка"))

    private fun narrowPanel(language: String, heading: String, words: List<String>) = f101Window(
        F101Window(320, 640, 1.3f, language)
    ) { prefs ->
        val engine = context.assets.readEngine(language)
        val start = opening(engine, wall)
        val run = start.copy(stage = start.stage.copy(words = words.mapIndexed { row, word ->
            Placed(word, row, 0, 0)
        }))
        save(ProgressStore(prefs, language), expire(run))
        mainClock.autoAdvance = false
        setContent { App(engine, prefs, { launchDate }, { wall }, { 0L }, { null }) }
        waitUntil("first Bloom result frame", 10_000) {
            if (motionTagExists("bloom-result")) true else { mainClock.advanceTimeByFrame(); false }
        }
        // Semantic visibility alone cannot see the alpha of the result's graphics layer.
        val expected = expectedUnsolved(run)
        val animatedLabels = listOf(heading, expected.first())
        val nodes = animatedLabels.map { onNode(inResult and hasText(it, ignoreCase = true), useUnmergedTree = true) }
        fun contrast(node: SemanticsNodeInteraction): Float {
            if (!node.isDisplayed()) return 0f
            val image = node.captureToImage().toPixelMap()
            val light = (0 until image.height).flatMap { y -> (0 until image.width).map { x -> image[x, y].luminance() } }
            return light.max() - light.min()
        }
        val first = nodes.map(::contrast)
        val during = List(40) {
            mainClock.advanceTimeByFrame()
            nodes.map(::contrast)
        }
        mainClock.advanceTimeBy(500)
        assertPanel("settled entrance", heading, expected)
        val chips = checkNotNull(panelChips(heading, expected))
        assertTrue("Chips should wrap at 320 dp: ${chips.map { it.positionInRoot }}",
            chips.map { it.positionInRoot.y }.distinct().size > 1)
        chips.forEach { chip ->
            assertTrue("Chip is outside the 320 dp window: ${labels(chip)} at ${chip.positionInRoot}",
                chip.positionInRoot.x >= 0 && chip.positionInRoot.x + chip.size.width <= 320)
        }
        val settled = nodes.map(::contrast)
        for ((index, label) in animatedLabels.withIndex()) {
            val samples = during.map { it[index] }
            val final = settled[index]
            assertTrue("'$label' should have visible ink at rest, contrast=$final", final > .1f)
            assertTrue("'$label' fully visible on first result frame, contrast=${first[index]} vs $final",
                first[index] < final * .9f)
            assertTrue("'$label' skipped intermediate visibility: ${first[index]} -> $samples -> $final",
                samples.any { it > .02f && it < final * .9f })
        }
    }

    @Test fun startOverShowsOnlyAFreshBoard() = f101Window { prefs ->
        val engine = context.assets.readEngine("en")
        val run = opening(engine, wall)
        val store = ProgressStore(prefs)
        save(store, run)
        setContent { App(engine, prefs, { launchDate }, { wall }, { 0L }, { null }) }
        await("wheel")
        f101Tap("game-menu")
        await("menu-restart")
        f101Tap("menu-restart")
        waitUntil("fresh Bloom run saved", 10_000) { runBlocking { store.bloom()?.run?.seed } != run.seed }
        motionTag("wheel").assertIsDisplayed()
        motionTag("bloom-result").assertDoesNotExist()
        onNodeWithText(english).assertDoesNotExist()
        onNodeWithText(russian).assertDoesNotExist()
        assertEquals("Start over records the abandoned run", listOf(run.score), store.bloomScores(run.tier).map { it.score })
        println("Start over recorded the old run and showed a fresh wheel without a result")
    }

    @Test fun chaosGridWordsAppearInFdroidAndPlayNeverStartsAChaoticRun() = f101Window(
        if (BuildConfig.FLAVOR == "play") F101Window(390, 844, 1f, "en") else F101Window(300, 844, 1.3f, "en"),
    ) { prefs ->
        val engine = context.assets.readEngine("en")
        val store = ProgressStore(prefs)
        check(prefs.edit().putBoolean("chaos", true).commit())
        val elapsed = mutableLongStateOf(0)
        if (BuildConfig.FLAVOR == "play") {
            setContent { App(engine, prefs, { launchDate }, { wall }, { 0L }, { null }) }
            f101Tap("mode:bloom")
            await("wheel")
            assertFalse("Play must start a normal run even with chaos enabled in preferences",
                runBlocking { checkNotNull(store.bloom()).run.chaotic })
            println("Play ignored the chaos preference and started an ordinary run")
        } else {
            val run = chaoticFixture(engine)
            save(store, run)
            setContent { App(engine, prefs, { launchDate }, { wall + elapsed.longValue }, { elapsed.longValue }, { null }) }
            await("wheel")
            runOnIdle { elapsed.longValue = deadline }
            await("bloom-result")
            val expected = expectedUnsolved(run)
            assertPanel("F-Droid chaos board", english, expected)
            val rows = checkNotNull(panelChips(english, expected)).groupBy { it.positionInRoot.y }
            assertTrue("On a narrow window, the chips must wrap into rows of adjacent chips: ${rows.keys}",
                rows.size > 1 && rows.values.any { it.size > 1 })
        }
    }

    private fun chaoticFixture(engine: Engine): BloomRun {
        val path = "tools/data/grid/chaos-en.txt"
        val chaos = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, path) }.first(File::isFile).readLines().toSet()
        for (seed in 0L until 100) {
            var run = BloomRun.start(engine, seed, wall, Tier.MEDIUM, chaotic = true)
            repeat(20) {
                if (expectedUnsolved(run).any { it in chaos }) return run
                val stage = run.stage
                for (slot in stage.words) {
                    if (run.stage != stage) break
                    run = run.submit(engine, slot.word, run.at).first
                }
                assertNotEquals("Fixture clears the chaotic stage", stage, run.stage)
            }
        }
        error("No chaotic fixture run placed an unfound curated chaos word")
    }

    @Test fun guardKeepsBonusPanelScoreAndPlayAgain() = f101Window { prefs ->
        val engine = context.assets.readEngine("en")
        val (start, word) = (0L..100L).asSequence().map { BloomRun.start(engine, it, wall) }.mapNotNull { run ->
            val letters = run.stage.wheel
            val bonus = letters.indices.asSequence().flatMap { a -> letters.indices.asSequence().flatMap { b ->
                letters.indices.asSequence().filter { c -> a != b && b != c && a != c }
                    .map { c -> "${letters[a]}${letters[b]}${letters[c]}" }
            } }.firstOrNull { candidate -> run.stage.words.none { it.word == candidate } && engine.accepts(candidate) }
            bonus?.let { run to it }
        }.first()
        val (scored, trace) = start.submit(engine, word, start.at)
        assertEquals(Trace.Bonus, trace.trace)
        assertTrue(scored.score > 0)
        val elapsed = mutableLongStateOf(0)
        val store = ProgressStore(prefs)
        save(store, scored)
        setContent { App(engine, prefs, { launchDate }, { wall + elapsed.longValue }, { elapsed.longValue }, { null }) }
        await("wheel")
        motionTag("score").assertTextEquals(scored.score.toString())
        f101Tap("bonus words")
        onNodeWithText("Bonus words", useUnmergedTree = true).assertIsDisplayed()
        assertEquals(listOf(word.uppercase()), onAllNodesWithTag("bonus-word", useUnmergedTree = true)
            .fetchSemanticsNodes().flatMap(::labels))
        motionTag("bonus words").performClick()
        onNodeWithText("Bonus words", useUnmergedTree = true).assertDoesNotExist()
        runOnIdle { elapsed.longValue = deadline }
        await("bloom-result")
        motionTag("score").assertTextEquals(scored.score.toString())
        onNode(inResult and hasText("Bonus words"), useUnmergedTree = true).assertDoesNotExist()
        motionTag("bloom-again").assertTextEquals("Play again")
        f101Tap("bloom-again")
        await("wheel")
        val fresh = runBlocking { checkNotNull(store.bloom()).run }
        assertNotEquals(scored.seed, fresh.seed)
        motionTag("score").assertTextEquals("0")
        motionTag("bloom-result").assertDoesNotExist()
        f101Tap("bonus words")
        onNodeWithText("No bonus words yet", useUnmergedTree = true).assertIsDisplayed()
        assertEquals(listOf(scored.score), store.bloomScores(scored.tier).map { it.score })
        println("Bonus '$word', score ${scored.score}, Play again and fresh score 0")
    }

    private fun opening(engine: Engine, now: Long): BloomRun {
        val run = BloomRun.start(engine, 42, now)
        return run.copy(stage = run.stage.copy(words = run.stage.words.sortedWith(readingOrder).reversed()))
    }

    private fun returningBonus(engine: Engine): Triple<BloomRun, BloomRun, String> {
        for (seed in listOf(27L) + (0L..15L)) {
            var run = BloomRun.start(engine, seed, wall)
            repeat(40) {
                val stage = run.stage
                for ((index, slot) in stage.words.withIndex()) {
                    if (index in run.solved || slot.word !in run.found || run.solved.isEmpty()) continue
                    val filled = run.submit(engine, slot.word, run.at).first
                    if (filled.stage == stage && index in filled.solved) return Triple(run, filled, slot.word)
                }
                val next = engine.bloomNext(seed, stage, run.tier, run.chaotic)
                val wheel = stage.wheel.groupingBy { it }.eachCount()
                val candidate = next.added.firstOrNull { word ->
                    word !in run.found && engine.accepts(word) &&
                        word.groupingBy { it }.eachCount().all { (letter, count) -> count <= wheel.getOrDefault(letter, 0) }
                }
                if (candidate != null) {
                    val (scored, event) = run.submit(engine, candidate, run.at)
                    assertEquals(Trace.Bonus, event.trace)
                    run = scored
                }
                for (slot in stage.words) {
                    if (run.stage != stage) break
                    run = run.submit(engine, slot.word, run.at).first
                }
                assertNotEquals("Fixture clears its stage", stage, run.stage)
            }
        }
        error("No prior bonus became a nonfinal grid slot in the fixture runs")
    }

    private fun expectedUnsolved(run: BloomRun) =
        run.stage.words.filterIndexed { i, _ -> i !in run.solved }.sortedWith(readingOrder).map { it.word }

    private fun expire(run: BloomRun) = run.advance(run.at + deadline).also { assertNotNull(it.ended) }

    private fun save(store: ProgressStore, run: BloomRun, stamp: Stamp = Stamp(run.at, 0, null), open: Boolean = true) {
        if (open) store.openBoard("bloom")
        assertNotNull(runBlocking { store.saveBloom(BloomSave(run, stamp), false, null) })
    }

    private val inResult = hasAnyAncestor(hasTestTag("bloom-result"))

    private fun ComposeUiTest.await(tag: String) {
        waitUntil("Bloom shows '$tag'", 10_000) { motionTagExists(tag) }
        waitForIdle()
    }

    private fun labels(node: SemanticsNode) =
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

    private fun LayoutInfo.ancestors() = generateSequence(this) { it.parentInfo }

    private fun ComposeUiTest.panelWords(heading: String, expected: List<String>): List<String>? =
        panelChips(heading, expected)?.flatMap(::labels)?.map(String::lowercase)

    private fun ComposeUiTest.panelChips(heading: String, expected: List<String>): List<SemanticsNode>? {
        val nodes = onAllNodes(inResult, useUnmergedTree = true).fetchSemanticsNodes()
        val title = nodes.singleOrNull { labels(it) == listOf(heading) } ?: return null
        val expectedLabels = expected.toSet()
        val knownChips = nodes.filter { node -> labels(node).singleOrNull()?.lowercase() in expectedLabels }
        if (knownChips.isEmpty()) return emptyList()
        val panel = title.layoutInfo.ancestors().first { parent ->
            knownChips.all { parent in it.layoutInfo.ancestors() }
        }
        return nodes.filter { it != title && labels(it).isNotEmpty() && panel in it.layoutInfo.ancestors() }
            .sortedWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x }))
    }

    private fun ComposeUiTest.assertPanel(source: String, heading: String, expected: List<String>) {
        assertEquals("$source under '$heading' (null means heading absent)", expected, panelWords(heading, expected))
    }

    private fun ComposeUiTest.assertNoPanel(words: List<String>) {
        for (label in listOf(english, russian) + words) {
            onNode(inResult and hasText(label, ignoreCase = true), useUnmergedTree = true).assertDoesNotExist()
        }
    }
}
