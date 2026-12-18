package com.miklushov.wordwisp.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.activity.OnBackPressedCallback
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.miklushov.wordwisp.R
import kotlinx.coroutines.withContext

internal class GameMenuState {
    var mounted by mutableStateOf(false)
    var open by mutableStateOf(false)
}

@Composable
internal fun GameMenuButton(p: Palette, menu: GameMenuState, modifier: Modifier) {
    val label = stringResource(R.string.game_menu)
    Box(modifier.menuClick("game-menu", enabled = !menu.mounted) {
        menu.mounted = true
        menu.open = true
    }
        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(34.dp).background(p.surface, CircleShape)) {
            for (dot in -1..1) drawCircle(p.ink, 1.65.dp.toPx(), center + Offset(dot * 6.dp.toPx(), 0f))
        }
    }
}

/**
 * An overlay drawn last in the main window, over the page. Its [scrim] takes every touch while it is mounted, open or
 * fading out; a tap on it, or Back, dismisses it. [choose] runs an action once, at the moment of choice, and closes the
 * overlay by [close]; Back is released in the same breath, so a second Back goes to the next callback.
 */
@Composable
internal fun Overlay(
    close: () -> Unit, scrim: Color = Color.Transparent, alpha: () -> Float = { 1f },
    // An owner that must arm Back before the overlay is composed holds the callback itself.
    back: OnBackPressedCallback = rememberDismissBack(true, close),
    content: @Composable BoxWithConstraintsScope.(choose: (() -> Unit) -> Unit) -> Unit,
) {
    val feedback = rememberFeedback()
    fun choose(back: OnBackPressedCallback, action: () -> Unit) {
        if (!back.isEnabled) return
        back.isEnabled = false
        close()
        action()
    }
    val choose: (() -> Unit) -> Unit = { choose(back, it) }
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().graphicsLayer { this.alpha = alpha() }) {
        Box(Modifier.matchParentSize().background(scrim)
            .clickable(interactionSource = null, indication = null) { choose { feedback(Beat.Close, 0) } }
            .clearAndSetSemantics {})
        content(choose)
    }
}

/** An overlay's Back: it releases itself and closes, with one cue. */
@Composable
internal fun rememberDismissBack(enabled: Boolean, close: () -> Unit): OnBackPressedCallback {
    val feedback = rememberFeedback()
    return rememberBackCallback(enabled) {
        isEnabled = false
        close()
        feedback(Beat.Close, 0)
    }
}

@Composable
internal fun GameMenuSheet(p: Palette, menu: GameMenuState, home: () -> Unit, restart: () -> Unit) {
    if (!menu.mounted) return
    val progress = remember { Animatable(0f) }
    val slide = rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor != 0f
    LaunchedEffect(menu.open) {
        val target = if (menu.open) 1f else 0f
        if (slide) progress.animateTo(target, tween(185))
        else withContext(FadeDuration) { progress.animateTo(target, tween(150)) }
        if (!menu.open) menu.mounted = false
    }
    Overlay({ menu.open = false }, Color.Black.copy(alpha = .44f), { progress.value }) { choose ->
        val widest = if (LocalConfiguration.current.screenHeightDp < 480) 720.dp else 480.dp
        Column(Modifier.align(Alignment.BottomCenter).widthIn(max = widest).fillMaxWidth().graphicsLayer {
            if (slide) translationY = size.height * (1f - progress.value)
        }.background(p.bg, RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
            .pointerInput(Unit) { detectTapGestures {} }
            .verticalScroll(rememberScrollState()).padding(16.dp)) {
            ActionRow {
                ActionTile("menu-home", "home", stringResource(R.string.menu_home), p, beat = Beat.Close) { choose(home) }
                ActionTile("menu-restart", "restart", stringResource(R.string.menu_restart), p) { choose(restart) }
                ActionTile("menu-continue", "next", stringResource(R.string.continue_game), p, main = true, beat = Beat.Close) { choose {} }
            }
        }
    }
}
