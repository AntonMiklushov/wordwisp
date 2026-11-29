package com.miklushov.wordwisp

import android.media.AudioManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
import com.miklushov.wordwisp.ui.GameScreen
import com.miklushov.wordwisp.ui.rememberPalette

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        volumeControlStream = AudioManager.STREAM_MUSIC
        setContent {
            val dark = isSystemInDarkTheme()
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            Box(Modifier.fillMaxSize().background(rememberPalette(demo.tier.ordinal).bg).safeDrawingPadding()) {
                GameScreen(demo, ::classifyDemo, onSolved = {})
            }
        }
    }
}

private val demo = Level(Tier.MEDIUM, "STONE", "STONE", listOf(
    Placed("STONE", 0, 0, 0),
    Placed("NOTES", 0, 3, 1),
    Placed("SENT", 0, 0, 1),
    Placed("TONE", 3, 0, 0),
    Placed("SET", 4, 3, 0),
    Placed("TON", 4, 5, 1),
), emptyList(), emptyList(), 0.0, 0, 0)

private fun classifyDemo(word: String, found: Set<String>): Trace {
    val index = demo.words.indexOfFirst { it.word == word }
    return when {
        word in found -> Trace.Found
        index >= 0 -> Trace.Grid(index)
        word in demoBonus -> Trace.Bonus
        else -> Trace.None
    }
}

private val demoBonus = setOf("NOTE", "ONSET", "TONES", "STENO", "NEST", "NETS", "TENS", "ONES", "NOSE",
    "EONS", "TOES", "TONS", "ONE", "NET", "TEN", "TOE", "SON", "NOT", "EON", "ONS", "NOES", "SETON")
