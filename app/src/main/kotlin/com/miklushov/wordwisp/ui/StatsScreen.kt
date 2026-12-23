package com.miklushov.wordwisp.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.times
import com.miklushov.wordwisp.BloomScore
import com.miklushov.wordwisp.DailyStats
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.R
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.dailyDate
import com.miklushov.wordwisp.dailyIndex
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.engine.Tier
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers

private val panelShape = RoundedCornerShape(20.dp)
private val tileShape = RoundedCornerShape(14.dp)
private val dayShape = RoundedCornerShape(6.dp)
private val timeStarts = listOf(0L, 60L, 120L, 180L, 300L, 600L)
private val timeIds = listOf("lt1", "1-2", "2-3", "3-5", "5-10", "10plus")
private val timeLabels = listOf("<1", "1–2", "2–3", "3–5", "5–10", "10+")

@Composable
internal fun StatsScreen(store: ProgressStore, today: LocalDate, p: Palette, difficulty: Tier, home: () -> Unit, clock: () -> Stamp) {
    val first = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(4)
    val loaded by key(store, today, difficulty) {
        load(Unit, Dispatchers.Default) {
            store.endBloom(clock, abandon = false)
            Triple(store.words() to store.history(), store.dailyActivity(first.dailyIndex()..today.dailyIndex()),
                Tier.entries.map(store::endlessSolved) to store.readBloomScores(difficulty))
        }
    }
    Arriving(loaded) { result ->
        val (totals, activity, counts) = result.getOrNull() ?: run {
            Page("stats-screen", p, stringResource(R.string.stats), home) {
                Label(stringResource(R.string.stats_unavailable), 17, p.muted, multiline = true)
                Label(result.exceptionOrNull()?.javaClass?.simpleName.orEmpty(), 13, p.muted, multiline = true)
            }
            return@Arriving
        }
        val (played, hintFreeByDay) = activity
        val (words, history) = totals
        val (daily, times) = history
        val (endless, scores) = counts
        val entrance = remember { Animatable(0f) }
        LaunchedEffect(entrance) { entrance.animateTo(1f, tween(620, easing = LinearEasing)) }
        val timeBars = remember(times) {
            val counts = IntArray(timeStarts.size)
            for (seconds in times) counts[timeStarts.indexOfLast { seconds >= it }.coerceAtLeast(0)]++
            timeIds.indices.map { Bar(timeIds[it], counts[it], timeLabels[it]) }
        }
        val tierTitles = Tier.entries.map { it.title() }
        val endlessBars = remember(endless, tierTitles) {
            Tier.entries.mapIndexed { i, tier -> Bar(tier.name, endless[i], tierTitles[i]) }
        }

        Page("stats-screen", p, stringResource(R.string.stats), home, scroll = largeFont) {
            val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
            // On a short page the charts give up height, and what stood in two lines stands in one.
            PagedBlocks(p, twoColumns = true) { width, limit ->
              val short = limit < 240.dp
              listOf(
                { WordsTile(words, p, entrance) },
                { DailyTiles(daily, p, entrance) },
                { Calendar(first, today, played, hintFreeByDay, p, entrance, short,
                    minOf((width - 58.dp) / 7 / 1.55f, (limit - 66.dp - 38.dp * scale) / 5)) },
                { Chart("time", R.string.stats_time, R.string.stats_empty_time, timeBars, p, short = short) {
                    VerticalBars("time", timeBars, p, entrance.value, minOf(94.dp, limit - 64.dp - 38.dp * scale), labeled = true)
                } },
                { Chart("endless", R.string.endless, R.string.stats_empty_endless, endlessBars, p, short = short) {
                    val (max, peak) = peak(endlessBars)
                    for ((i, bar) in endlessBars.withIndex()) {
                        val progress = entrance.value.phase(i, .08f)
                        val track: @Composable (Modifier) -> Unit = { modifier ->
                            BoxWithConstraints(modifier.height(8.dp).background(p.bg, CircleShape)) {
                                ChartBar("endless", bar, i == peak, p,
                                    Modifier.width(bar.length(maxWidth, max, progress)).fillMaxHeight())
                            }
                        }
                        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                            Label(bar.label, 14, p.ink, Modifier.weight(1f), multiline = true)
                            if (short) track(Modifier.weight(1f))
                            Label((bar.value * progress).roundToInt().toString(), 14, p.ink, bold = true, multiline = true)
                        }
                        if (!short) track(Modifier.fillMaxWidth())
                    }
                } },
                { BloomHistoryChart(scores, p, entrance.asState(), tier = difficulty, limit = limit) },
              )
            }
        }
    }
}

private fun List<BloomScore>.ranked() = withIndex().sortedBy { it.value.date }

@Composable
private fun List<IndexedValue<BloomScore>>.days(): List<String> {
    val locale = LocalResources.current.configuration.locales[0]
    val pattern = stringResource(R.string.score_date_pattern)
    return remember(this, locale, pattern) {
        val format = DateTimeFormatter.ofPattern(pattern, locale)
        map { (_, score) -> runCatching { LocalDate.parse(score.date).format(format) }.getOrDefault(score.date) }
    }
}

/** The best runs as chips by date, [highlight] being the run just played. */
internal class BloomDates(val captions: List<String>, private val ranks: List<Int>, val highlight: Int) {
    /** The chips in parts: all under the chart if it still fits [limit] with them, else for panels of their own. */
    @Composable
    fun parts(width: Dp, limit: Dp): List<IntRange> {
        val line = with(LocalDensity.current) { rememberTextMeasurer().measure("0", style).size.height.toDp() } + 8.dp
        val rows = chipRows(captions, width, style, 8.dp, 0.dp)
        val chart = 112.dp + 24.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        if (chart + (line + CHIP_GAP) * rows.size <= limit) return emptyList()
        var next = 0
        return rows.chunked(rowsIn(limit - 2 * PANEL_EDGE, line)).map { rows ->
            val first = next
            next += rows.sumOf { it.size }
            first until next
        }
    }

    @Composable
    fun Chips(part: IntRange, p: Palette, modifier: Modifier = Modifier) {
        val gap = Arrangement.spacedBy(CHIP_GAP)
        FlowRow(modifier.fillMaxWidth(), gap, gap) {
            for (i in part) {
                val selected = i == highlight
                Label(captions[i], 12, if (selected) p.onAccent else p.ink, Modifier.testTag("bloom-top:${ranks[i]}")
                    .semantics { hideFromAccessibility() }
                    .background(if (selected) p.accent else p.bg, RoundedCornerShape(10.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                    bold = selected, multiline = largeFont,
                    autoSize = if (largeFont) null else TextAutoSize.StepBased(8.sp, 12.sp))
            }
        }
    }

    @Composable
    fun Panel(part: IntRange, p: Palette) =
        Chips(part, p, Modifier.background(p.surface, panelShape).padding(PANEL_EDGE))

    private companion object {
        // The bold chip of this run is the widest.
        val style = androidx.compose.ui.text.TextStyle(fontFamily = appFont, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
    }
}

@Composable
internal fun bloomDates(scores: List<BloomScore>, current: BloomScore): BloomDates {
    val ranked = remember(scores) { scores.ranked() }
    val rank = scores.indexOfLast { it == current }
    val thisRun = stringResource(R.string.bloom_this_run)
    val days = ranked.days()
    return BloomDates(ranked.mapIndexed { i, (index, score) ->
        val caption = stringResource(R.string.bloom_score_date, score.score, days[i])
        if (index == rank) "$thisRun · $caption" else caption
    }, ranked.map { it.index }, ranked.indexOfFirst { it.index == rank })
}

/** With [dates] it is the chart under a result; [apart]: their chips have a panel of their own. */
@Composable
internal fun BloomHistoryChart(
    scores: List<BloomScore>, p: Palette, entrance: State<Float>, tier: Tier? = null,
    limit: Dp = Dp.Infinity, dates: BloomDates? = null, apart: Boolean = false,
) {
    val rankedByDate = remember(scores) { scores.ranked() }
    val bars = remember(rankedByDate) {
        rankedByDate.mapIndexed { i, score -> Bar(i.toString(), score.value.score) }
            .ifEmpty { List(10) { Bar(it.toString(), 0) } }
    }
    val days = rankedByDate.days()
    val title = if (dates == null) R.string.bloom else R.string.bloom_scores
    val short = limit < 240.dp
    Chart("bloom", title, R.string.stats_empty_bloom, bars, p, empty = scores.isEmpty(),
        summary = dates?.captions?.joinToString(),
        suffix = tier?.let { " · " + it.title() }.orEmpty(), short = short) {
        if (dates == null && scores.isNotEmpty()) {
            val best = bars.maxOf { it.value }
            val number: @Composable () -> Unit = {
                Label((best * entrance.value.phase(0, 0f)).roundToInt().toString(), if (short) 22 else 33, p.ink,
                    Modifier.testTag("stats-bloom-best"), bold = true, multiline = true)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Label(stringResource(R.string.stats_bloom_best), 13, p.muted, Modifier.weight(1f, fill = false), multiline = true)
                if (short) number()
            }
            if (!short) number()
        }
        VerticalBars("bloom", bars, p, entrance.value, highlight = dates?.highlight ?: -1,
            height = if (short) 40.dp else 68.dp)
        if (dates != null) {
            if (!apart) dates.Chips(dates.captions.indices, p, Modifier.padding(top = 4.dp))
        } else if (days.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                Label(days.first(), 11, p.muted, multiline = true)
                if (days.first() != days.last()) Label(days.last(), 11, p.muted, multiline = true)
            }
        }
    }
}

@Composable
private fun WordsTile(words: Int, p: Palette, entrance: Animatable<Float, *>) =
    Row(Modifier.fillMaxWidth().testTag("stats-words").background(p.surface, tileShape).padding(horizontal = 14.dp, vertical = 8.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Label(stringResource(R.string.stats_words), 16, p.ink, Modifier.weight(1f), bold = true, multiline = true)
        Label((words * entrance.value.phase(0, 0f)).roundToInt().toString(), 24, p.ink, bold = true, multiline = true)
    }

@Composable
private fun DailyTiles(stats: DailyStats, p: Palette, entrance: Animatable<Float, *>) {
    val tiles = listOf(
        Triple("played", R.string.stats_played, stats.played),
        Triple("completed", R.string.stats_completed, stats.completed),
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Label(stringResource(R.string.stats_daily), 19, p.ink, bold = true, multiline = true)
        Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) {
            for ((column, tile) in tiles.withIndex()) {
                val (id, caption, value) = tile
                Column(Modifier.weight(1f).fillMaxHeight().testTag("stats-tile:$id")
                    .background(p.surface, tileShape).padding(horizontal = 3.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    val progress = entrance.value.phase(column, .045f)
                    Label((value * progress).roundToInt().toString(), 24, p.ink, bold = true, multiline = true)
                    Label(stringResource(caption), 10, p.muted, multiline = true, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

private enum class DayState(val caption: Int) {
    UNAVAILABLE(R.string.stats_unavailable), UNPLAYED(R.string.stats_unplayed), PLAYED(R.string.stats_played),
    HINTED(R.string.stats_hinted), CLEAN(R.string.stats_clean), COMPLETED(R.string.stats_completed),
}

@Composable
private fun Calendar(
    first: LocalDate, today: LocalDate, played: Set<Int>, hintFreeByDay: Map<Int, Boolean?>,
    p: Palette, entrance: Animatable<Float, *>, short: Boolean, cell: Dp,
) {
    val dark = LocalGameSettings.current.dark()
    val locale = LocalResources.current.configuration.locales[0]
    val dateFormat = remember(locale) { DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale) }
    val gap = 5.dp
    Column(Modifier.fillMaxWidth().background(p.surface, panelShape).padding(14.dp), Arrangement.spacedBy(gap)) {
        PanelTitle(stringResource(R.string.stats_calendar), p, short)
        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
            for (day in DayOfWeek.values()) {
                Label(day.getDisplayName(TextStyle.NARROW_STANDALONE, locale), 11, p.muted,
                    Modifier.weight(1f).padding(vertical = 3.dp).semantics { hideFromAccessibility() },
                    multiline = true, textAlign = TextAlign.Center)
            }
        }
        repeat(5) { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                repeat(7) { column ->
                    val offset = row * 7 + column
                    val date = first.plusDays(offset.toLong())
                    val index = date.dailyIndex()
                    val state = when {
                        date < launchDate || date > today || dailyDate(index) != date -> DayState.UNAVAILABLE
                        hintFreeByDay[index] == true -> DayState.CLEAN
                        hintFreeByDay[index] == false -> DayState.HINTED
                        index in hintFreeByDay -> DayState.COMPLETED
                        index in played -> DayState.PLAYED
                        else -> DayState.UNPLAYED
                    }
                    val description = stringResource(state.caption)
                    val dateLabel = date.format(dateFormat)
                    Box(Modifier.weight(1f).height(cell).testTag("stats-cal:$date").semantics {
                        contentDescription = dateLabel
                        stateDescription = description
                        if (state == DayState.UNAVAILABLE) hideFromAccessibility()
                    }.graphicsLayer {
                        val progress = entrance.value.phase(offset, .017f)
                        alpha = progress
                        scaleX = .76f + .24f * progress
                        scaleY = scaleX
                    }.then(if (date == today) Modifier.border(1.5.dp, p.strong, dayShape).padding(3.dp) else Modifier)
                        .calendarCell(state, p, dark))
                }
            }
        }
    }
}

private fun Modifier.calendarCell(state: DayState, p: Palette, dark: Boolean) = when (state) {
    DayState.UNAVAILABLE -> background(if (dark) p.bg else p.bg.copy(alpha = .37f), dayShape)
    DayState.UNPLAYED -> background(if (dark) lerp(p.surface, p.hairline, .4f) else p.bg, dayShape)
    DayState.PLAYED -> border(if (dark) 1.5.dp else 1.dp, p.strong, dayShape)
    DayState.HINTED, DayState.COMPLETED -> background(lerp(p.surface, p.accent, .52f), dayShape)
    DayState.CLEAN -> background(p.accent, dayShape)
}

private data class Bar(val id: String, val value: Int, val label: String = "") {
    fun length(space: Dp, max: Int, progress: Float): Dp =
        if (max == 0) 5.dp else (space * (value.toFloat() / max) * progress).coerceAtLeast(1.dp)
}

private fun peak(bars: List<Bar>): Pair<Int, Int> {
    val max = bars.maxOf { it.value }
    return max to bars.indexOfFirst { it.value == max && max > 0 }
}

internal fun Float.phase(index: Int, step: Float): Float =
    LinearOutSlowInEasing.transform(((this - index * step) / .4f).coerceIn(0f, 1f))

/** Holds one line on a short page. */
@Composable
private fun PanelTitle(text: String, p: Palette, short: Boolean) = Label(text, 19, p.ink, bold = true,
    multiline = !short, autoSize = if (short) TextAutoSize.StepBased(11.sp, 19.sp) else null)

@Composable
private fun Chart(
    id: String, titleId: Int, emptyHint: Int, bars: List<Bar>, p: Palette,
    empty: Boolean = bars.all { it.value == 0 }, summary: String? = null, suffix: String = "", short: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val title = stringResource(titleId) + suffix
    val values = summary ?: bars.joinToString { if (it.label.isEmpty()) it.value.toString() else "${it.label}: ${it.value}" }
    Column(Modifier.fillMaxWidth().background(p.surface, panelShape).padding(14.dp), Arrangement.spacedBy(6.dp)) {
        PanelTitle(title, p, short)
        Column(Modifier.fillMaxWidth().testTag("stats-chart:$id").semantics(mergeDescendants = true) {
            contentDescription = "$title. $values"
        }, Arrangement.spacedBy(4.dp), content = content)
        if (empty) Label(stringResource(emptyHint), 13, p.muted, Modifier.testTag("stats-empty:$id"), multiline = true)
    }
}

@Composable
private fun VerticalBars(
    id: String, bars: List<Bar>, p: Palette, entrance: Float, height: Dp,
    labeled: Boolean = false, highlight: Int = -1,
) {
    val (max, peak) = peak(bars)
    val gap = if (labeled) 4.dp else 6.dp
    val wideLabels = labeled && LocalDensity.current.fontScale >= 1.5f
    val weights = bars.map { bar ->
        when {
            !wideLabels -> 1f
            bar.label.length == 2 -> .8f
            bar.label.length == 4 -> 1.35f
            bar.label.endsWith("+") -> 1.1f
            else -> 1f
        }
    }
    val plotHeight = if (max == 0) 0.dp else height + if (labeled) 24.dp else 0.dp
    Row(Modifier.fillMaxWidth().heightIn(min = plotHeight), Arrangement.spacedBy(gap), Alignment.Bottom) {
        for ((index, bar) in bars.withIndex()) {
            val progress = entrance.phase(index, .06f)
            val weight = weights[index]
            Column(Modifier.weight(weight), Arrangement.spacedBy(3.dp), Alignment.CenterHorizontally) {
                if (labeled) Label((bar.value * progress).roundToInt().toString(), 12, p.ink, multiline = true)
                val width = if (labeled) Modifier.fillMaxWidth(.76f / weight) else Modifier.widthIn(max = 28.dp).fillMaxWidth()
                val selected = index == highlight
                val current = if (selected) Modifier.border(1.5.dp, p.ink, CircleShape).semantics { this.selected = true }
                    else Modifier
                ChartBar(id, bar, index == peak || selected, p, width.height(bar.length(height, max, progress)).then(current))
            }
        }
    }
    if (labeled) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(gap)) {
        for ((i, bar) in bars.withIndex()) {
            Label(bar.label, 10, p.muted, Modifier.weight(weights[i]), multiline = true, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun ChartBar(id: String, bar: Bar, peak: Boolean, p: Palette, modifier: Modifier) =
    Spacer(modifier.testTag("stats-bar:$id:${bar.id}")
        .background(if (peak) p.accent else lerp(p.surface, p.accent, .4f), CircleShape))
