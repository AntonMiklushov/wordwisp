package com.miklushov.wordwisp.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.miklushov.wordwisp.R
import kotlinx.coroutines.withContext

/** The warning before chaotic mode turns on, a sheet like the game menu. Cancel, the scrim and Back all leave it off. */
@Composable
internal fun ChaosConfirm(p: Palette, state: GameMenuState, turnOn: () -> Unit) {
    if (!state.mounted) return
    val progress = remember { Animatable(0f) }
    val feedback = rememberFeedback()
    val turnOnCue: (Beat, Int) -> Unit = remember(feedback) { { beat, _ -> feedback(beat, 3) } }
    val slide = rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor != 0f
    LaunchedEffect(state.open) {
        val target = if (state.open) 1f else 0f
        if (slide) progress.animateTo(target, tween(185))
        else withContext(FadeDuration) { progress.animateTo(target, tween(150)) }
        if (!state.open) state.mounted = false
    }
    Overlay({ state.open = false }, Color.Black.copy(alpha = .44f), { progress.value }) { choose ->
        val widest = if (LocalConfiguration.current.screenHeightDp < 480) 720.dp else 480.dp
        Column(Modifier.align(Alignment.BottomCenter).widthIn(max = widest).fillMaxWidth().graphicsLayer {
            if (slide) translationY = size.height * (1f - progress.value)
        }.testTag("chaos-confirm").background(p.bg, RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
            .pointerInput(Unit) { detectTapGestures {} }
            .verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Label(stringResource(R.string.chaos_mode), 20, p.ink, bold = true, multiline = true)
            Label(stringResource(R.string.chaos_warning), 16, p.ink, multiline = true)
            ActionRow {
                ActionTile("chaos-cancel", "close", stringResource(R.string.chaos_cancel), p) { choose {} }
                CompositionLocalProvider(LocalFeedback provides turnOnCue) {
                    ActionTile("chaos-on", "chaos", stringResource(R.string.chaos_turn_on), p, main = true) { choose(turnOn) }
                }
            }
        }
    }
}
