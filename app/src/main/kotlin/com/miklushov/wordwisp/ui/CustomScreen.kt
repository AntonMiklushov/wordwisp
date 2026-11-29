package com.miklushov.wordwisp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.miklushov.wordwisp.engine.Cell
import com.miklushov.wordwisp.engine.CustomResult
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.ShareCode
import com.miklushov.wordwisp.engine.Tier
import kotlin.math.ceil
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val EDITOR_COLS = 9
private const val EDITOR_ROWS = 7
private const val SHARE_SEED_LIMIT = 1 shl 24
private val editorCellOutline = RoundedCornerShape(24)
private val editorShapeSaver = listSaver<Set<Cell>, Int>(
    save = { shape -> shape.map { it.r * EDITOR_COLS + it.c } },
    restore = { indices -> indices.mapTo(mutableSetOf()) { Cell(it / EDITOR_COLS, it % EDITOR_COLS) } },
)

@Composable
fun CustomScreen(engine: Engine, onPlay: (level: Level, code: String) -> Unit, modifier: Modifier = Modifier) {
    var shape by rememberSaveable(stateSaver = editorShapeSaver) { mutableStateOf(emptySet()) }
    val code = rememberTextFieldState()
    val input = code.text.toString()
    var codeError by remember(input) { mutableStateOf<String?>(null) }
    var constrained by remember { mutableStateOf<Set<Cell>?>(null) }
    var busy by remember { mutableStateOf(false) }
    val errors = remember(engine, shape) { engine.shapeErrors(shape) }
    val errorCells = remember(errors) { errors.flatMap { it.cells }.toSet() }
    val palette = rememberPalette(Tier.HARD.ordinal)
    val feedback by rememberUpdatedState(rememberFeedback())
    val play by rememberUpdatedState(onPlay)
    val scope = rememberCoroutineScope()

    fun edit(cell: Cell, fill: Boolean) {
        if (busy || (cell in shape) == fill) return
        shape = if (fill) shape + cell else shape - cell
        constrained = null
        feedback(if (fill) Beat.Select else Beat.Back, 0)
    }

    fun fill(cells: Set<Cell>, seed: Int, importedCode: String? = null) {
        if (busy) return
        busy = true
        constrained = null
        codeError = null
        scope.launch {
            try {
                when (val result = withContext(Dispatchers.Default) { engine.custom(cells, seed) }) {
                    is CustomResult.Filled -> play(result.level, importedCode ?: ShareCode.encode(cells, seed))
                    is CustomResult.Invalid -> codeError = result.errors.joinToString("\n") { it.message }
                    is CustomResult.NoFill -> {
                        val top = cells.minOf { it.r }
                        val left = cells.minOf { it.c }
                        if (importedCode != null) shape = cells.mapTo(mutableSetOf()) { Cell(it.r - top, it.c - left) }
                        constrained = result.region.mapTo(mutableSetOf()) {
                            if (importedCode == null) Cell(it.r + top, it.c + left) else it
                        }
                    }
                }
            } finally {
                busy = false
            }
        }
    }

    Column(modifier.widthIn(max = 456.dp).fillMaxSize().background(palette.bg)
        .verticalScroll(rememberScrollState()).padding(12.dp), Arrangement.spacedBy(8.dp)) {
        Label("Custom grid", 27, palette.ink, bold = true)
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val side = with(LocalDensity.current) { (maxWidth.roundToPx() / EDITOR_COLS).toDp() }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Column(Modifier.pointerInput(busy, side) {
                    if (busy) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val stride = size.width.toFloat() / EDITOR_COLS
                        fun cellAt(point: Offset): Cell? {
                            if (point.x !in 0f..<size.width.toFloat() || point.y !in 0f..<size.height.toFloat()) return null
                            return Cell((point.y / stride).toInt(), (point.x / stride).toInt())
                        }
                        val first = cellAt(down.position) ?: return@awaitEachGesture
                        val paint = first !in shape
                        edit(first, paint)
                        down.consume()
                        var from = down.position
                        fun trace(to: Offset) {
                            val delta = to - from
                            val steps = ceil(delta.getDistance() * 4 / stride).toInt()
                            for (step in 1..steps) cellAt(from + delta * (step.toFloat() / steps))?.let { edit(it, paint) }
                            from = to
                        }
                        do {
                            val point = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (point.isConsumed) break
                            for (sample in point.historical) trace(sample.position)
                            trace(point.position)
                            point.consume()
                        } while (point.pressed)
                    }
                }.semantics { contentDescription = "Shape editor" }) {
                    repeat(EDITOR_ROWS) { r -> Row {
                        repeat(EDITOR_COLS) { c ->
                            val cell = Cell(r, c)
                            val filled = cell in shape
                            val status = when (cell) {
                                in errorCells -> "error"
                                in constrained.orEmpty() -> "constrained"
                                else -> null
                            }
                            Box(Modifier.size(side).testTag("ecell:$r:$c").semantics {
                                role = Role.Button
                                contentDescription = "Row ${r + 1}, column ${c + 1}"
                                selected = filled
                                if (status != null) stateDescription = status
                                if (busy) disabled() else onClick {
                                    edit(cell, cell !in shape)
                                    true
                                }
                            }.padding(1.dp).background(if (filled) palette.accent else palette.bg, editorCellOutline)
                                .border(1.4.dp, if (filled) palette.accent else palette.hairline, editorCellOutline),
                                contentAlignment = Alignment.Center) {
                                if (status != null) Label(if (status == "error") "!" else "×", 20,
                                    palette.onAccent, Modifier.clearAndSetSemantics {}, bold = true, fixed = true)
                            }
                        }
                    } }
                }
            }
        }
        if (errors.isNotEmpty()) EditorMessage("shape-errors", errors.joinToString("\n") { it.message }, palette)
        if (constrained != null) EditorMessage("no-fill", "No words fit this shape. Try changing the marked cells.", palette)
        EditorButton("generate", if (busy) "Generating…" else "Generate", palette,
            !busy && shape.isNotEmpty() && errors.isEmpty(), Modifier.fillMaxWidth()) {
            fill(shape, Random.nextInt(SHARE_SEED_LIMIT))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(code, Modifier.weight(1f).testTag("code-input")
                .semantics { contentDescription = "Share code" }, enabled = !busy, lineLimits = TextFieldLineLimits.SingleLine,
                textStyle = TextStyle(color = palette.ink, fontSize = 16.sp), cursorBrush = SolidColor(palette.ink),
                decorator = { field ->
                    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).background(palette.surface, RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
                        if (input.isEmpty()) Label("Share code", 16, palette.ink, Modifier.clearAndSetSemantics {})
                        field()
                    }
                })
            EditorButton("import", "Import", palette, !busy) {
                val decoded = try {
                    ShareCode.decode(input)
                } catch (_: IllegalArgumentException) {
                    codeError = "Invalid share code."
                    null
                }
                if (decoded != null) fill(decoded.cells, decoded.seed, input)
            }
        }
        codeError?.let { EditorMessage("code-error", it, palette) }
    }
}

@Composable
private fun EditorButton(tag: String, text: String, p: Palette, enabled: Boolean, modifier: Modifier = Modifier,
                         onClick: () -> Unit) {
    Box(modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
        .background(if (enabled) p.accent else p.surface, RoundedCornerShape(14.dp)).testTag(tag)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center) {
        Label(text, 17, if (enabled) p.onAccent else p.muted)
    }
}

@Composable
private fun EditorMessage(tag: String, text: String, p: Palette) {
    Label(text, 16, p.ink, Modifier.testTag(tag).semantics { liveRegion = LiveRegionMode.Polite }, multiline = true)
}
