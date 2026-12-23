package com.miklushov.wordwisp.ui

import android.content.res.Resources
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.*
import androidx.compose.ui.res.stringResource
import com.miklushov.wordwisp.EngineAssets
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.R
import com.miklushov.wordwisp.allowedChaos
import com.miklushov.wordwisp.chaoticCode
import com.miklushov.wordwisp.encode
import com.miklushov.wordwisp.level
import com.miklushov.wordwisp.pack
import com.miklushov.wordwisp.unpackCell
import com.miklushov.wordwisp.engine.*
import kotlin.math.ceil
import kotlin.random.Random
import kotlinx.coroutines.*
import org.json.JSONArray

private const val EDITOR_COLS = 9
private const val EDITOR_ROWS = 7
private val editorCellOutline = RoundedCornerShape(24)
private val editorShapeSaver = listSaver<Set<Cell>, Int>(
    save = { shape -> shape.map { it.pack(EDITOR_COLS) } },
    restore = { indices -> indices.mapTo(mutableSetOf()) { it.unpackCell(EDITOR_COLS) } },
)

private val editorFillSaver = Saver<Pair<Level, String>?, List<String>>(
    save = { it?.let { (level, code) -> listOf(level.encode(), code) } },
    restore = { saved -> (JSONArray(saved[0]).level() to saved[1]).takeIf { allowedChaos(chaoticCode(it.second)) } },
)

@Composable
fun CustomScreen(
    engine: Engine, onPlay: (level: Level, code: String) -> Unit, modifier: Modifier = Modifier,
    previewFill: Boolean = false,
) = CustomScreen(engine, onPlay, modifier, previewFill, store = null)

@Composable
internal fun CustomScreen(
    engine: Engine, onPlay: (level: Level, code: String) -> Unit, modifier: Modifier,
    previewFill: Boolean, store: ProgressStore?, enableChaos: () -> Unit = {},
) {
    val chaos = LocalGameSettings.current.chaos
    val confirm = remember { GameMenuState() }
    var pending by remember { mutableStateOf<Decoded?>(null) }
    var shape by rememberSaveable(stateSaver = editorShapeSaver) { mutableStateOf(store?.editorShape().orEmpty()) }
    val initialCode = remember(store) { store?.editorCode().orEmpty() }
    val code = rememberTextFieldState(initialText = initialCode)
    val input = code.text.toString()
    var codeError by remember(input) { mutableStateOf<String?>(null) }
    var constrained by remember { mutableStateOf<Set<Cell>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var filled by rememberSaveable(stateSaver = editorFillSaver) { mutableStateOf(store?.editorFill()) }
    if (store != null) {
        LaunchedEffect(code, store) {
            snapshotFlow { code.text.toString() }.collect {
                if (it != store.editorCode()) store.saveEditorCode(it)
            }
        }
        DisposableEffect(code, store) {
            onDispose {
                val text = code.text.toString()
                if (text != store.editorCode()) store.saveEditorCode(text)
            }
        }
    }
    val errors = remember(engine, shape) { engine.shapeErrors(shape) }
    val errorCells = remember(errors) { errors.flatMapTo(mutableSetOf()) { it.cells } }
    val palette = rememberPalette()
    val feedback by rememberUpdatedState(rememberFeedback())
    val play by rememberUpdatedState(onPlay)
    val scope = rememberCoroutineScope()

    val resources = LocalResources.current
    val context = LocalContext.current
    val editorDescription = stringResource(R.string.shape_editor)
    val shareCode = stringResource(R.string.share_code)

    fun edit(cell: Cell, fill: Boolean) {
        if (busy || (cell in shape) == fill) return
        shape = if (fill) shape + cell else shape - cell
        store?.saveEditorShape(shape)
        filled = null
        constrained = null
        feedback(if (fill) Beat.Select else Beat.Back, 0)
    }

    fun fill(cells: Set<Cell>, seed: Int, imported: Decoded? = null) {
        if (busy) return
        busy = true
        filled = null
        store?.saveEditorFill(null)
        constrained = null
        codeError = null
        scope.launch {
            try {
                val dictionary = imported?.let { if (it.yo) "ru-yo" else it.language } ?: store?.newDictionary() ?: engine.language
                val source = if (dictionary == engine.language) engine else EngineAssets.load(context, dictionary).await().getOrNull()
                if (source == null) {
                    codeError = resources.getString(R.string.custom_dictionary_unavailable)
                    return@launch
                }
                when (val result = withContext(Dispatchers.Default) {
                    if (imported?.chaotic ?: chaos) source.custom(cells, seed, true) else source.custom(cells, seed)
                }) {
                    is CustomResult.Filled -> {
                        val canonical = imported?.let { ShareCode.encode(it) } ?: ShareCode.encode(cells, seed, source.language, chaos, yo = source.yo)
                        if (previewFill && imported == null) {
                            val preview = result.level to canonical
                            filled = preview
                            store?.saveEditorFill(preview)
                        } else {
                            if (imported != null) code.edit { replace(0, length, "") }
                            play(result.level, canonical)
                        }
                    }
                    is CustomResult.Invalid -> codeError = result.errors.map { it.localized(resources) }.distinct().joinToString("\n")
                    is CustomResult.NoFill -> {
                        val top = cells.minOf { it.r }
                        val left = cells.minOf { it.c }
                        if (imported != null) {
                            shape = cells.mapTo(mutableSetOf()) { Cell(it.r - top, it.c - left) }
                            store?.saveEditorShape(shape)
                        }
                        constrained = if (imported != null) result.region.toSet()
                            else result.region.mapTo(mutableSetOf()) { Cell(it.r + top, it.c + left) }
                    }
                }
            } finally { busy = false }
        }
    }

    val messages: @Composable (Modifier) -> Unit = { modifier ->
        if (errors.isNotEmpty()) {
            val messages = errors.map { it.localized(resources) }.distinct()
            EditorMessage("shape-errors", messages.joinToString("\n"), palette, modifier)
        }
        codeError?.let { EditorMessage("code-error", it, palette, modifier) }
    }
    val noFill: @Composable (Modifier) -> Unit = { modifier ->
        if (constrained != null) EditorMessage("no-fill", stringResource(R.string.shape_no_fill), palette, modifier)
    }
    val generationActions: @Composable () -> Unit = {
        ActionRow {
            ActionTile("generate", "custom", stringResource(if (busy) R.string.generating else R.string.generate), palette,
                main = filled == null, enabled = !busy && shape.isNotEmpty() && errors.isEmpty()) {
                fill(shape, Random.nextInt(1 shl 24))
            }
            filled?.let { (level, canonical) ->
                ShareMenu(palette, codeMessage(level.shareCode(canonical)), code = true, main = false)
                ActionTile("play-custom", "next", stringResource(R.string.play), palette, main = true) { play(level, canonical) }
            }
        }
    }

    val codeRow: @Composable () -> Unit = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(code, Modifier.weight(1f).testTag("code-input")
                .semantics { contentDescription = shareCode }, enabled = !busy, lineLimits = TextFieldLineLimits.SingleLine,
                textStyle = TextStyle(color = palette.ink, fontSize = 16.sp, fontFamily = appFont), cursorBrush = SolidColor(palette.ink),
                decorator = { field ->
                    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).background(palette.surface, RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
                        // Kept in layout once text is typed, so the first character does not change the field's height.
                        Label(shareCode, 16, palette.muted,
                            Modifier.alpha(if (input.isEmpty()) 1f else 0f).clearAndSetSemantics {}, multiline = true)
                        field()
                    }
                })
            Menu("import", stringResource(R.string.import_code), palette, accent = true, enabled = !busy,
                modifier = Modifier, alignment = Alignment.Center) {
                val decoded = ShareCode.find(input)
                if (decoded == null) codeError = resources.getString(R.string.invalid_code)
                else if (!allowedChaos(decoded.chaotic))
                    codeError = resources.getString(R.string.code_unavailable)
                else if (!ShareCode.isCurrent(decoded))
                    codeError = resources.getString(R.string.old_code)
                else if (decoded.chaotic && !chaos) {
                    pending = decoded
                    confirm.mounted = true
                    confirm.open = true
                } else fill(decoded.cells, decoded.seed, decoded)
            }
        }
    }
    val editor: @Composable (Dp) -> Unit = { side ->
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Column(Modifier.pointerInput(busy, side) {
                if (busy) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val stride = size.width.toFloat() / EDITOR_COLS
                    fun cellAt(point: Offset) =
                        if (point.x in 0f..<size.width.toFloat() && point.y in 0f..<size.height.toFloat())
                            Cell((point.y / stride).toInt(), (point.x / stride).toInt()) else null
                    val first = cellAt(down.position) ?: return@awaitEachGesture
                    val paint = first !in shape
                    edit(first, paint)
                    var from = down.position
                    fun trace(to: Offset) {
                        val delta = to - from
                        val steps = ceil(delta.getDistance() * 4 / stride).toInt()
                        for (step in 1..steps) cellAt(from + delta * (step.toFloat() / steps))?.let { edit(it, paint) }
                        from = to
                    }
                    trackPointer(down) { point -> point.segments { _, to -> trace(to) } }
                }
            }.semantics { contentDescription = editorDescription }) {
                repeat(EDITOR_ROWS) { r -> Row {
                    repeat(EDITOR_COLS) { c ->
                        val cell = Cell(r, c)
                        val filled = cell in shape
                        val position = stringResource(R.string.across_row_column, r + 1, c + 1)
                        val status = when (cell) {
                            in errorCells -> stringResource(R.string.shape_error)
                            in constrained.orEmpty() -> stringResource(R.string.shape_constrained)
                            else -> null
                        }
                        val paint by animateFloatAsState(if (filled) 1f else 0f, tween(120))
                        Box(Modifier.size(side).testTag("ecell:$r:$c").semantics {
                            role = Role.Button
                            contentDescription = position
                            selected = filled
                            if (status != null) stateDescription = status
                            if (busy) disabled() else onClick { edit(cell, cell !in shape); true }
                        }.padding(1.dp).background(lerp(palette.bg, palette.accent, paint), editorCellOutline)
                            .border(1.4.dp, lerp(palette.hairline, palette.accent, paint), editorCellOutline),
                            contentAlignment = Alignment.Center) {
                            if (status != null) Label(if (cell in errorCells) "!" else "×", 20,
                                palette.onAccent, Modifier.clearAndSetSemantics {}, bold = true, fixed = true)
                        }
                    }
                } }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    // The editor fits its window; only a very large font, or a window split very short, scrolls.
    // Asked of the window without the keyboard: the code field must not move, and lose its focus, when that opens.
    val beside = !largeFont && maxWidth > maxHeight && LocalConfiguration.current.screenHeightDp in 280 until 480
    val fits = beside || !largeFont && maxHeight >= 300.dp
    val short = maxHeight < 240.dp
    // At a large font a long list of errors scrolls, so that it never takes the grid's room.
    val capped = Modifier.heightIn(max = maxHeight * .25f)
    Page("custom-screen", palette, stringResource(R.string.custom_grid), scroll = !fits,
        modifier = modifier.widthIn(max = if (beside) 540.dp else 456.dp).background(palette.bg), actions = { compact ->
            if (!fits && !compact) messages(capped.verticalScroll(rememberScrollState()))
            if (!beside) codeRow()
            if (!compact && !(beside && short)) generationActions()
        }) { compact ->
        if (compact) messages(Modifier)
        BoxWithConstraints(if (fits) Modifier.weight(1f).fillMaxWidth() else Modifier.fillMaxWidth(),
            contentAlignment = Alignment.TopCenter) {
            val across = with(LocalDensity.current) { ((if (beside) maxWidth * .56f else maxWidth).roundToPx() / EDITOR_COLS).toDp() }
            if (!fits) return@BoxWithConstraints editor(across)
            // Room for the messages is kept while there are none, so the grid never moves under a drawing finger.
            val kept = if (beside) 0.dp else 8.dp + 58.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            val side = with(LocalDensity.current) { minOf(across.roundToPx(), (maxHeight - kept).coerceAtLeast(0.dp).roundToPx() / EDITOR_ROWS).toDp() }
            // Each message has its share of the room.
            val share: @Composable ColumnScope.() -> Unit = {
                messages(Modifier.weight(1f, fill = false))
                noFill(Modifier.weight(1f, fill = false))
            }
            if (beside) Row(Modifier.fillMaxSize(), Arrangement.spacedBy(12.dp)) {
                editor(side)
                Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp), content = share)
                    codeRow()
                }
            } else Column(Modifier.fillMaxSize(), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                editor(side)
                Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.spacedBy(8.dp), content = share)
            }
        }
        if (!fits) noFill(Modifier)
        if (compact) generationActions()
    }
    ChaosConfirm(palette, confirm) {
        enableChaos()
        pending?.let { fill(it.cells, it.seed, it) }
        pending = null
    }
    }
}

internal val Level.language: String get() = if (wheel.any { it.lowercaseChar() in 'а'..'я' }) "ru" else "en"

// Older Russian saves have an English-format code but still retain their board.
internal fun Level.shareCode(code: String): String {
    val decoded = runCatching { ShareCode.decode(code) }.getOrNull() ?: return code
    return if (decoded.language == "en" && language == "ru")
        ShareCode.encode(decoded.copy(language = "ru")) else code
}

private fun ShapeError.localized(resources: Resources): String = resources.getString(when {
    message == "empty shape" -> R.string.shape_empty
    message == "larger than the 9x7 box" -> R.string.shape_too_large
    message == "cell in no run" -> R.string.shape_isolated_cell
    message == "not connected" -> R.string.shape_disconnected
    message.startsWith("run of ") -> R.string.shape_run_length
    else -> R.string.shape_invalid
}, cells.size)

@Composable
private fun EditorMessage(tag: String, text: String, p: Palette, modifier: Modifier) =
    Label(text, 16, p.ink, modifier.testTag(tag).semantics { liveRegion = LiveRegionMode.Polite }, multiline = true,
        autoSize = if (largeFont) null else TextAutoSize.StepBased(9.sp, 16.sp, .5.sp))
