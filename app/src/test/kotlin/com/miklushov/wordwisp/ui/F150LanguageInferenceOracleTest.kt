package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.MainActivity
import com.miklushov.wordwisp.PROGRESS_PREFS
import com.miklushov.wordwisp.bloomPreferences
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class F150LanguageInferenceOracleTest {
    @Test fun bareBloomProgressWinsOverRussianMainProgress() = start("en", mainKey = "ru:index:HARD", bloomKey = "bloom-top")
    @Test fun russianBloomProgressWithoutMainProgressInfersRussian() = start("ru", bloomKey = "ru:bloom-top")
    @Test fun explicitRussianWinsOverBareEnglishProgress() = start("ru", bloomKey = "bloom-top", stored = "ru")
    @Test fun emptyStoreShowsLanguagePicker() = start(null)

    private fun start(expected: String?, mainKey: String? = null, bloomKey: String? = null, stored: String? = null) {
        val app = RuntimeEnvironment.getApplication()
        val main = app.getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)
        val bloom = app.bloomPreferences(main)
        fun SharedPreferences.Editor.seed(key: String?) = apply {
            if (key != null) {
                if (key.endsWith("bloom-top")) putString(key, "[]") else putInt(key, 1)
            }
        }
        check(main.edit().clear().putBoolean("yo", false).seed(mainKey).putString(LANGUAGE_KEY, stored).commit())
        check(bloom.edit().clear().seed(bloomKey).commit())
        runAndroidComposeUiTest<MainActivity> {
            waitUntilAtLeastOneExists(hasTestTag(if (expected == null) "lang:ru" else "home-screen"), 10_000,
                useUnmergedTree = true)
            if (expected == null) motionTag("lang:en").assertExists() else motionTag("lang:ru").assertDoesNotExist()
            assertEquals("Language stored after the first startup", expected,
                main.getString(LANGUAGE_KEY, null))
        }
    }
}
