package com.miklushov.wordwisp.ui

import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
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

@Composable
internal fun GameMenuSheet(
    p: Palette, menu: GameMenuState, home: () -> Unit, restart: () -> Unit, restartOnTap: Boolean = false,
) {
    if (!menu.mounted) return
    val progress = remember { Animatable(0f) }
    var afterClose by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun close(action: (() -> Unit)? = null, immediately: Boolean = false) {
        if (!menu.open) return
        menu.open = false
        if (immediately) action?.invoke() else afterClose = action
    }

    val feedback = rememberFeedback()
    fun dismiss(feedbackAlreadyPlayed: Boolean = false) {
        if (!menu.open) return
        if (!feedbackAlreadyPlayed) feedback(Beat.Back, 0)
        close()
    }

    val slide = rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor != 0f
    rememberBackCallback(active = { menu.open }) { dismiss() }.also { SideEffect { it.isEnabled = menu.open } }
    LaunchedEffect(menu.open) {
        val target = if (menu.open) 1f else 0f
        if (slide) progress.animateTo(target, tween(185))
        else withContext(FadeDuration) { progress.animateTo(target, tween(150)) }
        if (!menu.open) {
            menu.mounted = false
            afterClose?.invoke()
        }
    }

    val activityBack = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
    // The focused window takes every Back; one that arrives during the exit goes on to the game.
    Popup(Alignment.Center, onDismissRequest = { if (menu.open) dismiss() else activityBack.onBackPressed() }, properties = PopupProperties(focusable = true)) {
        Box(Modifier.fillMaxSize().safeDrawingPadding().graphicsLayer { alpha = progress.value },
            contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = .44f))
                .clickable(interactionSource = null, indication = null, onClick = { dismiss() })
                .clearAndSetSemantics {})
            val widest = if (LocalConfiguration.current.screenHeightDp < 480) 720.dp else 480.dp
            Column(Modifier.widthIn(max = widest).fillMaxWidth().graphicsLayer {
                if (slide) translationY = size.height * (1f - progress.value)
            }.background(p.bg, RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                .pointerInput(Unit) { detectTapGestures {} }
                .verticalScroll(rememberScrollState()).padding(16.dp)) {
                ActionRow {
                    ActionTile("menu-home", "home", stringResource(R.string.menu_home), p) { close(home) }
                    ActionTile("menu-restart", "restart", stringResource(R.string.menu_restart), p) {
                        close(restart, immediately = restartOnTap)
                    }
                    ActionTile("menu-continue", "next", stringResource(R.string.continue_game), p, main = true) {
                        dismiss(feedbackAlreadyPlayed = true)
                    }
                }
            }
        }
    }
}
