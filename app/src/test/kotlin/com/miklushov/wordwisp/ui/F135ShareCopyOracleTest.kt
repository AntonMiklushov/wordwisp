package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.engine.Cell
import com.miklushov.wordwisp.engine.CustomResult
import com.miklushov.wordwisp.engine.ShareCode
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w390dp-h844dp-port-notnight-mdpi")
class F135ShareCopyOracleTest {
    @Test fun englishEditorCodeShareMatchesSH5() = checkCopy("en", editor = true)
    @Test fun russianEditorCodeShareMatchesSH5() = checkCopy("ru", editor = true)
    @Test fun englishResultSharesMatchSH5() = checkCopy("en", editor = false)
    @Test fun russianCustomZeroBonuses() = checkCopy("ru", false, 0, "+0 бонусов")
    @Test fun russianCustomOneBonus() = checkCopy("ru", false, 1, "+1 бонус")
    @Test fun russianCustomTwoBonuses() = checkCopy("ru", false, 2, "+2 бонуса")
    @Test fun russianCustomFiveBonuses() = checkCopy("ru", false, 5, "+5 бонусов")
    @Test fun russianCustomTwentyOneBonuses() = checkCopy("ru", false, 21, "+21 бонус")
    @Test fun russianDailyShareCopyIsUnchanged() = checkCopy("ru", false, bonusCount = 2, daily = true)

    private fun checkCopy(
        language: String, editor: Boolean, bonusCount: Int = 0, expectedBonus: String = "+0 bonus",
        daily: Boolean = false,
    ) =
        runAndroidComposeUiTest<ComponentActivity> {
            val host = requireNotNull(activity)
            val prefs = host.getSharedPreferences("f135", Context.MODE_PRIVATE)
            check(prefs.edit().clear().currentTestInstall().putString(LANGUAGE_KEY, language)
                .putBoolean("sound", false).commit())
            val engine = host.assets.readEngine(language)
            val shape = (0..3).flatMap { listOf(Cell(0, it), Cell(it, 0)) }.toSet()
            val code = ShareCode.encode(shape, 0, language)
            val level = (engine.custom(shape, 0) as CustomResult.Filled).level
            val store = ProgressStore(prefs, language)
            val day = 0.takeIf { daily }
            val route = when {
                editor -> "custom"
                daily -> "daily:0"
                else -> "custom:$code"
            }
            if (editor) {
                store.saveEditorShape(shape)
                store.saveEditorFill(level to code)
            } else {
                store.rememberLevel(route, level)
                val bonus = "кот дом лес лис сад мир кит мак рак сон нос рот пол зал рис чай сыр лёд сок мёд дуб"
                    .split(' ').filter(engine::accepts).take(bonusCount)
                assertEquals("Accepted bonus words in the saved result fixture", bonusCount, bonus.size)
                store.finish(route, day, launchDate, GameProgress(shape, bonus = bonus), 10_000)
            }
            store.openBoard(route)
            setContent { App(engine, prefs, { launchDate }) }
            waitUntilAtLeastOneExists(hasTestTag(if (editor) "custom-screen" else "result"),
                timeoutMillis = 10_000, useUnmergedTree = true)

            fun share(tag: String): String {
                onNodeWithTag(tag, useUnmergedTree = true).assertIsDisplayed().performClick()
                val chooser = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
                assertEquals(Intent.ACTION_CHOOSER, chooser.action)
                @Suppress("DEPRECATION")
                val send = requireNotNull(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
                assertEquals(Intent.ACTION_SEND, send.action)
                assertEquals("text/plain", send.type)
                return requireNotNull(send.getStringExtra(Intent.EXTRA_TEXT))
            }

            val n = level.words.size
            val score = "${"🟩".repeat(n)}  $n/$n"
            if (daily) {
                assertEquals("""
                    Wordwisp Дейлик №1 · пн · Лёгкий
                    $score
                    +2 бонусных слова · серия: 1 день
                """.trimIndent(), share("share"))
                return@runAndroidComposeUiTest
            }

            val url = "https://github.com/AntonMiklushov/wordwisp"
            val codeCopy = if (language == "ru") """
                Код сетки Wordwisp: $code
                В Wordwisp откройте «Своя сетка» → «Открыть» и вставьте это сообщение.
                Wordwisp — бесплатная офлайн-игра в слова: $url
            """.trimIndent() else """
                Wordwisp grid code: $code
                In Wordwisp, open Custom grid → Import and paste this message.
                Wordwisp is a free offline word game: $url
            """.trimIndent()
            assertEquals(codeCopy, share("share-code"))
            if (!editor) {
                val resultCopy = if (language == "ru") """
                    Wordwisp · своя сетка решена
                    $score
                    $expectedBonus · 0 подсказок
                    Сыграйте тоже: «Своя сетка» → «Открыть», код $code
                    $url
                """.trimIndent() else """
                    Wordwisp · custom grid solved
                    $score
                    $expectedBonus · 0 hints
                    Play it too: Custom grid → Import, code $code
                    $url
                """.trimIndent()
                assertEquals(resultCopy, share("share"))
            }
        }
}
