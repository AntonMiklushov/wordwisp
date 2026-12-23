package com.miklushov.wordwisp.ui

import com.miklushov.wordwisp.engine.Tier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.miklushov.wordwisp.BuildConfig
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.R
import com.miklushov.wordwisp.dailyId
import com.miklushov.wordwisp.dailyIndex
import com.miklushov.wordwisp.dailyDate
import java.time.LocalDate
import kotlin.math.roundToInt

private val tileGap = 8.dp
private const val settingsTilePadding = 8
private val tileTopPadding = 10.dp
internal val Palette.tileDetail get() = lerp(muted, ink, .25f)

private data class Setting(
    val tag: String, val label: Int, val checked: Boolean? = null,
    val value: Int? = checked?.let { if (it) R.string.on else R.string.off },
    val enabled: Boolean = true, val onClick: () -> Unit,
)

@Composable
internal fun SettingsScreen(
    settings: GameSettings, language: String?, p: Palette, home: () -> Unit,
    update: (GameSettings) -> Unit, chooseLanguage: (String) -> Unit, open: (String) -> Unit,
    yo: Boolean = false, saveYo: (Boolean) -> Unit = { error("No setter") },
) = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
  val confirm = remember { GameMenuState() }
  Page("settings-screen", p, stringResource(R.string.settings), home, scroll = largeFont) {
    val large = largeFont
    BoxWithConstraints((if (large) Modifier.fillMaxWidth() else Modifier.fillMaxSize()).padding(top = tileTopPadding)) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val width = maxWidth
        val height = maxHeight
        val dark = settings.dark()
        // Sound turned on, or to another volume, is heard only after the change, so the cue follows it.
        // At volume 0 the sound is off.
        val feedback = rememberFeedback()
        var cue by remember { mutableStateOf<Beat?>(null) }
        LaunchedEffect(settings.sound, settings.volume) {
            cue?.let { feedback(it, 0) }
            cue = null
        }
        fun switchSound() {
            cue = Beat.On.takeUnless { settings.sound }
            update(settings.copy(sound = !settings.sound, volume = settings.volume.takeIf { it > 0 } ?: USUAL_VOLUME))
        }
        val words = listOf(R.string.tap_mode, R.string.sound, R.string.haptics, R.string.theme, R.string.game_language,
            R.string.chaos_mode, R.string.lock_portrait).map { stringResource(it) to 16 } +
            listOf(R.string.on, R.string.off, R.string.theme_light, R.string.theme_dark, R.string.theme_system,
                R.string.russian, R.string.english).map { stringResource(it) to 13 }
        val theme = when (settings.theme) {
            "light" -> R.string.theme_light
            "dark" -> R.string.theme_dark
            else -> R.string.theme_system
        }
        val controls = listOf(
            Setting("tapMode", R.string.tap_mode, settings.tapMode) {
                update(settings.copy(tapMode = !settings.tapMode))
            },
            Setting("sound", R.string.sound, settings.sound, onClick = ::switchSound),
            Setting("haptics", R.string.haptics, settings.haptics) {
                update(settings.copy(haptics = !settings.haptics))
            },
            Setting("theme", R.string.theme, value = theme) {
                update(settings.copy(theme = when (settings.theme) {
                    "light" -> "dark"
                    "dark" -> "system"
                    else -> "light"
                }))
            },
            Setting("language", R.string.game_language,
                value = if (language == "ru") R.string.russian else R.string.english) {
                chooseLanguage(if (language == "ru") "en" else "ru")
            },
            Setting("chaos", R.string.chaos_mode, settings.chaos, enabled = BuildConfig.CHAOS) {
                if (settings.chaos) update(settings.copy(chaos = false))
                else { confirm.mounted = true; confirm.open = true }
            },
            Setting("lockPortrait", R.string.lock_portrait, settings.lockPortrait) {
                update(settings.copy(lockPortrait = !settings.lockPortrait))
            },
        )
        // A wide, short window holds more tiles side by side.
        val wide = !large && width > height
        val columns = fitColumns(width, words, settingsTilePadding, if (wide) 4 else 2)
        // Too narrow for two tiles: the icon stands beside the words and the tile is low.
        val flat = columns == 1 && !large
        val rows = (controls.size + columns - 1) / columns
        val pageRow = if (height < 520.dp) 44.dp + 34.dp * scale else 92.dp + 40.dp * (scale - 1f)
        // Tiles give up height, down to what their words need, before anything pages: names that hold one line
        // at 13 sp or more, all at one size, take one line.
        val measurer = rememberTextMeasurer()
        val density = LocalDensity.current
        val names = controls.map { stringResource(it.label) }
        val lineSize = if (large || flat) null else remember(names, width, columns, density) { with(density) {
            val room = (width.roundToPx() - tileGap.roundToPx() * (columns - 1)) / columns - 2 * settingsTilePadding.dp.roundToPx()
            (16 downTo 13).firstOrNull { size ->
                val style = TextStyle(fontFamily = appFont, fontWeight = FontWeight.SemiBold, fontSize = size.sp)
                names.all { measurer.measure(it, style, softWrap = false).size.width <= room }
            }
        } }
        val preferred = 114.dp + 76.dp * (scale - 1f)
        val least = if (flat) 64.dp * scale else 37.dp + (if (lineSize == null) 54.dp else 36.dp) * scale
        val tile = if (large) preferred
            else ((height - pageRow - 12.dp - tileGap * rows) / rows).coerceIn(least, preferred)
        val compact = !large && tile < preferred - 8.dp
        val nameSize = lineSize?.takeIf { tile < 37.dp + 54.dp * scale } ?: 16
        val tileHeight = if (columns == 1 && large) Modifier.heightIn(min = 114.dp + 16.dp * (scale - 1f))
            else Modifier.height(tile)
        val control: @Composable (Int, Modifier) -> Unit = { i, modifier ->
            val setting = controls[i]
            val on = setting.checked
            val value = setting.value?.let { stringResource(it) }
            val background by animateColorAsState(if (on == false) p.surface else p.tileSurface(dark), tween(160))
            val glyph by animateColorAsState(if (on == false) p.muted else p.tileGlyph(dark), tween(160))
            val semantics = Modifier.semantics {
                if (value != null) stateDescription = value
                if (on != null) {
                    role = Role.Switch
                    toggleableState = ToggleableState(on)
                }
            }
            // The box lets the ё switch and the volume knob lie over a tile without being part of its button.
            Box(modifier) {
                PageTile(Modifier.fillMaxWidth().then(tileHeight).then(semantics).alpha(if (setting.enabled) 1f else .6f),
                    "setting:${setting.tag}", setting.tag, background, glyph, padding = settingsTilePadding,
                    iconSize = if (compact) 22 else 28, enabled = setting.enabled, flat = flat,
                    vertical = if (compact) 5 else settingsTilePadding,
                    beat = when (on) {
                        null -> Beat.Tap
                        true -> Beat.Off
                        false -> when (setting.tag) { "chaos" -> Beat.Tap; "sound" -> null; else -> Beat.On }
                    },
                    onClick = setting.onClick) {
                    Label(names[i], nameSize, p.ink, bold = true, multiline = true)
                    if (value != null) Box(Modifier.clearAndSetSemantics {}) {
                        if (on == null) Label(value, 13, p.tileDetail, multiline = true)
                        else Crossfade(on, animationSpec = tween(160)) { shown ->
                            val loud = if (shown && setting.tag == "sound") " · ${settings.volume}%" else ""
                            Label(stringResource(if (shown) R.string.on else R.string.off) + loud, 13, p.tileDetail, multiline = true)
                        }
                    } else if (!compact) Spacer(Modifier.height(16.dp * scale))
                }
                if (setting.tag == "sound") VolumeKnob(settings.volume, settings.sound,
                    if (compact || flat || large) 48.dp else 64.dp, p, dark,
                    Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 4.dp),
                    tap = { if (settings.sound) feedback(Beat.Off, 0); switchSound() }) {
                    cue = Beat.Tap
                    update(settings.copy(sound = it > 0, volume = it))
                }
                if (setting.tag == "language" && language == "ru")
                    YoSwitch(yo, p, dark, Modifier.align(Alignment.TopEnd)) { saveYo(!yo) }
            }
        }
        // The chaos note takes the free slot under the chaos tile if that is on the same page, or else follows its row.
        val noted = controls.indexOfFirst { it.tag == "chaos" }
        val slot = noted % columns
        val below = (noted / columns + 1) * columns + slot
        val free = below >= controls.size && below < rows * columns
        val note: @Composable (Modifier, TextAlign) -> Unit = { modifier, align ->
            Label(stringResource(R.string.chaos_unavailable), 13, p.tileDetail, modifier, multiline = true, textAlign = align)
        }
        val row: @Composable (Int, Boolean) -> Unit = { r, inSlot ->
            Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(tileGap)) {
                    for (i in r * columns until (r + 1) * columns) {
                        if (i < controls.size) control(i, Modifier.weight(1f))
                        else if (!BuildConfig.CHAOS && inSlot && i == below) note(Modifier.weight(1f), TextAlign.Center)
                        else Spacer(Modifier.weight(1f))
                    }
                }
                if (!BuildConfig.CHAOS && !inSlot && r == noted / columns) {
                    if (slot == columns - 1) note(Modifier.fillMaxWidth().padding(top = 6.dp), if (slot == 0) TextAlign.Center else TextAlign.End)
                    else note(Modifier.fillMaxWidth().padding(start = (width + tileGap) / columns * slot, top = 6.dp), TextAlign.Start)
                }
            }
        }
        // How to play, About and Licences: one row of three.
        val pages = listOf(Triple("setting:howto", "howto", R.string.how_to_play) to "tutorial",
            Triple("about", "about", R.string.about) to "about",
            Triple("licences", "licences", R.string.licences) to "notices")
        val pageColumns = fitColumns(width, pages.map { stringResource(it.first.third) to 14 }, 8, 3)
        val pageTiles: @Composable () -> Unit = {
            Box(Modifier.padding(top = 12.dp)) {
                PageTileRows(3, pageColumns) { i, modifier ->
                    val (entry, route) = pages[i]
                    PageTile(modifier.height(if (large) 92.dp + 40.dp * (scale - 1f) else pageRow), entry.first,
                        entry.second, p.tileSurface(dark), p.tileGlyph(dark), padding = 8, iconSize = 24,
                        onClick = { open(route) }) {
                        Label(stringResource(entry.third), 14, p.ink, bold = true, multiline = true)
                    }
                }
            }
        }
        PagedBlocks(p, tileGap) { _, limit ->
            val perPage = ((limit + tileGap) / (tile + tileGap)).toInt().coerceAtLeast(1)
            val inSlot = free && (noted / columns + 1) % perPage != 0
            List(rows) { r -> @Composable { row(r, inSlot) } } + pageTiles
        }
    }
  }
  ChaosConfirm(p, confirm) { update(settings.copy(chaos = true)) }
}

@Composable
internal fun ArchiveScreen(
    store: ProgressStore, date: LocalDate, p: Palette, tier: Tier, home: () -> Unit, open: (String) -> Unit,
) = Page("archive-screen", p, stringResource(R.string.archive), home, scroll = false) {
    val count = date.dailyIndex()
    if (count == 0) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Label(stringResource(R.string.no_past_dailies), 16, p.tileDetail,
                multiline = true, textAlign = TextAlign.Center)
        }
    } else BoxWithConstraints(Modifier.fillMaxSize().padding(top = tileTopPadding)) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val columns = when {
            maxWidth >= 214.dp * scale -> 3
            maxWidth >= 144.dp * scale -> 2
            else -> 1
        }
        val tilePadding = if (columns == 3 && maxWidth < 300.dp) 5 else 10
        val tall = 112.dp + 80.dp * (scale - 1f)
        val tileHeight = if (largeFont) Modifier.heightIn(min = 136.dp + 40.dp * (scale - 1.3f))
            else Modifier.height(minOf(tall, maxHeight))
        val otherLabel = stringResource(R.string.archive_other_solved)
        val dark = LocalGameSettings.current.dark()
        val tile: @Composable (Int) -> Unit = { offset ->
            val index = count - offset - 1
            val solved = store.solvedDaily(index, tier)
            val started = store.openedDaily(index, tier)
            val elsewhere = !solved && store.hasDailyResult(index)
            val state = when {
                solved -> R.string.solved
                started -> R.string.archive_started
                else -> R.string.stats_unplayed
            }
            val glyph = when (state) {
                R.string.solved -> "solved"
                R.string.archive_started -> "started"
                else -> "unplayed"
            }
            val active = solved || started
            PageTile(Modifier.fillMaxWidth().then(tileHeight)
                .then(if (elsewhere) Modifier.semantics { contentDescription = otherLabel } else Modifier),
                "archive:${index + 1}", glyph,
                when {
                    solved -> lerp(p.surface, p.accent, if (dark) .24f else .75f)
                    active -> p.tileSurface(dark)
                    else -> p.surface
                }, if (active) (if (solved) p.ink else p.tileGlyph(dark)) else p.muted,
                padding = tilePadding, iconSize = 24, mark = p.tileGlyph(dark).takeIf { elsewhere },
                onClick = { open("archive:${dailyId(index, tier)}") }) {
                Label(stringResource(R.string.level_number, index + 1), 18, p.ink, bold = true,
                    autoSize = TextAutoSize.StepBased(13.sp, 18.sp, .5.sp))
                Label("${weekday(index)} ${dailyDate(index).dayOfMonth}", 13, p.ink, multiline = true)
                Label(stringResource(state), 12, p.tileDetail, Modifier.heightIn(min = 16.dp * scale),
                    autoSize = TextAutoSize.StepBased(10.sp, 12.sp, .5.sp))
            }
        }
        if (largeFont) LazyVerticalGrid(GridCells.Fixed(columns), Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(tileGap), horizontalArrangement = Arrangement.spacedBy(tileGap)) {
            items(count, key = { count - it }) { tile(it) }
        } else {
            // A wide window holds more days side by side.
            val across = if (maxWidth > maxHeight * 1.5f)
                maxOf(columns, ((maxWidth + tileGap) / (92.dp * scale + tileGap)).toInt().coerceAtMost(5)) else columns
            fun held(height: Dp) = ((height + tileGap) / (tall + tileGap)).toInt().coerceAtLeast(1)
            val all = (count + across - 1) / across
            val rows = if (all <= held(maxHeight)) held(maxHeight) else held(maxHeight - DOTS_HEIGHT - tileGap)
            val size = rows * across
            val state = rememberPages((count + size - 1) / size)
            Column(Modifier.fillMaxSize(), Arrangement.spacedBy(tileGap), Alignment.CenterHorizontally) {
                HorizontalPager(state, Modifier.weight(1f).fillMaxWidth(), pageSpacing = 20.dp,
                    verticalAlignment = Alignment.Top) { page ->
                    val start = page * size
                    PageTileRows(minOf(size, count - start), across) { i, modifier -> Box(modifier) { tile(start + i) } }
                }
                if (state.pageCount > 1) PageDots(state, p)
            }
        }
    }
}

/** «Ё», struck through when off: a 36 dp chip centred in a 48 dp touch area. */
@Composable
private fun YoSwitch(on: Boolean, p: Palette, dark: Boolean, modifier: Modifier, flip: () -> Unit) {
    val title = stringResource(R.string.yo_title)
    val fill by animateColorAsState(if (on) lerp(p.surface, p.accent, if (dark) .3f else .65f) else p.surface, tween(160))
    val ink by animateColorAsState(if (on) p.tileGlyph(dark) else p.muted, tween(160))
    val strike by animateFloatAsState(if (on) 0f else 1f, tween(160))
    Box(modifier.semantics {
        contentDescription = title
        role = Role.Switch
        toggleableState = ToggleableState(on)
    }.menuClick("setting:yo", beat = if (on) Beat.Off else Beat.On, onClick = flip).size(48.dp),
        contentAlignment = Alignment.Center) {
        Box(Modifier.size(36.dp).background(fill, RoundedCornerShape(12.dp)).drawWithContent {
            drawContent()
            if (strike > 0f) {
                val from = Offset(7.dp.toPx(), size.height - 7.dp.toPx())
                val to = Offset(size.width - 7.dp.toPx(), 7.dp.toPx())
                drawLine(ink, from, lerp(from, to, strike), 1.5.dp.toPx(), StrokeCap.Round)
            }
        }.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
            Label("Ё", 22, ink, bold = true, fixed = true)
        }
    }
}

internal class ResultTile(val caption: Int, val value: Int, val format: (Int) -> String)

@Composable
internal fun ResultTiles(tiles: List<ResultTile>, p: Palette, entrance: State<Float>) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val columns = if (maxWidth < 60.dp * scale * tiles.size) 2 else tiles.size
        val fill = p.tileSurface(LocalGameSettings.current.dark())
        PageTileRows(tiles.size, columns) { i, modifier ->
            val tile = tiles[i]
            Column(modifier
                .background(fill, RoundedCornerShape(14.dp)).padding(horizontal = 6.dp, vertical = 10.dp)
                .semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
                Label(tile.format((tile.value * entrance.value.phase(i, .08f)).roundToInt()), 22, p.ink, bold = true,
                    autoSize = TextAutoSize.StepBased(12.sp, 22.sp, .5.sp))
                Label(stringResource(tile.caption), 11, p.tileDetail, autoSize = TextAutoSize.StepBased(8.sp, 11.sp, .5.sp))
            }
        }
    }
}

/** The most columns, up to [most], whose tiles still hold the longest word of every label whole at this width and font scale. */
@Composable
private fun fitColumns(width: Dp, labels: List<Pair<String, Int>>, padding: Int, most: Int): Int {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val widest = labels.maxOf { (text, size) ->
        val style = TextStyle(fontFamily = appFont, fontWeight = FontWeight.SemiBold, fontSize = size.sp)
        text.split(' ').maxOf { measurer.measure(it, style, softWrap = false).size.width }
    }
    // Whole pixels, as layout does it: the gap and each padding side round on their own, and the Row's weights
    // share what is left, so the narrowest tile is the integer quotient. Measured text widths are already rounded up.
    return with(density) {
        (most downTo 2).firstOrNull {
            (width.roundToPx() - tileGap.roundToPx() * (it - 1)) / it - 2 * padding.dp.roundToPx() >= widest
        } ?: 1
    }
}

@Composable
private fun PageTileRows(count: Int, columns: Int, tile: @Composable (Int, Modifier) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(tileGap)) {
        for (start in 0 until count step columns) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(tileGap)) {
                for (i in start until start + columns) {
                    // An empty slot keeps the tiles of a short last row the same size.
                    if (i < count) tile(i, Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun PageTile(
    modifier: Modifier, tag: String, icon: String, fill: Color,
    glyph: Color, padding: Int, iconSize: Int, mark: Color? = null, enabled: Boolean = true,
    beat: Beat? = Beat.Tap, vertical: Int = padding, flat: Boolean = false, onClick: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val surface = modifier.menuClick(tag, enabled, beat, onClick).background(fill, homeTileShape).drawBehind {
        // A dot in the corner: solved, but at another difficulty.
        if (mark != null) drawCircle(mark, 5.dp.toPx(), Offset(size.width - 16.dp.toPx(), 16.dp.toPx()))
    }.padding(horizontal = padding.dp, vertical = vertical.dp)
    val glyphs: @Composable () -> Unit = { HomeGlyph(icon, glyph, Modifier.size(iconSize.dp)) }
    val words: @Composable () -> Unit = { Column(verticalArrangement = Arrangement.spacedBy(2.dp), content = content) }
    if (flat) Row(surface, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { glyphs(); words() }
    else Column(surface, Arrangement.SpaceBetween) { glyphs(); words() }
}

/** The licence file as paragraphs split on blank lines; a `# ` paragraph is a heading, dash rules are hidden. */
@Composable
internal fun NoticesBody(text: String, p: Palette) {
    val paragraphs = remember(text) {
        text.split("\n\n").map { it.lines().filterNot { l -> l.isNotEmpty() && l.all { c -> c == '-' } }.joinToString("\n").trim() }
            .flatMap { if (it.startsWith("# ")) it.split("\n", limit = 2) else listOf(it) }.filter { it.isNotEmpty() }
    }
    LazyColumn(Modifier.fillMaxSize()) {
        item { Label(stringResource(R.string.notices_intro), 15, p.muted, multiline = true) }
        items(paragraphs) {
            val heading = it.startsWith("# ")
            Label(if (heading) it.drop(2) else it, if (heading) 19 else 15, p.ink,
                Modifier.padding(top = if (heading) 28.dp else 10.dp).fillMaxWidth()
                    .then(if (heading) Modifier.semantics { heading() } else Modifier),
                bold = heading, multiline = true)
        }
    }
}
