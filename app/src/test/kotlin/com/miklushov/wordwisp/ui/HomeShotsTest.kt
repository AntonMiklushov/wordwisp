package com.miklushov.wordwisp.ui

import com.miklushov.wordwisp.engine.Tier
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.core.view.WindowCompat
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.launchDate
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class, ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeShotsTest {
    @Test fun phoneLight() = capture(390, 844, "light")
    @Test fun phoneDark() = capture(390, 844, "dark")
    @Test fun wideLight() = capture(1180, 820, "light")

    private fun capture(width: Int, height: Int, theme: String) {
        val orientation = if (width > height) "land" else "port"
        val night = if (theme == "dark") "night" else "notnight"
        RuntimeEnvironment.setQualifiers("en-rUS-w${width}dp-h${height}dp-$orientation-$night-mdpi")
        runAndroidComposeUiTest<ComponentActivity> {
            val host = requireNotNull(activity)
            runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
            fun asset(name: String) = host.assets.open("$name.bin").use { it.readBytes() }
            val engine = Engine(asset("lexicon"), asset("certified"))
            val prefs = host.getSharedPreferences("home-shot", Context.MODE_PRIVATE)
            val store = ProgressStore(prefs)
            store.saveSettings(GameSettings(theme = theme, sound = false, haptics = false))
            store.markPlayed(0)
            store.finish("daily:0", 0, launchDate, GameProgress(emptySet()), 31_000)
            val date = launchDate.plusDays(2)
            val daily = engine.daily(Tier.MEDIUM, 2)
            val progress = GameProgress((daily.reveal + daily.words.first().cells()).toSet(), inputDate = date)
            store.saveProgress("daily:2", progress, "daily:2", 9_000)
            store.closeBoard()
            setContent { App(engine, prefs, today = { date }) }
            waitUntilAtLeastOneExists(hasText("Continue"), timeoutMillis = 5_000, useUnmergedTree = true)
            val directory = File("build/outputs/roborazzi").absoluteFile
            directory.mkdirs()
            val shot = File(directory, "home-${width}x$height-$theme.png")
            onRoot().captureRoboImage(shot, RoborazziOptions(taskType = RoborazziTaskType.Record))
        }
    }
}
