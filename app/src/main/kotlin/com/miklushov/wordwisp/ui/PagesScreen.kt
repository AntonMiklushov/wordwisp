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
  Page("settings-screen", p, stringResource(R.string.settings), home) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = tileTopPadding)) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val width = maxWidth
        val dark = settings.dark()
        // Turning sound on is heard only once it is on, so its cue follows the change.
        val feedback = rememberFeedback()
        var soundSwitched by remember { mutableStateOf(false) }
        LaunchedEffect(settings.sound) {
            if (soundSwitched && settings.sound) feedback(Beat.On, 0)
            soundSwitched = false
        }
        val titleSize = 16
        val words = listOf(R.string.tap_mode, R.string.sound, R.string.haptics, R.string.theme, R.string.game_language,
            R.string.chaos_mode).map { stringResource(it) to titleSize } +
            listOf(R.string.on, R.string.off, R.string.theme_light, R.string.theme_dark, R.string.theme_system,
                R.string.russian, R.string.english).map { stringResource(it) to 13 }
        val columns = fitColumns(width, words, settingsTilePadding, 2)
        val tileHeight = if (columns == 1) Modifier.heightIn(min = 114.dp + 16.dp * (scale - 1f))
            else Modifier.height(114.dp + 76.dp * (scale - 1f))
        val theme = when (settings.theme) {
            "light" -> R.string.theme_light
            "dark" -> R.string.theme_dark
            else -> R.string.theme_system
        }
        val controls = listOf(
            Setting("tapMode", R.string.tap_mode, settings.tapMode) {
                update(settings.copy(tapMode = !settings.tapMode))
            },
            Setting("sound", R.string.sound, settings.sound) {
                soundSwitched = true
                update(settings.copy(sound = !settings.sound))
            },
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
        )
        Column {
            PageTileRows(controls.size, columns) { i, modifier ->
                val control = controls[i]
                val on = control.checked
                val value = control.value?.let { stringResource(it) }
                val background by animateColorAsState(if (on == false) p.surface else p.tileSurface(dark), tween(160))
                val glyph by animateColorAsState(if (on == false) p.muted else p.tileGlyph(dark), tween(160))
                val semantics = Modifier.semantics {
                    if (value != null) stateDescription = value
                    if (on != null) {
                        role = Role.Switch
                        toggleableState = ToggleableState(on)
                    }
                }
                // The box lets the ё switch lie over the language tile without being part of its button.
                Box(modifier) {
                    PageTile(Modifier.fillMaxWidth().then(tileHeight).then(semantics).alpha(if (control.enabled) 1f else .6f),
                        "setting:${control.tag}", control.tag, background, glyph, padding = settingsTilePadding, iconSize = 28,
                        enabled = control.enabled,
                        beat = when (on) {
                            null -> Beat.Tap
                            true -> Beat.Off
                            false -> when (control.tag) { "chaos" -> Beat.Tap; "sound" -> null; else -> Beat.On }
                        },
                        onClick = control.onClick) {
                        Label(stringResource(control.label), titleSize, p.ink, bold = true, multiline = true)
                        if (value != null) Box(Modifier.clearAndSetSemantics {}) {
                            if (on == null) Label(value, 13, p.tileDetail, multiline = true)
                            else Crossfade(value, animationSpec = tween(160)) { text ->
                                Label(text, 13, p.tileDetail, multiline = true)
                            }
                        } else Spacer(Modifier.height(16.dp * scale))
                    }
                    if (control.tag == "language" && language == "ru")
                        YoSwitch(yo, p, dark, Modifier.align(Alignment.TopEnd)) { saveYo(!yo) }
                }
            }
            // The chaos tile is last, so the note takes the last column, right under it.
            if (!BuildConfig.CHAOS) Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(tileGap)) {
                repeat(columns - 1) { Spacer(Modifier.weight(1f)) }
                Label(stringResource(R.string.chaos_unavailable), 13, p.tileDetail, Modifier.weight(1f),
                    multiline = true, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(20.dp))
            // How to play, About and Licences: one row of three.
            val pages = listOf(Triple("setting:howto", "howto", R.string.how_to_play) to "tutorial",
                Triple("about", "about", R.string.about) to "about", Triple("licences", "licences", R.string.licences) to "notices")
            val bottom = pages.map { stringResource(it.first.third) to 14 }
            PageTileRows(3, fitColumns(width, bottom, 8, 3)) { i, modifier ->
                val (tile, route) = pages[i]
                PageTile(modifier.height(92.dp + 40.dp * (scale - 1f)), tile.first, tile.second,
                    p.tileSurface(dark), p.tileGlyph(dark), padding = 8, iconSize = 24,
                    onClick = { open(route) }) {
                    Label(stringResource(tile.third), 14, p.ink, bold = true, multiline = true)
                }
            }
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
        val tileHeight = if (scale > 1.3f) Modifier.heightIn(min = 136.dp + 40.dp * (scale - 1.3f))
            else Modifier.height(112.dp + 80.dp * (scale - 1f))
        val otherLabel = stringResource(R.string.archive_other_solved)
        val dark = LocalGameSettings.current.dark()
        LazyVerticalGrid(GridCells.Fixed(columns), Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(tileGap), horizontalArrangement = Arrangement.spacedBy(tileGap)) {
            items(count, key = { count - it }) { offset ->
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
                PageTile(if (elsewhere) tileHeight.semantics { contentDescription = otherLabel } else tileHeight,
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
        }
    }
}

/** «Ё», struck through when off: a 28 dp chip level with the tile's icon inside a 48 dp touch area. */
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
        // Off centre in its touch area, so it sits as far from the tile's corner as the icon does.
        Box(Modifier.offset(2.dp, (-2).dp).size(28.dp).background(fill, RoundedCornerShape(10.dp)).drawWithContent {
            drawContent()
            if (strike > 0f) {
                val from = Offset(6.dp.toPx(), size.height - 6.dp.toPx())
                val to = Offset(size.width - 6.dp.toPx(), 6.dp.toPx())
                drawLine(ink, from, lerp(from, to, strike), 2.dp.toPx(), StrokeCap.Round)
            }
        }.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
            Label("Ё", 17, ink, bold = true, fixed = true)
        }
    }
}

internal class ResultTile(val caption: Int, val value: Int, val format: (Int) -> String)

@Composable
internal fun ResultTiles(tiles: List<ResultTile>, p: Palette, entrance: State<Float>) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val columns = if (maxWidth < 76.dp * scale * tiles.size) 2 else tiles.size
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
    beat: Beat? = Beat.Tap, onClick: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.menuClick(tag, enabled, beat, onClick).background(fill, homeTileShape).drawBehind {
        // A dot in the corner: solved, but at another difficulty.
        if (mark != null) drawCircle(mark, 5.dp.toPx(), Offset(size.width - 16.dp.toPx(), 16.dp.toPx()))
    }.padding(padding.dp),
        verticalArrangement = Arrangement.SpaceBetween) {
        HomeGlyph(icon, glyph, Modifier.size(iconSize.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp), content = content)
    }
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
