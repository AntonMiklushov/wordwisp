package com.miklushov.wordwisp.ui

import android.content.SharedPreferences
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import com.miklushov.wordwisp.R
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class F139StatsReadOracleTest {
    @Test fun failedBloomScoresReadShowsErrorAndPinnedHome() = f101Window { prefs ->
        val unreadable = object : SharedPreferences by prefs {
            override fun getString(key: String?, defValue: String?): String? {
                if (key == "bloom-top") error("Injected failure reading Bloom scores")
                return prefs.getString(key, defValue)
            }
        }
        f101App(unreadable)
        f101Tap("stats")
        waitUntil("The Stats page has arrived", 5_000) { motionTagExists("stats-screen") }
        waitForIdle()
        motionTag("home").assertIsDisplayed()
        onNodeWithText(requireNotNull(activity).getString(R.string.stats_unavailable)).assertIsDisplayed()
    }
}
