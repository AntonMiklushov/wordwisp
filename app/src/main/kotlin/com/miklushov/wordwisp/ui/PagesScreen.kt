package com.miklushov.wordwisp.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.R
import com.miklushov.wordwisp.archiveSize
import com.miklushov.wordwisp.dailyDate
import com.miklushov.wordwisp.engine.Tier
import java.time.LocalDate
import kotlin.math.roundToInt

private val tileGap = 12.dp
private val tileTopPadding = 10.dp
private val Palette.tileDetail get() = lerp(muted, ink, .25f)

private data class Setting(
    val tag: String, val label: Int, val tint: Tier, val checked: Boolean? = null,
    val value: Int? = checked?.let { if (it) R.string.on else R.string.off },
    val onClick: () -> Unit,
)

@Composable
internal fun SettingsScreen(
    settings: GameSettings, language: String?, p: Palette, home: () -> Unit,
    update: (GameSettings) -> Unit, chooseLanguage: (String) -> Unit, open: (String) -> Unit,
) = Page("settings-screen", p, stringResource(R.string.settings), home) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = tileTopPadding)) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val columns = if (maxWidth >= 214.dp * scale) 2 else 1
        val dark = settings.dark()
        val feedback = rememberFeedback()
        val turnOnFeedback: (Beat, Int) -> Unit = remember(feedback) { { beat, _ -> feedback(beat, 3) } }
        val tileHeight = if (columns == 1) Modifier.heightIn(min = 114.dp + 16.dp * (scale - 1f))
            else Modifier.height(114.dp + 76.dp * (scale - 1f))
        val titleSize = if (columns == 2 && maxWidth < 240.dp * scale) 14 else 16
        val theme = when (settings.theme) {
            "light" -> R.string.theme_light
            "dark" -> R.string.theme_dark
            else -> R.string.theme_system
        }
        val controls = listOf(
            Setting("tapMode", R.string.tap_mode, Tier.MEDIUM, settings.tapMode) {
                update(settings.copy(tapMode = !settings.tapMode))
            },
            Setting("sound", R.string.sound, Tier.EASY, settings.sound) {
                update(settings.copy(sound = !settings.sound))
            },
            Setting("haptics", R.string.haptics, Tier.HARD, settings.haptics) {
                update(settings.copy(haptics = !settings.haptics))
            },
            Setting("theme", R.string.theme, Tier.EXPERT, value = theme) {
                update(settings.copy(theme = when (settings.theme) {
                    "light" -> "dark"
                    "dark" -> "system"
                    else -> "light"
                }))
            },
            Setting("language", R.string.game_language, Tier.MEDIUM,
                value = if (language == "ru") R.string.russian else R.string.english) {
                chooseLanguage(if (language == "ru") "en" else "ru")
            },
            Setting("howto", R.string.how_to_play, Tier.EASY) { open("tutorial") },
        )
        Column {
            PageTileRows(controls.size, columns) { i, modifier ->
                val control = controls[i]
                val on = control.checked
                val value = control.value?.let { stringResource(it) }
                val tint = rememberPalette(control.tint.ordinal)
                val background by animateColorAsState(if (on == false) p.surface else tint.tileSurface(dark), tween(160))
                val glyph by animateColorAsState(if (on == false) p.muted else tint.tileGlyph(dark), tween(160))
                val semantics = Modifier.semantics {
                    if (value != null) stateDescription = value
                    if (on != null) {
                        role = Role.Switch
                        toggleableState = ToggleableState(on)
                    }
                }
                CompositionLocalProvider(LocalFeedback provides if (on == false) turnOnFeedback else feedback) {
                    PageTile(modifier.then(tileHeight).then(semantics), "setting:${control.tag}", control.tag,
                        background, glyph, padding = 12, iconSize = 28, onClick = control.onClick) {
                        Label(stringResource(control.label), titleSize, p.ink, bold = true, multiline = true)
                        if (value != null) Box(Modifier.clearAndSetSemantics {}) {
                            if (on == null) Label(value, 13, p.tileDetail, multiline = true)
                            else Crossfade(value, animationSpec = tween(160)) { text ->
                                Label(text, 13, p.tileDetail, multiline = true)
                            }
                        } else Spacer(Modifier.height(16.dp * scale))
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            PageTileRows(2, columns) { i, modifier ->
                val tag = if (i == 0) "about" else "licences"
                val route = if (i == 0) "about" else "notices"
                val tint = rememberPalette(if (i == 0) Tier.EXPERT.ordinal else Tier.MEDIUM.ordinal)
                PageTile(modifier.height(80.dp + 34.dp * (scale - 1f)), tag, tag,
                    tint.tileSurface(dark), tint.tileGlyph(dark), padding = 10, iconSize = 24,
                    onClick = { open(route) }) {
                    Label(stringResource(if (i == 0) R.string.about else R.string.licences),
                        titleSize, p.ink, bold = true, multiline = true)
                }
            }
        }
    }
}

@Composable
internal fun ArchiveScreen(
    store: ProgressStore, date: LocalDate, p: Palette, home: () -> Unit, open: (String) -> Unit,
) = Page("archive-screen", p, stringResource(R.string.archive), home, scroll = false) {
    val count = date.archiveSize()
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
        val tilePadding = if (columns == 3 && maxWidth < 300.dp) 6 else 10
        val tileHeight = if (scale > 1.3f) Modifier.heightIn(min = 136.dp + 40.dp * (scale - 1.3f))
            else Modifier.height(112.dp + 80.dp * (scale - 1f))
        val played = remember(store, date) { store.playedDailies() }
        val dark = LocalGameSettings.current.dark()
        LazyVerticalGrid(GridCells.Fixed(columns), Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(tileGap), horizontalArrangement = Arrangement.spacedBy(tileGap)) {
            items(count, key = { count - it }) { offset ->
                val index = count - offset - 1
                val solved = store.hasDailyResult(index)
                val started = index in played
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
                val tint = rememberPalette(if (solved) Tier.EASY.ordinal else Tier.MEDIUM.ordinal)
                val active = solved || started
                PageTile(tileHeight, "archive:${index + 1}", glyph,
                    if (active) tint.tileSurface(dark) else p.surface, if (active) tint.tileGlyph(dark) else p.muted,
                    padding = tilePadding, iconSize = 24, onClick = { open("archive:$index") }) {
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

internal class ResultTile(val caption: Int, val value: Int, val pop: State<Float>? = null, val format: (Int) -> String)

@Composable
internal fun ResultTiles(tiles: List<ResultTile>, p: Palette, tint: Palette, entrance: State<Float>) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val columns = if (maxWidth < 76.dp * scale * tiles.size) 2 else tiles.size
        val fill = tint.tileSurface(LocalGameSettings.current.dark())
        PageTileRows(tiles.size, columns) { i, modifier ->
            val tile = tiles[i]
            Column(modifier.graphicsLayer { tile.pop?.let { uniformScale(it.value) } }
                .background(fill, RoundedCornerShape(14.dp)).padding(horizontal = 6.dp, vertical = 10.dp)
                .semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
                Label(tile.format((tile.value * entrance.value.phase(i, .08f)).roundToInt()), 22, p.ink, bold = true,
                    autoSize = TextAutoSize.StepBased(12.sp, 22.sp, .5.sp))
                Label(stringResource(tile.caption), 11, p.tileDetail, autoSize = TextAutoSize.StepBased(8.sp, 11.sp, .5.sp))
            }
        }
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
    glyph: Color, padding: Int, iconSize: Int, onClick: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.menuClick(tag, onClick = onClick).background(fill, homeTileShape).padding(padding.dp),
        verticalArrangement = Arrangement.SpaceBetween) {
        HomeGlyph(icon, glyph, Modifier.size(iconSize.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp), content = content)
    }
}
