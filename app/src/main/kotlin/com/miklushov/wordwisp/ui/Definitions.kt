package com.miklushov.wordwisp.ui

import android.content.res.AssetManager
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.OnBackPressedCallback
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.*
import com.miklushov.wordwisp.R
import com.miklushov.wordwisp.engine.Engine
import java.util.zip.GZIPInputStream
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

private data class Definition(val heading: String, val text: String?)

/** Reads the sorted `word, source, text` lines only as far as the last wanted word; absent words are absent. Null wants all. */
private fun AssetManager.lines(path: String, wanted: Set<String>?): Map<String, Pair<String, String>> {
    val last = if (wanted == null) null else wanted.maxOrNull() ?: return emptyMap()
    // The outer `use` closes the asset even when the gzip header cannot be read.
    return open(path).use { file ->
        GZIPInputStream(file).bufferedReader().useLines { lines ->
            lines.map { it.split('\t', limit = 3) }.takeWhile { last == null || it[0] <= last }
                .filter { wanted == null || it[0] in wanted }.associate { it[0] to (it[1] to it[2]) }
        }
    }
}

/** The entry of every word, in the given order; a link names its base word and takes its text. */
private fun AssetManager.definitions(language: String, words: List<String>, engine: Engine? = null): List<Definition> {
    val shown = words.map(String::lowercase)
    // With ё on: the words whose card is not the one of their folded key. Unreadable means no text, never another word's.
    val own = if (engine?.yo != true) emptyMap() else
        runCatching { lines("ru/yo-definitions.bin", null) }.getOrElse { return shown.map { Definition(it, null) } }
    // The data keys fold ё to е.
    fun key(word: String) = word.replace('ё', 'е')
    fun read(words: List<String>) = runCatching {
        lines(if (language == "ru") "ru/definitions.bin" else "definitions.bin", words.filter { it !in own }.mapTo(mutableSetOf(), ::key))
    }.getOrDefault(emptyMap())
    val found = read(shown)
    val lines = shown.map { own[it] ?: found[key(it)] }
    // A folded link names its base without ё; the engine knows how the grids spell it.
    val bases = shown.zip(lines) { word, line ->
        line?.takeIf { it.first == "=" }?.second?.let { if (word in own) it else engine?.spelling(it) ?: it }
    }
    val texts = read(bases.filterNotNull())
    return shown.indices.map { i ->
        val base = bases[i] ?: return@map Definition(shown[i], lines[i]?.second?.ifEmpty { null })
        Definition("${shown[i]} → $base", (own[base] ?: texts[key(base)])?.second?.ifEmpty { null })
    }
}

/** Reads on IO. Frames keep coming until it is done, so the screen is not idle while it still shows the old state. */
private suspend fun <T> offMain(read: () -> T): T = coroutineScope {
    val result = async(Dispatchers.IO) { read() }
    while (!result.isCompleted) withFrameNanos {}
    result.await()
}

/** The node under TalkBack's focus. Compose has no public handle for it, so the provider is asked node by node. */
private fun View.accessibilityFocus(): Int? {
    if (context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled != true) return null
    val provider = accessibilityNodeProvider ?: return null
    fun find(node: SemanticsNode): Int? =
        node.id.takeIf { provider.createAccessibilityNodeInfo(it)?.isAccessibilityFocused == true }
            ?: node.children.firstNotNullOfOrNull(::find)
    return (this as? RootForTest)?.let { find(it.semanticsOwner.unmergedRootSemanticsNode) }
}

// Bounds are in the layer's pixels; `word` is what the card must leave visible, `from` where it still is at the tap.
private data class Ask(
    val words: List<String>, val word: List<Rect>, val keep: Rect?, val from: List<Rect>, val bonus: Boolean,
    // Run when Back closes the card: brings back the list it was opened from.
    val reopen: (() -> Unit)?,
)

// A touch that closed a card. [end] runs once the finger is up and every cue the touch set off turned out silent.
internal class Gesture(private val end: () -> Unit) {
    // The finger itself.
    private var open = 1
    private var heard = false
    fun register() { open++ }
    fun settle(sounded: Boolean) {
        heard = heard || sounded
        if (--open == 0 && !heard) end()
    }
}

// The touch whose pointer event is being dispatched; main thread only.
internal var gesture: Gesture? = null

internal class Definitions {
    // The card's Back callback, switched in the same turn as the card: a quick second Back goes on to the next one.
    var back: OnBackPressedCallback? = null
    private var held by mutableStateOf<Any?>(null)
    private var ask: Any?
        get() = held
        set(value) {
            held = value
            back?.isEnabled = value != null
        }
    val open get() = ask != null
    // The card the current touch has just closed.
    internal var dropped: Any? = null
    /** Opens the card of [words], or closes it when it is the one open; returns the sound of that press. */
    fun show(
        words: List<String>, word: List<Rect> = emptyList(), keep: Rect? = null, from: List<Rect> = word,
        bonus: Boolean = false, reopen: (() -> Unit)? = null,
    ): Beat {
        val same = ((ask ?: dropped) as Ask?)?.words == words
        dropped = null
        ask = if (same) null else Ask(words, word, keep, from, bonus, reopen)
        return if (same) Beat.Close else Beat.Tap
    }
    fun close() {
        ask = null
    }
    internal val current get() = ask
}

/**
 * The card over [content]. Any touch outside it closes it and still reaches what is under it.
 * A change of size closes it too.
 */
@Composable
internal fun DefinitionLayer(
    definitions: Definitions, language: String, p: Palette, modifier: Modifier = Modifier, engine: Engine? = null,
    onGridCard: () -> Unit = {}, cardInset: Int = 0, content: @Composable BoxWithConstraintsScope.() -> Unit,
) {
    val feedback = rememberFeedback()
    var card by remember { mutableStateOf(Rect.Zero) }
    val view = LocalView.current
    // Where TalkBack was when the card opened; closing the card by its own action goes back there.
    var opener by remember { mutableStateOf<Int?>(null) }
    fun close() {
        if (!definitions.open) return
        feedback(Beat.Close, 0)
        definitions.close()
        opener?.let { view.accessibilityNodeProvider?.performAction(it, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null) }
    }
    // A Close still due when the page goes is dropped.
    var gone by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { gone = true } }
    BoxWithConstraints(modifier.pointerInput(definitions) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (card.contains(down.position)) return@awaitEachGesture
            definitions.dropped = definitions.current
            definitions.close()
            val touch = definitions.dropped?.let { Gesture { if (!gone) feedback(Beat.Close, 0) } }
            try {
                while (true) {
                    // Current only while an event passes: a cue sent between events is not this touch's.
                    gesture = touch
                    val event = awaitPointerEvent(PointerEventPass.Final)
                    gesture = null
                    if (event.changes.none { it.pressed }) break
                    awaitPointerEvent(PointerEventPass.Initial)
                }
            } finally {
                gesture = null
            }
            // A card shown again by this touch has had its own cue.
            if (definitions.dropped != null) touch?.settle(false)
            definitions.dropped = null
        }
    }) {
        // The card was placed for this size.
        LaunchedEffect(constraints) { definitions.close() }
        content()
        definitions.back = rememberBackCallback(definitions.open) {
            val reopen = (definitions.current as Ask?)?.reopen
            close()
            reopen?.invoke()
        }
        val ask = definitions.current as Ask?
        // The last card stays while it fades out.
        var shown by remember { mutableStateOf<Pair<Ask, List<Definition>>?>(null) }
        val motion = remember { Animatable(0f) }
        val assets = LocalContext.current.assets
        val moves = rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor != 0f
        LaunchedEffect(ask) {
            // Asked before the read, while TalkBack is still where the tap was.
            if (ask != null) opener = view.accessibilityFocus()
            // The new card opens finished, so its text is read while the old one leaves.
            val read = ask?.let { asked ->
                async {
                    offMain { assets.definitions(language, asked.words, engine) }.also {
                        // The press has sounded; a bonus word without a definition adds its verdict.
                        if (asked.bonus && it.first().text == null && definitions.current === asked) feedback(Beat.Dead, 0)
                    }
                }
            }
            if (shown != null) withContext(FadeDuration) { motion.animateTo(0f, tween(130)) }
            shown = null
            card = Rect.Zero
            if (read != null) {
                shown = ask to read.await()
                // Only a card opened from the grid has cells of its own; a bonus word's has none.
                if (ask?.word?.isNotEmpty() == true) onGridCard()
                withContext(FadeDuration) { motion.animateTo(1f, tween(160)) }
            }
        }
        shown?.let { (at, entries) ->
            Placed(at, cardInset, { card = it }) {
                DefinitionCard(entries, p, Modifier.graphicsLayer {
                    alpha = motion.value
                    if (moves) uniformScale(.92f + .08f * motion.value)
                }, ::close)
            }
        }
    }
}

/** Puts the card below or above the word, or in the largest free area beside it. */
@Composable
private fun Placed(ask: Ask, bottomInset: Int, placed: (Rect) -> Unit, content: @Composable () -> Unit) {
    Layout(content, Modifier.fillMaxSize()) { measurables, constraints ->
        val edge = 8.dp.toPx()
        val window = Rect(edge, edge, constraints.maxWidth - edge,
            constraints.maxHeight - maxOf(edge, bottomInset.toFloat()))
        val wanted = CARD_WIDTH.toPx()
        val enough = 140.dp.toPx() * fontScale
        fun Rect.minus(other: Rect) = if (!overlaps(other)) listOf(this) else listOf(
            Rect(left, top, right, other.top), Rect(left, other.bottom, right, bottom),
            Rect(left, top, other.left, bottom), Rect(other.right, top, right, bottom),
        ).filter { it.width > 0 && it.height > 0 }
        // The approved picture leaves about 0.4 of a cell between the word and the card.
        val cell = ask.word.firstOrNull()?.width ?: 0f
        fun areas(word: List<Rect>, gap: Float = cell * .4f) = (word.map { it.inflate(gap) } + listOfNotNull(ask.keep))
            .fold(listOf(window)) { free, taken -> free.flatMap { it.minus(taken) } }
        fun usable(area: Rect) = area.width >= 160.dp.toPx() && area.height >= enough
        fun box(cells: List<Rect>) = cells.reduce { a, b ->
            Rect(minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom))
        }
        fun size(area: Rect) = minOf(area.width, wanted) * minOf(area.height, enough * 2)
        fun below(free: List<Rect>, box: Rect) = free.filter { usable(it) && it.top >= box.bottom }.minByOrNull { it.top }
            ?: free.filter { usable(it) && it.bottom <= box.top }.maxByOrNull { it.bottom }
        val word = ask.word.takeIf { it.isNotEmpty() }?.let(::box)
        val area = if (word == null) areas(emptyList()).maxByOrNull { it.width * it.height } ?: window else {
            // The cells move in a straight line, so the box around both ends holds their whole path.
            val path = box(ask.word + ask.from)
            // The gap is a wish, a clear path is a must.
            val clear = if (path == word) null else listOf(cell * .4f, 0f).firstNotNullOfOrNull { gap ->
                areas(listOf(path), gap).let { free -> below(free, path) ?: free.filter(::usable).maxByOrNull(::size) }
            }
            clear ?: areas(listOf(word)).let { free ->
                below(free, word)
                    // A crossing's two words may leave no room around their common box.
                    ?: (free + areas(ask.word)).maxByOrNull(::size)
            } ?: window
        }
        val card = measurables.single().measure(Constraints(0, area.width.roundToInt(), 0, area.height.roundToInt()))
        val width = card.width
        // Centred on the screen, as in the approved picture, unless the free area is beside the word.
        val x = (window.center.x - width / 2f).coerceIn(area.left, maxOf(area.left, area.right - width))
        val y = when {
            word == null -> area.center.y - card.height / 2f
            area.top >= word.center.y -> area.top
            area.bottom <= word.center.y -> area.bottom - card.height
            else -> (word.center.y - card.height / 2f).coerceIn(area.top, maxOf(area.top, area.bottom - card.height))
        }
        placed(Rect(x, y, x + card.width, y + card.height))
        layout(constraints.maxWidth, constraints.maxHeight) { card.place(x.roundToInt(), y.roundToInt()) }
    }
}

private val CARD_WIDTH = 324.dp

/** Text size [size] in sp and the air that goes with it. */
private class CardLook(val size: Int) {
    private val small = size < 12
    val heading = size + if (small) 2 else 4
    val edge = if (small) 12.dp else 18.dp
    val margin = if (small) 6.dp else if (size < 16) 8.dp else 14.dp
    val gap = if (small) 3.dp else 6.dp
}

/** The card's width and look. A small area gets a wider card first, then smaller text. */
@Composable
private fun cardFit(entries: List<Pair<String, String>>, maxWidth: Dp, maxHeight: Dp): Pair<Dp, CardLook> {
    val usual = minOf(CARD_WIDTH, maxWidth)
    if (largeFont) return usual to CardLook(16)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(entries, maxWidth, maxHeight, density) { with(density) {
        val widest = minOf(maxWidth, 540.dp)
        fun fits(width: Dp, look: CardLook): Boolean {
            val limits = Constraints(maxWidth = (width.roundToPx() - 2 * look.edge.roundToPx()).coerceAtLeast(0))
            fun measured(text: String, size: Int, weight: FontWeight) = measurer.measure(text,
                TextStyle(fontFamily = appFont, fontWeight = weight, fontSize = size.sp), constraints = limits)
            val texts = entries.flatMap { (word, text) ->
                listOf(measured(word, look.heading, FontWeight.SemiBold), measured(text, look.size, FontWeight.Medium))
            }
            // Each further entry stands apart by a 4 dp spacer.
            val gaps = look.gap.roundToPx() * (3 * entries.size - 2) + 4.dp.roundToPx() * (entries.size - 1)
            return texts.none { it.breaksWord() } &&
                texts.sumOf { it.size.height } + gaps + 2 * look.margin.roundToPx() <= maxHeight.roundToPx()
        }
        val looks = (16 downTo 8).map(::CardLook)
        looks.firstNotNullOfOrNull { look ->
            listOf(usual, widest).firstOrNull { fits(it, look) }?.let { it to look }
        } ?: (widest to looks.last())
    } }
}

@Composable
private fun DefinitionCard(entries: List<Definition>, p: Palette, modifier: Modifier, close: () -> Unit) = BoxWithConstraints(modifier) {
    val none = stringResource(R.string.no_definition)
    val (width, look) = cardFit(entries.map { it.heading to (it.text ?: none) }, maxWidth, maxHeight)
    val closeLabel = stringResource(R.string.close_definition)
    val shape = RoundedCornerShape(20.dp)
    // The padding sits on an inner node, so that the tagged node's bounds are the card's own.
    Box(Modifier.width(width).testTag("definition").background(p.bg, shape).border(1.5.dp, p.accent, shape)
        .clickable(interactionSource = null, indication = null, onClickLabel = closeLabel, onClick = close)
        .semantics {
            paneTitle = entries.joinToString { it.heading }
            dismiss(closeLabel) { close(); true }
        }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = look.edge, vertical = look.margin),
            Arrangement.spacedBy(look.gap)) {
            entries.forEachIndexed { i, entry ->
                if (i > 0) Spacer(Modifier.height(4.dp))
                Label(entry.heading, look.heading, p.ink, Modifier.testTag("definition-word"), bold = true, multiline = true)
                Label(entry.text ?: none, look.size, if (entry.text == null) p.muted else p.ink,
                    Modifier.testTag("definition-text"), multiline = true)
            }
        }
    }
}
