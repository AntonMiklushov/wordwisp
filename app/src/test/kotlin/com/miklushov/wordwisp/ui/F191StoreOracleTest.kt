package com.miklushov.wordwisp.ui

import android.content.Context.MODE_PRIVATE
import android.content.Intent
import android.content.SharedPreferences
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.test.core.app.ActivityScenario
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

internal const val F191_FDROID_RELEASES = "https://github.com/AntonMiklushov/wordwisp/releases"
internal const val F191_PLAY_LISTING = "https://play.google.com/store/apps/details?id=com.miklushov.wordwisp"

// Historical copy tests also run on the pre-flavor base to protect the rest of the share text.
internal fun expectedCustomShareUrl(): String = when (f191Flavor()) {
    "fdroid" -> F191_FDROID_RELEASES
    "play" -> F191_PLAY_LISTING
    else -> "https://github.com/AntonMiklushov/wordwisp"
}

internal fun f191Flavor(): String? = try {
    Class.forName("com.miklushov.wordwisp.BuildConfig").getField("FLAVOR").get(null) as String
} catch (_: ClassNotFoundException) {
    null
} catch (_: NoSuchFieldException) {
    null
}

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w412dp-h900dp-port-notnight-mdpi")
internal class F191StoreOracleTest : F191StoreFixture() {
    @Test fun variantIsDeclared() {
        assertTrue("Expected BuildConfig.FLAVOR to be fdroid or play, got ${f191Flavor()}",
            f191Flavor() in setOf("fdroid", "play"))
    }

    @Test fun aboutStillShowsSourceUrl() = session(seed = { _, store -> store.openBoard("about") }) { _, _ ->
        await("about-screen")
        fun verify(url: String) = onNodeWithText(url, useUnmergedTree = true).assertIsDisplayed()
        assertEquals(source, SOURCE_URL)
        verify(source)
        mutation { verify(F191_PLAY_LISTING) }
    }

    @Test fun dailyShareHasNoUrl() = share("daily:0")
    @Test fun bloomShareHasNoUrl() = share("bloom")
}

@OptIn(ExperimentalTestApi::class)
internal abstract class F191StoreFixture {
    protected val app get() = RuntimeEnvironment.getApplication()
    protected val engine by lazy { app.assets.readEngine("en") }
    protected val shape = (0..4).flatMap { listOf(Cell(2, it), Cell(it, 2)) }.toSet()
    protected val tier = Tier.MEDIUM
    protected val index = 607
    protected val salt = 777L
    protected val endless = "endless:MEDIUM:$index"
    protected val stamp = Stamp(1_796_241_600_000L, 100L, 1)
    protected val source = "https://github.com/AntonMiklushov/wordwisp"
    protected val notes = mapOf("en" to "Not available in the Google Play version",
        "ru" to "Недоступно в версии из Google Play")
    protected val tile = "setting:chaos"

    protected fun share(screen: String, url: String? = null) = session(seed = { _, store ->
        val code = ShareCode.encode(shape, 1, "en")
        val level = (engine.custom(shape, 1) as CustomResult.Filled).level
        val route = when (screen) {
            "daily:0" -> screen.also { seedDaily(store) }
            "custom" -> screen.also {
                store.saveEditorShape(shape)
                store.saveEditorFill(level to code)
            }
            "custom-result" -> "custom:$code".also {
                store.rememberLevel(it, level)
                store.finish(it, null, launchDate, GameProgress(shape), 10_000)
            }
            else -> screen.also { seedBloom(store, live = false) }
        }
        store.openBoard(route)
    }) { _, _ ->
        await(when (screen) { "custom" -> "custom-screen"; "bloom" -> "bloom-result"; else -> "result" })
        f101Tap(if (screen == "custom") "share-code" else "share")
        val chooser = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        @Suppress("DEPRECATION")
        val send = requireNotNull(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
        assertEquals(Intent.ACTION_SEND, send.action)
        val text = requireNotNull(send.getStringExtra(Intent.EXTRA_TEXT))
        fun verify(message: String) {
            val urls = Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE).findAll(message).map { it.value }.toSet()
            assertEquals("$screen share URLs", setOfNotNull(url), urls)
        }
        verify(text)
        if (url == null) mutation { verify("$text\n$F191_PLAY_LISTING") }
    }

    protected fun preferences(language: String = "en", chaos: Boolean = true): SharedPreferences =
        app.getSharedPreferences(PROGRESS_PREFS, MODE_PRIVATE).also {
            check(app.bloomPreferences(it).edit().clear().commit())
            check(it.edit().clear().currentTestInstall().putString("game-language", language)
                .putLong("endless-salt", salt).putInt("index:MEDIUM", index).putBoolean("chaos", chaos)
                .putBoolean("tutorial-done", true).putBoolean("sound", false).putBoolean("haptics", false)
                .apply { if (language == "ru") putBoolean("yo", false) }.commit())
        }

    protected fun launch(
        language: String = "en", chaos: Boolean = false,
        seed: (SharedPreferences, ProgressStore) -> Unit = { _, _ -> },
        verify: ComposeUiTest.(SharedPreferences, ProgressStore) -> Unit,
    ) = runEmptyComposeUiTest {
        val prefs = preferences(language, chaos)
        val store = ProgressStore(prefs, language, app.bloomPreferences(prefs))
        seed(prefs, store)
        ActivityScenario.launch(MainActivity::class.java).use {
            await("home-screen")
            verify(prefs, store)
        }
    }

    protected fun session(
        seed: (SharedPreferences, ProgressStore) -> Unit,
        verify: ComposeUiTest.(SharedPreferences, ProgressStore) -> Unit,
    ) = runAndroidComposeUiTest<ComponentActivity> {
        val prefs = preferences(chaos = false)
        val store = ProgressStore(prefs, "en", app.bloomPreferences(prefs))
        seed(prefs, store)
        setContent { App(engine, prefs, { launchDate }, { stamp.wall }, { stamp.mono }, { stamp.boot }) }
        verify(prefs, store)
    }

    protected fun ComposeUiTest.await(tag: String) = waitUntil("visible $tag", 20_000) { motionTagExists(tag) }

    protected fun assertNormalEndless(store: ProgressStore) {
        val expected = engine.endless(tier, index, salt)
        val actual = requireNotNull(store.level(endless))
        assertEquals("Play Endless $index must use the normal board (root / words)",
            expected.root to expected.words.map { it.word }, actual.root to actual.words.map { it.word })
        assertEquals(expected, actual)
    }

    protected fun seedDaily(store: ProgressStore) {
        val daily = engine.daily(Tier.EASY, 0)
        store.rememberLevel("daily:0", daily)
        store.markPlayed(0, Tier.EASY)
        store.finish("daily:0", 0, launchDate, GameProgress(daily.words.flatMap { it.cells() }.toSet()), 10_000)
    }

    protected fun seedBloom(store: ProgressStore, live: Boolean) = runBlocking {
        val run = BloomRun.start(engine, if (live) 104L else 103L, stamp.wall, tier).let {
            if (live) it.copy(score = 315) else it.copy(score = 125, hp = 0.0, ended = stamp.wall)
        }
        checkNotNull(store.saveBloom(BloomSave(run, stamp), !live, null))
        Unit
    }

    protected fun mutation(verify: () -> Unit) {
        val error = assertThrows(AssertionError::class.java) { verify() }
        println("F191 guard mutation rejected: ${error.message}")
    }
}
