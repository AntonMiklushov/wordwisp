package com.miklushov.wordwisp.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.*
import java.awt.image.BufferedImage
import java.io.File
import java.time.ZoneId
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

/** Renders the store listing images; design/fdroid/README.md has the command. */
@OptIn(ExperimentalTestApi::class, ExperimentalRoborazziApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StoreShotsTest(private val locale: String) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun locales() = listOf("en-US", "ru")
    }

    private val language = locale.take(2)
    private val prefix = if (language == "ru") "ru:" else ""
    // Days whose Medium Daily has ordinary bonus words.
    private val day = if (language == "ru") 19 else 9
    private val date = dailyDate(day)
    private val wall = date.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val dailyKey = dailyKey(day, Tier.MEDIUM)
    private val endlessKey = "endless:MEDIUM:23"
    private val settings = GameSettings(theme = "light", sound = false, haptics = false)

    // 640 dp is too short for all of Home: scroll the header out whole, so that the slider shows and nothing is cut at the top.
    @Test fun home() = phone("01-home", "home-screen", act = {
        val top = onNodeWithTag("daily-card", true).fetchSemanticsNode().boundsInRoot.top
        onNode(hasScrollAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, top - 8 * 3) }
    }) { engine, store ->
        val daily = store.daily(engine, Tier.MEDIUM, day, dailyKey)
        store.markPlayed(day, Tier.MEDIUM)
        val found = daily.words.take(3).flatMap { it.cells() }.toSet()
        store.saveProgress(dailyKey, GameProgress(found, inputDate = date), dailyKey, 40_000)
        store.closeBoard()
    }

    @Test fun puzzle() = phone("02-puzzle", "wheel", act = { store ->
        val word = checkNotNull(store.level(endlessKey)).words.maxBy { it.word.length }.word
        trace(word.dropLast(1), toward = word.last())
    }) { engine, store ->
        val level = store.endless(engine, Tier.MEDIUM, 23)
        // The longest word stays open for the finger; every other one of the rest is filled.
        val open = level.words.maxBy { it.word.length }
        val found = (level.words - open).filterIndexed { i, _ -> i % 2 == 0 }.flatMap { it.cells() }.toSet()
        val bonus = bonusWords(engine, level.wheel, level.words, 2).map(String::uppercase)
        store.saveProgress(endlessKey, GameProgress(found, bonus = bonus), endlessKey, 70_000)
    }

    @Test fun bloom() = phone("03-bloom", "wheel") { engine, store -> saveBloom(store, bloomRun(engine)) }

    @Test fun bloomResult() = phone("04-bloom-result", "bloom-result") { engine, store ->
        val run = bloomRun(engine).let { it.advance(it.at + 600_000) }
        assertTrue(run.stage.words.size - run.solved.size in 2..4)
        saveBloom(store, run)
    }

    @Test fun customGrid() = phone("05-custom-grid", "custom-screen") { engine, store ->
        // Three words across and three down, like a window frame.
        val shape = (0..6).flatMap { r -> (1..7).map { c -> Cell(r, c) } }
            .filter { it.r in 1..5 && (it.r % 2 == 1 || it.c % 3 == 1) }.toSet()
        assertEquals(emptyList<ShapeError>(), engine.shapeErrors(shape))
        store.saveEditorShape(shape)
        store.openBoard("custom")
    }

    @Test fun result() = phone("06-result", "result") { engine, store ->
        val level = store.daily(engine, Tier.MEDIUM, day, dailyKey)
        store.markPlayed(day, Tier.MEDIUM)
        val bonus = bonusWords(engine, level.wheel, level.words, 4).map(String::uppercase)
        val cells = level.words.flatMap { it.cells() }.toSet()
        store.finish(dailyKey, day, date, GameProgress(cells, bonus = bonus, inputDate = date, dailyEligible = true), 154_000)
        store.openBoard(dailyKey)
    }

    private fun phone(
        name: String, tag: String, act: ComposeUiTest.(ProgressStore) -> Unit = {},
        seed: suspend (Engine, ProgressStore) -> Unit,
    ) = shot("phoneScreenshots/$name.png", "w360dp-h640dp-port-notnight-xxhdpi", 1080, 1920) { engine, write ->
        val prefs = requireNotNull(activity).getSharedPreferences("store-shot", Context.MODE_PRIVATE)
        check(prefs.edit().clear().currentTestInstall().putString(LANGUAGE_KEY, language)
            .putBoolean("tutorial-done", true).putLong(ENDLESS_SALT_KEY, 7)
            .putInt("${prefix}index:MEDIUM", 23)
            .putString("${prefix}bloom-top", """[[2140,"2026-12-09"],[1685,"2026-12-06"],[1210,"2026-12-03"],[760,"2026-12-01"]]""")
            .commit())
        val store = ProgressStore(prefs, language)
        store.saveSettings(settings)
        // A streak of five days up to yesterday.
        for (past in day - 5 until day) {
            store.markPlayed(past)
            store.finish("daily:$past", past, dailyDate(past), GameProgress(emptySet()), 95_000)
        }
        runBlocking { seed(engine, store) }
        setContent { App(engine, prefs, { date }, { wall }, { 0L }, { null }) }
        waitUntil("'$tag' shows", 30_000) { onAllNodesWithTag(tag, true).fetchSemanticsNodes().isNotEmpty() }
        settle()
        act(store)
        settle()
        write()
    }

    private fun shot(
        file: String, window: String, width: Int, height: Int, retouch: (BufferedImage) -> Unit = {},
        body: AndroidComposeUiTest<ComponentActivity>.(Engine, () -> Unit) -> Unit,
    ) {
        assumeTrue("Set -Dwordwisp.storeShots=true to render", System.getProperty("wordwisp.storeShots") == "true")
        val target = File("../fastlane/metadata/android/$locale/images/$file").absoluteFile
        target.parentFile!!.mkdirs()
        RuntimeEnvironment.setQualifiers("${if (language == "ru") "ru-rRU" else "en-rUS"}-$window")
        runAndroidComposeUiTest<ComponentActivity> {
            val host = requireNotNull(activity)
            runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
            body(host.assets.readEngine(language)) {
                onRoot().captureRoboImage(target, RoborazziOptions(taskType = RoborazziTaskType.Record))
            }
        }
        // Google Play takes 24-bit PNG only, without alpha.
        val image = ImageIO.read(target)
        assertEquals("$file size", width to height, image.width to image.height)
        val opaque = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        opaque.createGraphics().apply { drawImage(image, 0, 0, null); dispose() }
        retouch(opaque)
        check(ImageIO.write(opaque, "png", target))
    }

    private fun ComposeUiTest.settle() {
        waitForIdle()
        mainClock.advanceTimeBy(3_000)
        waitForIdle()
    }

    /** Drags over [word] on the wheel and keeps the finger down, on its way to [toward] when given. */
    private fun ComposeUiTest.trace(word: String, toward: Char? = null) {
        fun bounds(tag: String) = onNodeWithTag(tag, true).fetchSemanticsNode().boundsInRoot
        val origin = bounds("wheel").topLeft
        val letters = generateSequence(0) { it + 1 }.map { "letter:$it" }
            .takeWhile { onAllNodesWithTag(it, true).fetchSemanticsNodes().isNotEmpty() }.map { tag ->
                onNodeWithTag(tag, true).fetchSemanticsNode().config[SemanticsProperties.Text]
                    .single().text.single().lowercaseChar() to bounds(tag).center - origin
            }.toList()
        val free = letters.toMutableList()
        fun take(letter: Char) = free.removeAt(free.indexOfFirst { it.first == letter.lowercaseChar() }).second
        val points = word.map(::take)
        onNodeWithTag("wheel").performTouchInput {
            down(points.first())
            for ((from, to) in points.zipWithNext()) for (i in 1..8) moveTo(from + (to - from) * (i / 8f))
            if (toward != null) moveTo(points.last() + (take(toward) - points.last()) * .5f)
        }
        settle()
        onNodeWithText(word.uppercase(), useUnmergedTree = true).assertExists("The drag did not spell '$word'")
    }

    private fun bonusWords(engine: Engine, wheel: String, grid: List<Placed>, count: Int): List<String> {
        fun spell(left: String, made: String): Sequence<String> = sequence {
            if (made.length >= 3) yield(made)
            if (made.length < 6) for (i in left.indices) yieldAll(spell(left.removeRange(i, i + 1), made + left[i]))
        }
        val taken = grid.map { it.word }.toSet()
        return spell(wheel.lowercase(), "").distinct().filter { it !in taken && engine.accepts(it) && engine.wordRank(it) > 0 }
            .sortedWith(compareBy({ it.length < 4 }, engine::wordRank)).take(count).toList().also { assertTrue("Bonus words: $it", it.size >= 2) }
    }

    /** Four cleared stages and part of the fifth, with two or three words left and the bar partly drained. */
    private fun bloomRun(engine: Engine): BloomRun {
        for (seed in 1L..2_000L) {
            var run = BloomRun.start(engine, seed, wall - 200_000)
            fun ordinary() = run.stage.words.all { it.word != "мат" && engine.wordRank(it.word) in 1..if (language == "ru") 12_000 else 6_000 }
            fun submit(word: String) { run = run.submit(engine, word, run.at + 4_000).first }
            while (run.stage.stage < 5 && run.ended == null) {
                val stage = run.stage
                for (slot in stage.words) if (run.stage == stage) submit(slot.word)
            }
            val stage = run.stage
            for (slot in stage.words) if (stage.words.size - run.solved.size > 3) submit(slot.word)
            if (run.ended == null && run.stage == stage && ordinary() && stage.words.size >= 6 && stage.words.size - run.solved.size in 2..3) {
                for (word in bonusWords(engine, stage.wheel, stage.words, 2)) submit(word)
                return run.copy(hp = .56)
            }
        }
        error("No fitting Bloom run")
    }

    private suspend fun saveBloom(store: ProgressStore, run: BloomRun) {
        store.openBoard("bloom")
        assertNotNull(store.saveBloom(BloomSave(run, Stamp(wall, 0, null)), run.ended != null, null))
    }

    @Test fun featureGraphic() = shot("featureGraphic.png", "w512dp-h250dp-land-notnight-xhdpi", 1024, 500, ::glow) { _, write ->
        val russian = language == "ru"
        val word = if (russian) "слово" else "wisp"
        val wheel = if (russian) "СЛОВО" else "WISPE"
        val grid = if (russian) listOf(Placed(word, 0, 0, 0), Placed("соло", 0, 0, 1), Placed("вол", 0, 3, 1))
            else listOf(Placed(word, 0, 0, 0), Placed("wise", 0, 0, 1), Placed("pew", 0, 3, 1), Placed("spew", 2, 0, 0))
        setContent {
            CompositionLocalProvider(LocalGameSettings provides settings) { FeatureGraphic(wheel, word, grid) }
        }
        settle()
        trace(word)
        write()
    }

    /** Spreads the trail's color softly over the bare wheel disc around it. */
    private fun glow(image: BufferedImage) {
        // The disc in pixels: the wheel starts 104 px in and is 400 px wide.
        val cx = 304
        val cy = 250
        val r = 193
        val disc = (cy - r..cy + r).flatMap { y -> (cx - r..cx + r).map { x -> x to y } }
            .filter { (x, y) -> (x - cx) * (x - cx) + (y - cy) * (y - cy) < r * r }
        fun channels(rgb: Int) = intArrayOf(rgb shr 16 and 255, rgb shr 8 and 255, rgb and 255)
        // The two commonest colors on the disc are its surface and the trail.
        val (surface, trail) = disc.groupingBy { (x, y) -> image.getRGB(x, y) }.eachCount()
            .entries.sortedByDescending { it.value }.take(2).map { channels(it.key) }
        fun near(x: Int, y: Int, color: IntArray) = channels(image.getRGB(x, y)).indices
            .all { abs(channels(image.getRGB(x, y))[it] - color[it]) <= 3 }
        var light = Array(image.height) { y -> FloatArray(image.width) { x -> if (near(x, y, trail)) 1f else 0f } }
        // Three box blurs are close to a Gaussian one.
        repeat(6) { pass ->
            val from = light
            light = Array(image.height) { y -> FloatArray(image.width) { x ->
                var sum = 0f
                for (d in -10..10) sum += if (pass % 2 == 0) from[y].getOrElse(x + d) { 0f } else from.getOrNull(y + d)?.get(x) ?: 0f
                sum / 21
            } }
        }
        for ((x, y) in disc.filter { (x, y) -> near(x, y, surface) }) {
            val amount = (light[y][x] * 1.7f).coerceAtMost(.9f)
            val mixed = IntArray(3) { (surface[it] + (trail[it] - surface[it]) * amount).toInt() }
            image.setRGB(x, y, mixed[0] shl 16 or (mixed[1] shl 8) or mixed[2])
        }
    }

    @Composable
    private fun FeatureGraphic(wheel: String, word: String, grid: List<Placed>) {
        val p = rememberPalette()
        val side = 200.dp
        val wordHeight = 44.dp
        Row(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(lerp(p.bg, p.accent, .3f), lerp(p.bg, p.accent, .75f))))
            // A tenth of the width stays clear at each edge: Play may crop it.
            .padding(horizontal = 52.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            // The circle cuts off the word pill and the corner controls, which carry text.
            Box(Modifier.size(side).clip(CircleShape)) {
                PlayArea(wheel, side, cornerControlsWidth(side), wordHeight, false, 0, p, { _, _ -> },
                    Modifier.wrapContentSize(Alignment.TopCenter, unbounded = true).offset(y = -wordHeight),
                    onHint = null, onBonus = {}) { _, _, _ -> }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Label("Wordwisp", 36, p.ink, bold = true, fixed = true)
                val unit = 27.dp
                val cells = grid.flatMap { it.cells() }.toSet()
                val letters = grid.first().cells().zip(word.uppercase().toList())
                Box(Modifier.size(unit * (cells.maxOf { it.c } + 2), unit * (cells.maxOf { it.r } + 2))
                    .background(p.bg, RoundedCornerShape(22.dp))) {
                    Canvas(Modifier.matchParentSize()) {
                        drawGridPreview(cells, p.strong, unit.toPx()) { cell, _ -> if (letters.any { it.first == cell }) 1f else 0f }
                    }
                    for ((cell, letter) in letters) Box(Modifier.offset(unit / 2 + unit * cell.c, unit / 2 + unit * cell.r)
                        .size(unit * .84f), contentAlignment = Alignment.Center) {
                        Label(letter.toString(), 15, p.onAccent, bold = true, fixed = true)
                    }
                }
            }
        }
    }
}
