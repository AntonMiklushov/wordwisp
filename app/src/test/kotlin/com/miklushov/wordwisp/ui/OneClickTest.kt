package com.miklushov.wordwisp.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalSoundEffect
import androidx.compose.ui.platform.SoundEffect
import androidx.compose.ui.test.*
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// Owner, 2026-12-23: the buttons of the earlier days sometimes clicked twice. Compose's clickable asks the phone for
// its own touch sound, which played beside the game's click when touch sounds are on.
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class OneClickTest {
    @Test fun aButtonClicksOnce() = f101Window(F101Window(390, 844, 1f, "en")) { prefs ->
        var phone = 0
        val touchSound = object : SoundEffect {
            override fun playClickSound() { phone++ }
        }
        val engine = requireNotNull(activity).assets.readEngine("en")
        setContent { CompositionLocalProvider(LocalSoundEffect provides touchSound) { App(engine, prefs, { launchDate.plusDays(6) }) } }
        val doubled = mutableListOf<String>()
        for (tag in (0..5).map { "day:$it" } + listOf("day:0", "day:6", "archive", "home", "settings", "setting:haptics", "home")) {
            waitUntilAtLeastOneExists(hasTestTag(tag), 10_000)
            waitForIdle()
            val asked = feedbackRequests
            phone = 0
            motionTag(tag).performClick()
            waitForIdle()
            assertEquals("The game's clicks on $tag", 1, feedbackRequests - asked)
            if (phone != 0) doubled += tag
        }
        assertEquals("Buttons that also play the phone's touch sound", emptyList<String>(), doubled)
    }
}
