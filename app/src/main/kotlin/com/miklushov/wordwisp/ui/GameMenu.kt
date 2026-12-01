package com.miklushov.wordwisp.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.MutableTransitionState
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.miklushov.wordwisp.R

@Composable
internal fun GameMenu(p: Palette, home: () -> Unit, restart: () -> Unit, modifier: Modifier) {
    val visibility = remember { MutableTransitionState(false) }
    var afterClose by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun close(action: (() -> Unit)? = null) {
        if (!visibility.targetState) return
        afterClose = action
        visibility.targetState = false
    }

    val feedback = rememberFeedback()
    fun dismiss() {
        if (!visibility.targetState) return
        feedback(Beat.Back, 0)
        close()
    }

    BackHandler(enabled = visibility.targetState, onBack = ::dismiss)
    LaunchedEffect(visibility.isIdle, visibility.currentState) {
        if (visibility.isIdle && !visibility.currentState) {
            val action = afterClose
            afterClose = null
            action?.invoke()
        }
    }

    val label = stringResource(R.string.game_menu)
    Box(modifier.menuClick("game-menu") { visibility.targetState = true }
        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(34.dp).background(p.surface, CircleShape)) {
            for (dot in -1..1) drawCircle(p.ink, 1.65.dp.toPx(), center + Offset(dot * 6.dp.toPx(), 0f))
        }
    }

    if (visibility.currentState || visibility.targetState) {
        val slide = rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor != 0f
        Popup(Alignment.Center, onDismissRequest = ::dismiss, properties = PopupProperties(focusable = true)) {
            AnimatedVisibility(visibility, enter = fadeIn(tween(185)), exit = fadeOut(tween(185))) {
                Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.BottomCenter) {
                    Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = .44f))
                        .clickable(interactionSource = null, indication = null, onClick = ::dismiss)
                        .clearAndSetSemantics {})
                    val slideMotion = if (slide) Modifier.animateEnterExit(
                        enter = slideInVertically(tween(185)) { it },
                        exit = slideOutVertically(tween(185)) { it },
                    ) else Modifier
                    Column(Modifier.widthIn(max = 480.dp).fillMaxWidth().then(slideMotion)
                        .background(p.bg, RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                        .pointerInput(Unit) { detectTapGestures {} }
                        .verticalScroll(rememberScrollState()).padding(16.dp),
                        Arrangement.spacedBy(8.dp)) {
                        Menu("menu-continue", stringResource(R.string.continue_game), p, accent = true) { close() }
                        Menu("menu-restart", stringResource(R.string.menu_restart), p) { close(restart) }
                        Menu("menu-home", stringResource(R.string.menu_home), p) { close(home) }
                    }
                }
            }
        }
    }
}
