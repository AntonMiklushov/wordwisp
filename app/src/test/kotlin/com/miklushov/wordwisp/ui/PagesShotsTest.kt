package com.miklushov.wordwisp.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PagesShotsTest {
    private data class Window(val width: Int, val height: Int, val scale: Float)

    @Test fun pageStates() {
        val path = System.getProperty("wordwisp.pagesShotsDir")
        assumeNotNull(path)
        val directory = File(requireNotNull(path))
        check(directory.isDirectory || directory.mkdirs()) { "Cannot create $directory" }
        val languages = listOf("en", "ru")
        val engines = languages.associateWith(RuntimeEnvironment.getApplication().assets::readEngine)
        val qualifiers = RuntimeEnvironment.getQualifiers()
        val fontScale = RuntimeEnvironment.getFontScale()
        val date = launchDate.plusDays(6)
        try {
            for (window in listOf(Window(411, 844, 1f), Window(360, 720, 1.3f))) {
                for (theme in listOf("light", "dark")) {
                    val night = if (theme == "dark") "night" else "notnight"
                    RuntimeEnvironment.setQualifiers("en-rUS-w${window.width}dp-h${window.height}dp-port-$night-mdpi")
                    RuntimeEnvironment.setFontScale(window.scale)
                    for (page in listOf("settings", "archive")) runAndroidComposeUiTest<ComponentActivity> {
                        val host = requireNotNull(activity)
                        runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
                        val prefs = languages.associateWith { language ->
                            host.getSharedPreferences("page-shots-$page-$language", Context.MODE_PRIVATE).also {
                                check(it.edit().clear().putString(LANGUAGE_KEY, language).commit())
                                val store = ProgressStore(it, language)
                                store.saveSettings(GameSettings(tapMode = false, sound = true, haptics = true, theme = theme))
                                if (page == "archive") {
                                    for (day in listOf(5, 4, 2, 0)) store.markPlayed(day)
                                    for (day in listOf(5, 0)) {
                                        store.finish("daily:$day", null, date, GameProgress(emptySet()), 60_000L)
                                    }
                                }
                                store.openBoard(page)
                            }
                        }
                        val selected = mutableStateOf(languages.first())
                        setContent {
                            key(selected.value) {
                                App(prefs.getValue(selected.value), today = { date }) {
                                    Result.success(engines.getValue(it))
                                }
                            }
                        }
                        runOnIdle {
                            assertEquals(window.scale, host.resources.configuration.fontScale, .001f)
                        }
                        for (language in languages) {
                            runOnIdle { selected.value = language }
                            onNodeWithTag("$page-screen").assertIsDisplayed()
                            if (page == "settings") {
                                onNodeWithTag("setting:sound").assertIsOn()
                                onNodeWithTag("setting:haptics").assertIsOn()
                            }
                            val image = onRoot().captureToImage().asAndroidBitmap()
                            assertEquals(window.width, image.width)
                            assertEquals(window.height, image.height)
                            val state = if (page == "settings") "on" else "mixed"
                            val name = "$page-$state-$language-$theme-${window.width}dp-${window.scale}x.png"
                            val shot = File(directory, name)
                            shot.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                            println("PNG ${shot.absolutePath}")
                        }
                    }
                }
            }
        } finally {
            RuntimeEnvironment.setQualifiers(qualifiers)
            RuntimeEnvironment.setFontScale(fontScale)
        }
    }
}
