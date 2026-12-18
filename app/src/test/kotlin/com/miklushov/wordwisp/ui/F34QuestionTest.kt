@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
package com.miklushov.wordwisp.ui

import android.content.SharedPreferences
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class F34QuestionTest {
    private val title = "Буква Ё"

    @Test fun pickerFadesToTutorial() = ask("picker", "tutorial-screen")
    @Test fun rotationKeepsQuestionAndTutorial() = ask("rotate", "tutorial-screen")
    @Test fun deathAfterPickerFadesToHome() = ask("death", "home-screen")
    @Test fun languageAloneFadesToHome() = ask("cold", "home-screen", false)
    @Test fun inferredBloomLanguageAsks() = ask("inferred", "home-screen")
    @Test fun coldProgressStillAsks() = ask("progress", "home-screen")
    @Test fun settingsSwitchFadesBack() = ask("settings", "settings-screen")
    @Test fun restoredBoardWaitsThenFadesIn() = ask("board", "game")
    @Test fun liveBloomWaitsAndChargesElapsed() = ask("bloom", "game")

    @Test fun englishAndAnsweredRussianSkipQuestion() = f101Window { prefs ->
        prefs.edit().putBoolean("yo", false).apply()
        setContent { Session(prefs) }
        repeat(2) {
            motionTag("home-screen").assertExists()
            f101Tap("settings")
            f101Tap("setting:language")
            onNodeWithText(title, useUnmergedTree = true).assertDoesNotExist()
            motionTag("settings-screen").assertExists()
            f101Tap("home")
        }
        assertFalse(prefs.getBoolean("yo", true))
    }

    private fun ask(start: String, target: String, on: Boolean = true) = f101Window { prefs ->
        val picker = start in listOf("picker", "death", "rotate")
        prefs.edit().apply {
            if (picker || start == "inferred") remove(LANGUAGE_KEY)
            else if (start != "settings") putString(LANGUAGE_KEY, "ru")
        }.apply()
        val store = ProgressStore(prefs, "ru")
        val time = mutableLongStateOf(1)
        when (start) {
            "inferred" -> {
                val other = requireNotNull(activity).getSharedPreferences("bloom34", 0)
                other.edit().clear().putString("ru:bloom-top", "[]").apply()
                ProgressStore.closeSession(prefs, other, prefs.gameLanguage(other)) { Stamp(1, 1, 1) }
            }
            "cold" -> prefs.cold()
            "board", "progress" -> {
                store.rememberLevel(first, ru.endless(Tier.MEDIUM, 0, 1L), first)
                if (start == "progress") prefs.cold()
            }
            "bloom" -> {
                runBlocking { store.saveBloom(BloomSave(BloomRun.start(ru, 12, 1), Stamp(1, 1, 1)), false, null) }
                store.openBoard("bloom")
            }
        }
        val mounted = Mounted()
        val restoration = StateRestorationTester(this)
        var generation by mutableIntStateOf(0)
        restoration.setContent { mounted.watch(); key(generation) { Session(prefs) { time.longValue } } }
        if (picker) f101Tap("lang:ru")
        if (start == "settings") {
            waitUntil("Home saved Daily", 5000) { prefs.contains("level:daily:0:MEDIUM") }
            f101Tap("settings")
            f101Tap("setting:language")
        }
        fun question() {
            onNodeWithText(title, useUnmergedTree = true).assertExists()
            onNodeWithText("Играть с Ё как отдельной буквой? Тогда «ёлка» пишется только через Ё. Ежедневные головоломки всегда без Ё. Можно поменять в настройках.", useUnmergedTree = true).assertExists()
            motionTag(target).assertDoesNotExist()
            assertFalse(prefs.contains("yo"))
        }
        question()
        val before = prefs.all
        runOnUiThread { requireNotNull(activity).onBackPressedDispatcher.onBackPressed() }
        if (start == "rotate") restoration.emulateSaveAndRestore()
        if (start == "death") runOnIdle { prefs.cold(); generation++ }
        runOnIdle { time.longValue = 2001 }
        question()
        if (start != "death") assertEquals(before, prefs.all)
        mainClock.autoAdvance = false
        onNodeWithText(if (on) "С буквой Ё" else "Без Ё").performClick()
        mainClock.advanceTimeBy(64)
        motionTag("page-snapshot").assertExists()
        if (start != "bloom") motionTag(target).assertExists()
        mainClock.autoAdvance = true
        motionTag("page-snapshot").assertDoesNotExist()
        assertEquals(on, prefs.all["yo"])
        if (start == "board") assertFalse(mounted.engine().yo)
        if (start == "bloom") {
            await34("game")
            val saved = mounted.save()
            assertEquals(2001L, saved.run.at)
            assertFalse(saved.run.yo)
            assertEquals(12L, saved.run.seed)
        }
    }
}
