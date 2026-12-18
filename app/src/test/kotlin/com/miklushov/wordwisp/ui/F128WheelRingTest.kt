package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.compose.ui.unit.dp
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.*
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ru-rRU-w390dp-h844dp-port-notnight-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F128WheelRingTest {
    @Test fun endlessSeven() = puzzle(false, seven)
    @Test fun endlessEight() = puzzle(false, eight)
    @Test fun dailySeven() = puzzle(true, seven)
    @Test fun dailyEight() = puzzle(true, eight)
    @Test fun bloomSevenToEight() = bloom(7)
    @Test fun bloomEightToEight() = bloom(8)

    @Test fun resizeDuringShuffleAndLetterReplacement() = runAndroidComposeUiTest<ComponentActivity> {
        val side = mutableStateOf(300.dp)
        val incoming = mutableStateOf(eight.wheel.uppercase())
        setContent {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                PlayArea(incoming.value, side.value, 390.dp, 48.dp, false, 0, rememberPalette(),
                    { _, _ -> }, Modifier, null, {}) { _, _, reply -> reply(Trace.None) }
            }
        }
        val monitor = Ring(this, "side")
        monitor.frames("initial", 1, settled = true)
        monitor.shuffleInMotion()
        runOnUiThread { side.value = 220.dp }
        monitor.frames("side change during shuffle", 60, settled = true)
        check(monitor.wheelWidth() == 220f)
        runOnUiThread { incoming.value = seven.wheel.uppercase() }
        monitor.frames("retained letters start gliding", 5)
        runOnUiThread { side.value = 320.dp }
        monitor.frames("side change while retained letters glide", 70, settled = true)
        check(monitor.wheelWidth() == 320f)
        monitor.assertLetters(seven.wheel)
        monitor.finish()
    }

    private val seven = board("столика", "лист", "стол")
    // Same letter multiset as the owner's screenshot.
    private val eight = board("листовка", "лист", "стол")

    private fun board(wheel: String, horizontal: String, vertical: String) =
        Level(Tier.MEDIUM, wheel, wheel, listOf(Placed(horizontal, 0, 0, 0),
            Placed(vertical, -3, 0, 1)), emptyList(), emptyList(), 0.0, 0, 0)

    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)

    private fun prepare(route: String, tapMode: Boolean = false): ProgressStore {
        check(prefs.edit().clear().putBoolean("yo", false).currentTestInstall().putString(LANGUAGE_KEY, "ru")
            .putLong(ENDLESS_SALT_KEY, 128L).putBoolean("tutorial-done", true).putBoolean("sound", false)
            .putBoolean("haptics", false).putBoolean("tapMode", tapMode).commit())
        val bloomPrefs = app.bloomPreferences(prefs)
        check(bloomPrefs.edit().clear().commit())
        return ProgressStore(prefs, "ru", bloomPrefs).also { it.openBoard(route) }
    }

    private fun puzzle(daily: Boolean, level: Level) = runEmptyComposeUiTest {
        val route = if (daily) "daily:2" else "endless:MEDIUM:1"
        val store = prepare(route, tapMode = true)
        val engine = app.assets.readEngine("ru")
        val next = if (level.wheel.length == 7) eight else seven
        // A saved list tall enough to exercise the popup's scroll container.
        val savedBonuses = "абвгдежзиклм".flatMap { a -> "абвгдежзиклм".map { b -> "слово$a$b" } }
        val overflowBoard = GameProgress(emptySet(), bonus = savedBonuses)
        if (!daily) {
            store.rememberLevel("endless:MEDIUM:2", next)
            store.saveProgress("endless:MEDIUM:2", overflowBoard, route, 1L)
        }
        store.rememberLevel(route, level)
        if (daily) store.saveProgress(route, overflowBoard, route, 1L)
        val bonus = "кот"
        check(engine.classify(level, bonus, emptySet()) == Trace.Bonus)
        restoreActivityWithSeededRoute().use { host ->
            waitUntilAtLeastOneExists(hasTestTag("wheel"), 15_000)
            waitForIdle()
            val monitor = Ring(this, "${route.substringBefore(':')}-${level.wheel.length}")
            monitor.common(level.wheel)

            monitor.tapWord(bonus)
            monitor.frames("bonus flight", 45, settled = true)
            check(store.progress(route, level).bonus.any { it.equals(bonus, ignoreCase = true) })
            // Lifecycle and size changes use the production Activity.
            monitor.shuffleInMotion()
            runOnUiThread { host.pause().stop() }
            monitor.frames("background", 6, wheelMayBeAbsent = true)
            runOnUiThread { host.restart().resume().visible() }
            monitor.frames("foreground", 60, settled = true)

            val width = monitor.wheelWidth()
            monitor.shuffleInMotion()
            runOnUiThread {
                val configuration = Configuration(host.get().resources.configuration)
                RuntimeEnvironment.setQualifiers("+w640dp-h320dp-land")
                host.configurationChange(configuration.apply {
                    orientation = Configuration.ORIENTATION_LANDSCAPE
                    screenWidthDp = 640
                    screenHeightDp = 320
                    smallestScreenWidthDp = 320
                })
            }
            monitor.frames("rotation and resize", 60, settled = true)
            check(monitor.wheelWidth() != width) { "Rotation did not change the measured wheel width" }

            monitor.shuffleInMotion()
            runOnUiThread { host.recreate() }
            monitor.until("Activity recreation", wheelMayBeAbsent = true) { monitor.wheelPresent() }
            monitor.frames("activity restored", 60, settled = true)
            monitor.assertLetters(level.wheel)

            if (!daily) {
                motionTag("hint").performClick()
                monitor.frames("hint pick mode", 8)
                motionTag("cell:0:1").performClick()
                monitor.frames("hint revealed", 45, settled = true)
                check(store.progress(route, level).hinted.contains(Cell(0, 1)))
            }
            monitor.tapWord("лист")
            monitor.frames("grid flight", 48, settled = true)
            check(store.progress(route, level).revealed.contains(Cell(0, 2)))

            if (!daily) {
                monitor.tapWord("стол")
                monitor.until("last grid flight and result", wheelMayBeAbsent = true) { motionTagExists("next") }
                monitor.frames("result", 40, wheelMayBeAbsent = true)
                motionTag("next").performClick()
                monitor.until("Next", wheelMayBeAbsent = true) { monitor.wheelPresent() }
                monitor.frames("next board", 65, settled = true)
                monitor.assertLetters(next.wheel)
            }
            monitor.shuffleInMotion()
            motionTag("bonus words").performClick()
            monitor.frames("open bonus panel during shuffle", 15)
            val scroll = onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange),
                useUnmergedTree = true).assertExists()
            val initialScroll = scroll.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
            scroll.performTouchInput { swipeUp() }
            monitor.frames("bonus panel scroll", 30, settled = true)
            check(scroll.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value() > initialScroll)
            monitor.finish()
        }
    }

    private fun bloom(size: Int) = runEmptyComposeUiTest {
        val store = prepare("bloom")
        val engine = app.assets.readEngine("ru")
        val now = 1_000_000L
        val stamp = Stamp(now, now, 1)
        check(SystemClock.setCurrentTimeMillis(now))
        check(Settings.Global.putInt(app.contentResolver, Settings.Global.BOOT_COUNT, 1))
        var fixture: Pair<BloomRun, String>? = null
        for (seed in 0L..24) {
            var run = BloomRun.start(engine, seed, now)
            for (step in 0 until 32) {
                val last = run.stage.words.indices.first { it !in run.solved }
                val word = run.stage.words[last].word
                val (next, event) = run.submit(engine, word, now)
                if (event.cleared && run.stage.wheel.length == size && next.stage.wheel.length == 8 &&
                    run.stage.wheel != next.stage.wheel) fixture = run to word
                run = next
                if (fixture != null) break
            }
            if (fixture != null) break
        }
        val (before, last) = checkNotNull(fixture) { "Missing Russian Bloom stage fixture for ${size}→8" }
        val after = before.submit(engine, last, now).first
        runBlocking {
            check(store.saveBloom(BloomSave(before, stamp),
                record = false, confirmed = null) != null)
        }
        restoreActivityWithSeededRoute().use {
            waitUntilAtLeastOneExists(hasTestTag("wheel"), 15_000)
            waitForIdle()
            val monitor = Ring(this, "bloom-$size")
            monitor.common(before.stage.wheel)
            val points = motionTracePoints(last)
            motionTag("wheel").performTouchInput {
                down(points.first())
                // A chord across the shuffled wheel can backtrack through the first letter.
                for (point in points.drop(1)) {
                    moveTo(center)
                    moveTo(point)
                }
                up()
            }
            var expectedTime = mainClock.currentTime
            try {
                waitUntil("Bloom stage ${after.stage.stage} is saved", 15_000) {
                    val saved = runBlocking { store.bloom()?.run?.stage == after.stage }
                    check(mainClock.currentTime == expectedTime) { "Bloom's clock advanced outside an explicit frame step" }
                    if (!saved) {
                        monitor.frames("Bloom stage save", 1)
                        expectedTime = mainClock.currentTime
                    }
                    saved
                }
            } catch (timeout: ComposeTimeoutException) {
                throw AssertionError("Bloom stage ${after.stage.stage} was not saved. Saved run = ${runBlocking { store.bloom()?.run }}", timeout)
            }
            monitor.until("Bloom stage clear") {
                monitor.letters().map { it.first }.sorted() == after.stage.wheel.uppercase().toList().sorted()
            }
            monitor.frames("Bloom wheel and board refit", 90, settled = true)
            monitor.assertLetters(after.stage.wheel)
            monitor.finish()
        }
    }

    private class Ring(private val test: ComposeUiTest, private val name: String) {
        private val letterTag = SemanticsMatcher("wheel letter slot") {
            it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("letter:") == true
        }
        private val failures = linkedMapOf<String, String>()
        private val lastBadFrame = mutableMapOf<String, Int>()
        private var frame = 0
        private var sampled = 0

        init { test.mainClock.autoAdvance = false }

        fun letters() = with(test) {
            onAllNodes(letterTag, useUnmergedTree = true).fetchSemanticsNodes().map { node ->
                val glyph = node.config[SemanticsProperties.Text].single().text.single()
                glyph to node
            }
        }

        fun assertLetters(wheel: String) {
            check(letters().map { it.first }.sorted() == wheel.uppercase().toList().sorted()) {
                "$name did not show the expected Russian wheel $wheel"
            }
        }

        private fun wheel() = test.onAllNodesWithTag("wheel", useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false).singleOrNull()

        fun wheelPresent() = wheel() != null

        fun wheelWidth() = checkNotNull(wheel()).boundsInRoot.width

        private fun positions() = letters().associate { (_, node) ->
            node.id to node.boundsInRoot.center
        }

        fun common(wheel: String) = with(test) {
            assertLetters(wheel)
            frames("initial", 1, settled = true)
            shuffleInMotion()
            motionTag("shuffle").performTouchInput { click() }
            frames("second shuffle tap mid-glide", 3)
            val origin = motionTag("wheel").fetchSemanticsNode().boundsInRoot.topLeft
            val target = letters().first().second.boundsInRoot.center - origin
            motionTag("wheel").performTouchInput { down(target) }
            frames("wheel down mid-glide", 2)
            motionTag("wheel").performTouchInput { moveTo(target + Offset(0f, 16f)) }
            frames("wheel drag mid-glide", 2)
            motionTag("wheel").performTouchInput { cancel() }
            frames("shuffle settled", 65, settled = true)
        }

        fun tapWord(word: String) = with(test) {
            val available = letters().toMutableList()
            for (glyph in word.uppercase()) {
                val (letter, node) = available.removeAt(available.indexOfFirst { it.first == glyph })
                motionTag(node.config[SemanticsProperties.TestTag]).performClick()
                frames("tap $letter", 2)
            }
            motionTag("submit").performClick()
        }

        fun shuffleInMotion() = with(test) {
            val original = positions()
            motionTag("shuffle").performTouchInput { click() }
            frames("shuffle", 6)
            val moving = positions()
            check(original.any { (letter, at) -> (moving.getValue(letter) - at).getDistance() > 4f }) {
                "$name shuffle did not visibly move the tagged glyphs"
            }
        }

        fun until(event: String, wheelMayBeAbsent: Boolean = false, condition: () -> Boolean) {
            repeat(180) {
                frames(event, 1, wheelMayBeAbsent = wheelMayBeAbsent)
                if (condition()) return
            }
            error("$name did not reach $event")
        }

        fun frames(event: String, count: Int, settled: Boolean = false, wheelMayBeAbsent: Boolean = false) = with(test) {
            repeat(count) { index ->
                mainClock.advanceTimeByFrame()
                frame++
                val wheel = wheel()
                if (wheel == null) {
                    check(wheelMayBeAbsent) { "$name wheel disappeared during $event at frame $frame" }
                    return@repeat
                }
                val bounds = wheel.boundsInRoot
                val density = test.density.density
                val wheelPx = bounds.width
                val touchTarget = 48f * density
                val shuffleDiameter = (if (wheelPx < 230f * density) 48f else 52f) * density
                val clearance = (touchTarget + shuffleDiameter) / kotlin.math.sqrt(2f) + 2f * density
                val radius = minOf((wheelPx - touchTarget) / 2, max(wheelPx * .32f, clearance))
                val nodes = letters()
                check(nodes.size in 7..8) { "$name has ${nodes.size} letter nodes at $event frame $frame" }
                check(nodes.map { it.second.config[SemanticsProperties.TestTag] }.toSet() ==
                    nodes.indices.map { "letter:$it" }.toSet()) { "$name has missing or repeated letter slots" }
                sampled++
                val vectors = nodes.map { (letter, node) ->
                    // An entering Bloom glyph has zero scale on its first frame, so its
                    // clipped semantics rectangle is empty. Its layer centre still exists.
                    val at = if (node.boundsInRoot.isEmpty) {
                        node.layoutInfo.coordinates.localToRoot(Offset(node.size.width / 2f, node.size.height / 2f))
                    } else node.boundsInRoot.center
                    val vector = at - bounds.center
                    val distance = vector.getDistance()
                    if (abs(distance - radius) > 1.5f || !distance.isFinite()) {
                        fail(event, "${node.config[SemanticsProperties.TestTag]} $letter at $at has radius $distance px, expected $radius ±1.5 px (wheel ${bounds.size})")
                    }
                    vector
                }
                if (settled && index == count - 1) {
                    val angles = vectors.map { atan2(it.y.toDouble(), it.x.toDouble()) }.sorted()
                    val gaps = (angles + (angles.first() + 2 * PI)).zipWithNext { a, b -> b - a }
                    val pitch = 2 * PI / nodes.size
                    if (gaps.any { abs(it - pitch) * radius > 3f }) fail(event, "settled angular gaps $gaps, expected $pitch rad")
                }
            }
        }

        private fun fail(event: String, detail: String) {
            lastBadFrame[event] = frame
            if (event !in failures) {
                failures[event] = "$event frame $frame (${test.mainClock.currentTime}ms): $detail"
                val folder = File(System.getenv("F128_EVIDENCE_DIR") ?: "build/f128-evidence")
                check(folder.mkdirs() || folder.isDirectory)
                val image = File(folder, "$name-frame-$frame.png")
                runCatching {
                    test.onNode(isRoot() and hasAnyDescendant(hasTestTag("wheel")), useUnmergedTree = true)
                        .captureToImage().asAndroidBitmap().let { bitmap ->
                        image.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                    }
                }.onFailure { println("$name could not capture frame $frame: $it") }
            }
        }

        fun finish() {
            println("$name inspected $sampled wheel frames ($frame clock steps)")
            assertTrue(failures.entries.joinToString("\n") { (event, first) ->
                "$first; last bad frame ${lastBadFrame.getValue(event)}"
            }, failures.isEmpty())
        }
    }
}
