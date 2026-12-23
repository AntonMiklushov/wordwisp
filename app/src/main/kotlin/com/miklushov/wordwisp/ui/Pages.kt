package com.miklushov.wordwisp.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.horizontalScrollAxisRange
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.times
import com.miklushov.wordwisp.R
import kotlinx.coroutines.flow.drop

/** Above this font scale a page scrolls instead of fitting its window. */
internal val largeFont @Composable get() = LocalDensity.current.fontScale > 1.3f

/** A window too short for the usual spacing at its text size. */
internal val crampedWindow @Composable get() = !largeFont &&
    LocalConfiguration.current.screenHeightDp < 560 * LocalDensity.current.fontScale.coerceAtLeast(1f)

internal val DOTS_HEIGHT = 14.dp

/** The state of the one horizontal pager; every page change is heard and felt. */
@Composable
internal fun rememberPages(count: Int): PagerState {
    val state = rememberPagerState { count }
    val feedback by rememberUpdatedState(rememberFeedback())
    LaunchedEffect(state) { snapshotFlow { state.currentPage }.drop(1).collect { feedback(Beat.Tap, 0) } }
    return state
}

/** One dot per page, up to seven; beyond that a window that follows the page, smaller at an end with more past it. */
@Composable
internal fun PageDots(state: PagerState, p: Palette, modifier: Modifier = Modifier) {
    val count = state.pageCount
    val page = state.currentPage.coerceAtMost(count - 1)
    val shown = minOf(count, 7)
    val first = (page - 3).coerceIn(0, count - shown)
    Canvas(modifier.size((12 * shown).dp, DOTS_HEIGHT).testTag("page-dots").semantics {
        stateDescription = "${page + 1}/$count"
        horizontalScrollAxisRange = ScrollAxisRange({ page.toFloat() }, { (count - 1).toFloat() })
    }) {
        repeat(shown) { i ->
            val more = i == 0 && first > 0 || i == shown - 1 && first + shown < count
            drawCircle(if (first + i == page) p.strong else p.muted.copy(alpha = .4f), (if (more) 2.dp else 4.dp).toPx(),
                Offset((12 * i + 6).dp.toPx(), size.height / 2))
        }
    }
}

/**
 * Blocks stacked in order, in two columns if [twoColumns] and the space is wider than tall. What does not fit the
 * height goes to the next page to the side; above font scale 1.3 it is all one list, for a page that scrolls.
 * [blocks] gets the width of a column and the height of a page. They are measured once before they are shown.
 */
@Composable
internal fun PagedBlocks(
    p: Palette, gap: Dp = 14.dp, twoColumns: Boolean = false,
    blocks: @Composable (width: Dp, limit: Dp) -> List<@Composable () -> Unit>,
) = BoxWithConstraints(if (largeFont) Modifier.fillMaxWidth() else Modifier.fillMaxSize()) {
    if (largeFont) {
        val all = blocks(maxWidth, Dp.Infinity)
        Column(verticalArrangement = Arrangement.spacedBy(gap)) { for (block in all) block() }
        return@BoxWithConstraints
    }
    val columns = if (twoColumns && maxWidth > maxHeight) 2 else 1
    val space = constraints.maxHeight
    val density = LocalDensity.current
    val between = with(density) { gap.roundToPx() }
    val width = (constraints.maxWidth - between * (columns - 1)) / columns
    val dots = with(density) { DOTS_HEIGHT.roundToPx() + 4.dp.roundToPx() }
    val all = with(density) { blocks(width.toDp(), (space - dots).toDp()) }
    var heights by remember(all.size, width, space, density) { mutableStateOf<List<Int>?>(null) }
    val known = heights
    if (known == null) Layout({ for (block in all) Box { block() } }) { measurables, outer ->
        heights = measurables.map { it.measure(Constraints(width, width)).height }
        layout(outer.maxWidth, 0) {}
    } else {
        fun pack(limit: Int) = buildList {
            var column = mutableListOf<Int>()
            var used = 0
            for (i in all.indices) {
                if (column.isNotEmpty() && used + between + known[i] > limit) {
                    add(column)
                    column = mutableListOf()
                    used = 0
                }
                used += known[i] + if (column.isEmpty()) 0 else between
                column.add(i)
            }
            add(column)
        }.chunked(columns)
        val pages = pack(space).let { if (it.size == 1) it else pack(space - dots) }
        val state = rememberPages(pages.size)
        Column(Modifier.fillMaxSize(), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
            HorizontalPager(state, Modifier.weight(1f).fillMaxWidth(), pageSpacing = 20.dp,
                beyondViewportPageCount = pages.size, verticalAlignment = Alignment.Top) { page ->
                Row(Modifier.fillMaxSize(), Arrangement.spacedBy(gap)) {
                    repeat(columns) { c ->
                        Column(Modifier.weight(1f), Arrangement.spacedBy(gap)) {
                            for (i in pages.getOrNull(page)?.getOrNull(c).orEmpty()) all[i]()
                        }
                    }
                }
            }
            if (pages.size > 1) PageDots(state, p)
        }
    }
}

internal val CHIP_GAP = 6.dp
internal val PANEL_EDGE = 14.dp
private val WORD_STYLE = TextStyle(fontFamily = appFont, fontWeight = FontWeight.Medium, fontSize = 15.sp)
private val HEADING_STYLE = TextStyle(fontFamily = appFont, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)

/** The rows of chips a panel of [width] holds. */
@Composable
internal fun chipRows(words: List<String>, width: Dp, style: TextStyle = WORD_STYLE, edge: Dp = 9.dp, least: Dp = 48.dp): List<List<String>> {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(words, width, density, style) { with(density) {
        val room = width.roundToPx() - 2 * PANEL_EDGE.roundToPx()
        val rows = mutableListOf<MutableList<String>>()
        var used = 0
        for (word in words) {
            val chip = maxOf(least.roundToPx(),
                measurer.measure(word, style, softWrap = false).size.width + 2 * edge.roundToPx())
            if (rows.isEmpty() || used + CHIP_GAP.roundToPx() + chip > room) {
                rows += mutableListOf<String>()
                used = -CHIP_GAP.roundToPx()
            }
            used += CHIP_GAP.roundToPx() + chip
            rows.last() += word
        }
        rows
    } }
}

/** Heights of a chip row and of the panel's heading. */
@Composable
private fun chipHeights(heading: String): Pair<Dp, Dp> {
    val measurer = rememberTextMeasurer()
    return with(LocalDensity.current) {
        maxOf(48.dp, (measurer.measure("Й", WORD_STYLE).size.height + 2 * 4.dp.roundToPx()).toDp()) to
            measurer.measure(heading, HEADING_STYLE).size.height.toDp()
    }
}

internal fun rowsIn(room: Dp, line: Dp) = ((room + CHIP_GAP) / (line + CHIP_GAP)).toInt().coerceAtLeast(1)

/** [words] in parts whose panels are no taller than [limit]. */
@Composable
internal fun wordPanels(words: List<String>, title: Int, width: Dp, limit: Dp): List<List<String>> {
    val (line, head) = chipHeights(stringResource(title))
    return chipRows(words, width).chunked(rowsIn(limit - 2 * PANEL_EDGE - head - 8.dp, line)).map { it.flatten() }
}

/**
 * A panel that holds words (bonus, or not found) as chips in rows. With [scroll], rows that do not fit page to the
 * side; above font scale 1.3 they scroll.
 */
@Composable
internal fun BonusWords(
    words: List<String>, p: Palette, modifier: Modifier, scroll: Boolean = true, wordTag: String = "bonus-word",
    title: Int = R.string.bonus_words, define: (String) -> Unit,
) {
    val panel = modifier.clip(RoundedCornerShape(20.dp)).background(p.surface)
    val heading = stringResource(title)
    if (largeFont && scroll) return Column(panel.verticalScroll(rememberScrollState()).padding(PANEL_EDGE),
        Arrangement.spacedBy(8.dp)) {
        Label(heading, 17, p.ink, bold = true)
        WordChips(words, p, wordTag, define)
    }
    BoxWithConstraints(panel) {
        val rows = chipRows(words, maxWidth)
        val (line, head) = chipHeights(heading)
        // A short panel gives up its margin before it gives up the row.
        val margin = if (maxHeight - 2 * PANEL_EDGE - head - 8.dp < line) 6.dp else PANEL_EDGE
        val fit = if (scroll) rowsIn(maxHeight - 2 * margin - head - 8.dp, line) else rows.size.coerceAtLeast(1)
        val pages = rows.chunked(fit)
        val state = rememberPages(pages.size)
        Column(Modifier.padding(horizontal = PANEL_EDGE, vertical = margin), Arrangement.spacedBy(8.dp)) {
            Row(Modifier.then(if (pages.size > 1) Modifier.fillMaxWidth() else Modifier), Arrangement.spacedBy(8.dp),
                Alignment.CenterVertically) {
                Label(heading, 17, p.ink, if (pages.size > 1) Modifier.weight(1f) else Modifier, bold = true,
                    autoSize = TextAutoSize.StepBased(10.sp, 17.sp))
                if (pages.size > 1) PageDots(state, p)
            }
            if (pages.size <= 1) WordChips(words, p, wordTag, define)
            else HorizontalPager(state, Modifier.fillMaxWidth().height((line + CHIP_GAP) * fit - CHIP_GAP),
                pageSpacing = 2 * PANEL_EDGE, verticalAlignment = Alignment.Top) {
                WordChips(pages[it].flatten(), p, wordTag, define)
            }
        }
    }
}

@Composable
private fun WordChips(words: List<String>, p: Palette, tag: String, define: (String) -> Unit) {
    if (words.isEmpty()) return Label(stringResource(R.string.no_bonus_words), 15, p.muted, multiline = true)
    val gap = Arrangement.spacedBy(CHIP_GAP)
    FlowRow(horizontalArrangement = gap, verticalArrangement = gap) {
        // A word longer than the panel is drawn smaller.
        for (word in words) Label(word, 15, p.ink, Modifier.menuClick(tag, beat = null) { define(word) }
            .background(p.bg, RoundedCornerShape(10.dp)).wrapContentSize(Alignment.Center)
            .padding(horizontal = 9.dp, vertical = 4.dp),
            autoSize = if (word.length > 12) TextAutoSize.StepBased(8.sp, 15.sp) else null)
    }
}
