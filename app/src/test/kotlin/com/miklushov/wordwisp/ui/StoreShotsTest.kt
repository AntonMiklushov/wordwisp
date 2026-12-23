package com.miklushov.wordwisp.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.R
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
    private val ru = language == "ru"
    private val prefix = if (ru) "ru:" else ""
    // Days whose Daily has ordinary words.
    private val day = if (ru) 20 else 16
    private val date = dailyDate(day)
    private val wall = date.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val settings = GameSettings(theme = "light", sound = false, haptics = false)
    private fun <T> pick(english: T, russian: T) = if (ru) russian else english

    @Test fun trace() {
        val (index, word) = pick(24 to "solid", 20 to "мечта")
        val screen = screen(Tier.EASY, "wheel", index = index, act = { trace(word.dropLast(1), toward = word.last()) }) { engine, store ->
            store.endless(engine, Tier.EASY, index, open = setOf(word) + pick(setOf("oil", "sod"), setOf("тема")))
        }
        poster("01-trace", Tier.EASY, pick("Connect\nthe letters", "Соединяйте\nбуквы"), listOf(screen), letters = word)
    }

    @Test fun difficulties() = poster("02-difficulties", null, pick("Four levels\nof difficulty", "Четыре\nсложности"),
        Tier.entries.map { tier -> screen(tier, "home-screen", seed = ::home) })

    @Test fun daily() = poster("03-daily", Tier.MEDIUM, pick("A new crossword\nevery day", "Новый кроссворд\nкаждый день"),
        listOf(screen(Tier.MEDIUM, "home-screen", seed = ::home)))

    @Test fun bloom() = poster("04-bloom", Tier.HARD, pick("The grid grows\nas you play", "Сетка растёт,\nпока вы играете"),
        listOf(screen(Tier.HARD, "wheel") { engine, store -> saveBloom(store, bloomRun(engine)) }))

    @Test fun customGrid() = poster("05-custom-grid", Tier.EXPERT, pick("Draw\nyour own grid", "Нарисуйте\nсвою сетку"),
        listOf(screen(Tier.EXPERT, "custom-screen") { engine, store ->
            // Three words across and three down, like a window frame.
            val shape = (0..6).flatMap { r -> (1..7).map { c -> Cell(r, c) } }
                .filter { it.r in 1..5 && (it.r % 2 == 1 || it.c % 3 == 1) }.toSet()
            assertEquals(emptyList<ShapeError>(), engine.shapeErrors(shape))
            store.saveEditorShape(shape)
            store.openBoard("custom")
        }))

    @Test fun definition() {
        val (index, word) = pick(31 to "tourist", 21 to "креветка")
        val key = "endless:EXPERT:$index"
        val screen = screen(Tier.EXPERT, "wheel", "dark", index, act = { store ->
            val words = checkNotNull(store.level(key)).words
            val cell = words.first { it.word == word }.cells().first { cell -> words.count { cell in it.cells() } == 1 }
            onNodeWithTag("cell:${cell.r}:${cell.c}", true).performClick()
        }) { engine, store -> store.endless(engine, Tier.EXPERT, index, open = pick(setOf("trust", "stir"), setOf("ветер", "вера"))) }
        poster("06-definition", Tier.EXPERT, pick("Tap a word,\nlearn its meaning", "Узнайте,\nчто значит слово"), listOf(screen), theme = "dark")
    }

    @Test fun bloomResult() = poster("07-bloom-result", Tier.HARD, pick("Beat\nyour best", "Побейте\nсвой рекорд"),
        listOf(screen(Tier.HARD, "bloom-result") { engine, store ->
            val run = bloomRun(engine).let { it.advance(it.at + 600_000) }
            assertTrue(run.stage.words.size - run.solved.size in 2..4)
            saveBloom(store, run)
        }))

    @Test fun offline() = poster("08-offline", Tier.EASY, pick("No internet\nNo ads, no sign-up", "Без интернета\nи без рекламы"),
        listOf(screen(Tier.EASY, "settings-screen") { _, store ->
            store.saveSettings(settings.copy(sound = true, haptics = true))
            store.openBoard("settings")
        }))

    /** Today's Daily half done on every difficulty. */
    private suspend fun home(engine: Engine, store: ProgressStore) {
        for (tier in Tier.entries) {
            val key = dailyKey(day, tier)
            val level = store.daily(engine, tier, day, key)
            store.markPlayed(day, tier)
            store.saveProgress(key, GameProgress(level.words.take(level.words.size / 2).flatMap { it.cells() }.toSet(), inputDate = date), key, 40_000)
        }
        store.closeBoard()
    }

    /** Opens an Endless board with every word but [open] filled. */
    private suspend fun ProgressStore.endless(engine: Engine, tier: Tier, index: Int, open: Set<String>) {
        val key = "endless:${tier.name}:$index"
        val found = endless({ engine }, tier, index).words.filter { it.word !in open }.flatMap { it.cells() }.toSet()
        saveProgress(key, GameProgress(found), key, 40_000)
        openBoard(key)
    }

    /** The app's own screen, 800 x 1660. */
    private fun screen(
        tier: Tier, tag: String, theme: String = "light", index: Int = 23, act: ComposeUiTest.(ProgressStore) -> Unit = {},
        seed: suspend (Engine, ProgressStore) -> Unit,
    ): ImageBitmap {
        var image: ImageBitmap? = null
        render("w400dp-h830dp-port-notnight-xhdpi") { engine ->
            val prefs = requireNotNull(activity).getSharedPreferences("store-shot", Context.MODE_PRIVATE)
            check(prefs.edit().clear().currentTestInstall().putString(LANGUAGE_KEY, language)
                .putBoolean("yo", false).putBoolean("tutorial-done", true).putLong(ENDLESS_SALT_KEY, 7)
                .apply { for (t in Tier.entries) putInt("${prefix}index:${t.name}", if (t == tier) index else 23) }
                .putString("${prefix}bloom-top", """[[2140,"2026-12-09"],[1685,"2026-12-06"],[1210,"2026-12-03"],[760,"2026-12-01"]]""")
                .putString("${prefix}bloom-top:hard", """[[430,"2026-12-09"],[385,"2026-12-06"],[310,"2026-12-03"],[240,"2026-12-01"]]""")
                .commit())
            val store = ProgressStore(prefs, language)
            store.saveSettings(settings.copy(theme = theme))
            store.saveDifficulty(tier)
            for (past in day - 5 until day) for (t in Tier.entries) {
                store.markPlayed(past, t)
                store.finish(dailyKey(past, t), past, dailyDate(past), GameProgress(emptySet()), 95_000)
            }
            runBlocking { seed(engine, store) }
            setContent { App(engine, prefs, { date }, { wall }, { 0L }, { null }) }
            waitUntil("'$tag' shows", 30_000) { onAllNodesWithTag(tag, true).fetchSemanticsNodes().isNotEmpty() }
            settle()
            act(store)
            settle()
            image = onAllNodes(isRoot()).onLast().captureToImage()
        }
        return checkNotNull(image)
    }

    /** A listing image: what the player gets in words, over the [screens] that show it, in the color of its difficulty. */
    private fun poster(name: String, tier: Tier?, headline: String, screens: List<ImageBitmap>, theme: String = "light", letters: String = "") =
        shot("phoneScreenshots/$name.png", "w540dp-h960dp-port-notnight-xhdpi", 1080, 1920) { _, write ->
            setContent {
                CompositionLocalProvider(LocalGameSettings provides settings.copy(theme = theme)) { Poster(tier, headline, screens, letters) }
            }
            settle()
            write()
        }

    @Composable
    private fun Poster(tier: Tier?, headline: String, screens: List<ImageBitmap>, letters: String) {
        val p = rememberPalette((tier ?: Tier.MEDIUM).ordinal)
        val all = Tier.entries.map { rememberPalette(it.ordinal) }
        val names = listOf(R.string.easy, R.string.medium, R.string.hard, R.string.expert).map { stringResource(it) }
        val dark = p.lightInk
        val back = if (tier == null) Brush.linearGradient(all.map { lerp(it.bg, it.accent, .75f) })
            else Brush.radialGradient(listOf(lerp(p.bg, p.accent, if (dark) .04f else .25f), lerp(p.bg, p.accent, if (dark) .2f else .85f)),
                Offset(300f, 500f), 1700f)
        Box(Modifier.fillMaxSize().background(back)) {
            Column(Modifier.fillMaxWidth().padding(top = if (tier == null) 52.dp else 44.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
                if (tier != null) Chip(names[tier.ordinal], p)
                BasicText(headline, Modifier.padding(horizontal = 24.dp), TextStyle(p.ink, 54.sp, FontWeight.SemiBold, fontFamily = appFont,
                    textAlign = TextAlign.Center, lineHeight = 60.sp, letterSpacing = (-1).sp), maxLines = 2, softWrap = false,
                    autoSize = TextAutoSize.StepBased(36.sp, 54.sp, 1.sp))
                if (tier == null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for ((name, look) in names.zip(all)) Chip(name, look, 15) }
            }
            val single = screens.singleOrNull()
            if (single != null) Device(single, if (letters.isEmpty()) 648.dp else 620.dp,
                Modifier.align(Alignment.TopCenter).offset(y = if (letters.isEmpty()) 262.dp else 290.dp), if (tier!!.ordinal % 2 == 0) -2.5f else 2.5f)
            // Several phones stand behind each other like cards in a hand.
            else for ((i, screen) in screens.withIndex()) Device(screen, 500.dp, Modifier.align(Alignment.TopCenter)
                .offset((-114 + 76 * i).dp, (304 + 40 * i).dp), -9f + 6 * i)
            if (letters.isNotEmpty()) Row(Modifier.align(Alignment.TopCenter).offset(y = 246.dp), Arrangement.spacedBy(9.dp)) {
                for ((i, letter) in letters.uppercase().withIndex()) Box(Modifier.offset(y = (if (i % 2 == 0) 5 else -5).dp)
                    .graphicsLayer { rotationZ = if (i % 2 == 0) -5f else 4f }.halo(14.dp, 18.dp, .22f)
                    .size(74.dp).background(p.accent, RoundedCornerShape(18.dp)), contentAlignment = Alignment.Center) {
                    Label(letter.toString(), 42, p.onAccent, bold = true, fixed = true)
                }
            }
        }
    }

    @Composable
    private fun Chip(name: String, p: Palette, size: Int = 19) = Row(Modifier.background(p.accent, CircleShape)
        .padding(horizontal = (size * .75f).dp, vertical = (size * .4f).dp), Arrangement.spacedBy((size * .45f).dp), Alignment.CenterVertically) {
        Box(Modifier.size((size * .55f).dp).background(p.onAccent, CircleShape))
        Label(name, size, p.onAccent, bold = true, fixed = true)
    }

    @Composable
    private fun Device(screen: ImageBitmap, height: Dp, modifier: Modifier, turn: Float) {
        val bezel = height * .012f
        val corner = height * .056f
        Box(modifier.requiredHeight(height).graphicsLayer { rotationZ = turn }.halo(corner, 36.dp, .34f)
            .background(Color(0xFF1C1F24), RoundedCornerShape(corner)).border(1.dp, Color(0x40FFFFFF), RoundedCornerShape(corner)).padding(bezel)) {
            // A shape filled with the screen: a clipped picture has hard, stepped edges when it is turned.
            Canvas(Modifier.fillMaxHeight().aspectRatio(screen.width / screen.height.toFloat())) {
                val fill = ImageShader(screen)
                fill.setLocalMatrix(android.graphics.Matrix().apply { setScale(size.width / screen.width, size.height / screen.height) })
                drawRoundRect(ShaderBrush(fill), cornerRadius = CornerRadius((corner - bezel).toPx()))
            }
        }
    }

    /** A soft shadow; elevation draws none in a software capture. */
    private fun Modifier.halo(corner: Dp, blur: Dp, alpha: Float) = drawBehind {
        drawIntoCanvas {
            it.nativeCanvas.drawRoundRect(0f, blur.toPx() * .5f, size.width, size.height + blur.toPx() * .5f, corner.toPx(), corner.toPx(),
                android.graphics.Paint().apply {
                    isAntiAlias = true
                    color = Color(.05f, .08f, .14f, alpha).toArgb()
                    maskFilter = android.graphics.BlurMaskFilter(blur.toPx(), android.graphics.BlurMaskFilter.Blur.NORMAL)
                })
        }
    }

    private fun shot(
        file: String, window: String, width: Int, height: Int, retouch: (BufferedImage) -> Unit = {},
        body: AndroidComposeUiTest<ComponentActivity>.(Engine, () -> Unit) -> Unit,
    ) {
        val target = File("../fastlane/metadata/android/$locale/images/$file").absoluteFile
        target.parentFile!!.mkdirs()
        render(window) { engine ->
            body(engine) {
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

    private fun render(window: String, body: AndroidComposeUiTest<ComponentActivity>.(Engine) -> Unit) {
        assumeTrue("Set -Dwordwisp.storeShots=true to render", System.getProperty("wordwisp.storeShots") == "true")
        RuntimeEnvironment.setQualifiers("${pick("en-rUS", "ru-rRU")}-$window")
        runAndroidComposeUiTest<ComponentActivity> {
            val host = requireNotNull(activity)
            runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
            body(host.assets.readEngine(language))
        }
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
            var run = BloomRun.start(engine, seed, wall - 200_000, Tier.HARD)
            fun ordinary() = run.stage.words.all { it.word !in setOf("мат", "раб") && engine.wordRank(it.word) in 1..pick(6_000, 12_000) }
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
        val word = if (ru) "слово" else "wisp"
        val wheel = if (ru) "СЛОВО" else "WISPE"
        val grid = if (ru) listOf(Placed(word, 0, 0, 0), Placed("соло", 0, 0, 1), Placed("вол", 0, 3, 1))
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
