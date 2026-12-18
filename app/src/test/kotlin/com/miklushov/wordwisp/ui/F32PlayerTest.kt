package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.SharedPreferences
import android.content.res.AssetManager
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.MainActivity
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.readEngine
import java.io.FileNotFoundException
import java.io.InputStream
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowArscAssetManager14
import org.robolectric.shadows.ShadowSystem
import org.robolectric.util.ReflectionHelpers.ClassParameter.from

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-rUS-w450dp-h1100dp-port-notnight-mdpi")
class F32PlayerTest {
    @Test @Config(shadows = [EmptyRussianListing::class])
    fun emptyRussianListingDailyIsCyrillic() = chooseRussianWithEmptyListing("daily", "Daily")

    @Test @Config(shadows = [EmptyRussianListing::class])
    fun emptyRussianListingBloomIsCyrillic() = chooseRussianWithEmptyListing("mode:bloom", "Bloom")

    @Test fun staleActiveDailyIsCyrillic() = staleDaily(active = true)

    @Test fun staleStoredDailyIsCyrillic() = staleDaily(active = false)

    @Test fun stalePrefetchedEndlessEasyIsCyrillic() = russianApp(seed = { store ->
        runBlocking { store.endless({ assets.readEngine("en") }, Tier.EASY, 1) }
        store.advance(Tier.EASY, 0, "endless:EASY:0")
    }) {
        open(f101Route("tier:EASY"))
        assertCyrillicWheel("Endless Easy")
    }

    @Test fun staleBloomRunIsCyrillic() = russianApp(seed = { store ->
        val now = ShadowSystem.currentTimeMillis()
        val run = BloomRun.start(assets.readEngine("en"), seed = 42L, now = now)
        val stamp = Stamp(now, SystemClock.elapsedRealtime(), null)
        checkNotNull(runBlocking { store.saveBloom(BloomSave(run, stamp), record = false, confirmed = null) })
    }) {
        open("mode:bloom")
        assertCyrillicWheel("Saved Bloom")
    }

    @Test @Config(shadows = [UnreadableRussianLexicon::class])
    fun unreadableRussianLexiconShowsExceptionWithoutBoard() = app {
        check(assets.list("ru")?.contains("lexicon.bin") == true)
        assertThrows(FileNotFoundException::class.java) { assets.open("ru/lexicon.bin").close() }
        val unavailable = hasText("Головоломки недоступны", substring = true)
        val diagnostic = hasText(FileNotFoundException::class.java.simpleName, substring = true)
        motionTag("lang:ru").performClick()
        waitUntilAtLeastOneExists(unavailable or hasTestTag("home-screen") or hasTestTag("wheel"),
            timeoutMillis = 10_000, useUnmergedTree = true)
        motionTag("home-screen").assertDoesNotExist()
        motionTag("wheel").assertDoesNotExist()
        onNode(unavailable, useUnmergedTree = true).assertIsDisplayed()
        assertTrue("Russian unavailable screen omits FileNotFoundException",
            onAllNodes(diagnostic, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        onNode(diagnostic, useUnmergedTree = true).assertIsDisplayed()
    }

    private fun chooseRussianWithEmptyListing(tag: String, mode: String) {
        check(assets.list("ru").isNullOrEmpty())
        for (name in listOf("lexicon", "certified")) {
            check(assets.open("ru/$name.bin").use { it.read() } >= 0)
        }
        app {
            selectFirstLaunchLanguage("ru")
            open(tag)
            assertCyrillicWheel(mode)
        }
    }

    private fun staleDaily(active: Boolean) = russianApp(seed = { store ->
        val key = "daily:0"
        store.rememberLevel(key, assets.readEngine("en").daily(Tier.MEDIUM, 0), route = key.takeIf { active })
    }) {
        waitUntilAtLeastOneExists(hasTestTag("home-screen") or hasTestTag("wheel"),
            timeoutMillis = 10_000, useUnmergedTree = true)
        if (motionTagExists("home-screen")) open("daily")
        assertCyrillicWheel(if (active) "Active Daily" else "Stored Daily")
    }

    private val assets get() = RuntimeEnvironment.getApplication().assets

    private fun russianApp(seed: (ProgressStore) -> Unit, test: AndroidComposeUiTest<MainActivity>.() -> Unit) =
        app(seed = { prefs, bloomPrefs ->
            check(prefs.edit().putBoolean("yo", false).putString(LANGUAGE_KEY, "ru").commit())
            seed(ProgressStore(prefs, "ru", bloomPrefs))
        }, test = test)

    private fun app(
        seed: (SharedPreferences, SharedPreferences) -> Unit = { _, _ -> },
        test: AndroidComposeUiTest<MainActivity>.() -> Unit,
    ) {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences("wordwisp", Context.MODE_PRIVATE)
        val bloomPrefs = context.getSharedPreferences("wordwisp-bloom", Context.MODE_PRIVATE)
        check(prefs.edit().clear().putBoolean("yo", false).putBoolean("sound", false).putBoolean("haptics", false).commit())
        check(bloomPrefs.edit().clear().commit())
        val launch = LocalDate.of(2026, 11, 30).atTime(12, 0).atZone(ZoneId.systemDefault())
        SystemClock.setCurrentTimeMillis(launch.toInstant().toEpochMilli())
        seed(prefs, bloomPrefs)
        runAndroidComposeUiTest<MainActivity> { test() }
    }

    private fun ComposeUiTest.open(tag: String) {
        waitUntilAtLeastOneExists(hasTestTag(tag), timeoutMillis = 10_000, useUnmergedTree = true)
        waitForIdle()
        motionTag(tag).performScrollTo().performClick()
    }

    private fun ComposeUiTest.assertCyrillicWheel(mode: String) {
        waitUntilAtLeastOneExists(hasTestTag("wheel"), timeoutMillis = 10_000, useUnmergedTree = true)
        motionTag("wheel").assertIsDisplayed()
        val letters = onAllNodes(SemanticsMatcher("wheel letters") {
            it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("letter:") == true
        }, useUnmergedTree = true).fetchSemanticsNodes()
        val wheel = letters.joinToString("") { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("") { it.text }
        }
        assertTrue("Russian $mode shows wheel '$wheel'", Regex("[А-Яа-яЁё]+").matches(wheel))
    }

    @Implements(AssetManager::class)
    class EmptyRussianListing : ShadowArscAssetManager14() {
        @RealObject private lateinit var assets: AssetManager

        @Implementation
        fun list(path: String): Array<String>? = if (path == "ru") emptyArray() else
            Shadow.directlyOn(assets, AssetManager::class.java, "list", from(String::class.java, path))
    }

    @Implements(AssetManager::class)
    class UnreadableRussianLexicon : ShadowArscAssetManager14() {
        @RealObject private lateinit var assets: AssetManager

        @Implementation
        fun open(fileName: String, accessMode: Int): InputStream {
            if (fileName == "ru/lexicon.bin") throw FileNotFoundException(fileName)
            return Shadow.directlyOn(assets, AssetManager::class.java, "open",
                from(String::class.java, fileName), from(Int::class.javaPrimitiveType, accessMode))
        }
    }
}
