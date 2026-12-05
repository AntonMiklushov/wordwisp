package com.miklushov.wordwisp.ui

import android.content.ContentResolver
import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import android.provider.Settings
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.launchDate
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSettings
import org.robolectric.util.ReflectionHelpers.ClassParameter

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
class F8PlayerTest {
    @Test fun talkBackLabelKeepsTheRevealedLetter() = withApp { session ->
        // Dailies have no hints, so the revealed cell comes from an Endless board.
        open(f101Route("tier:EASY"), "game")
        f101RevealHint()
        val cell = onAllNodes(SemanticsMatcher("revealed crossword cell") {
            it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("cell:") == true &&
                it.config.getOrNull(SemanticsProperties.StateDescription) == "Revealed"
        }, useUnmergedTree = true).fetchSemanticsNodes().first()
        val letter = cell.config[SemanticsProperties.Text].single().text
        val spoken = runOnIdle {
            val node = checkNotNull(session.view.accessibilityNodeProvider.createAccessibilityNodeInfo(cell.id))
            node.contentDescription?.toString()?.takeIf { it.isNotBlank() } ?: node.text.toString()
        }
        assertTrue("TalkBack label '$spoken' omits revealed letter '$letter'", Regex("\\b$letter\\b").containsMatchIn(spoken))
    }

    @Test
    @Config(shadows = [BloomSecureSettingsShadow::class])
    fun bloomDoesNotReadAndroidIdOnTheUiThread() = withApp {
        BloomSecureSettingsShadow.readOnMain = false
        open("mode:bloom", "hp")
        assertFalse("Bloom queried ANDROID_ID on the Android main thread", BloomSecureSettingsShadow.readOnMain)
    }

    @Test fun leavingBloomResultCannotLeaveAnOrphanedResumeRoute() = withApp { session ->
        open("mode:bloom", "hp")
        runOnIdle { session.now.longValue += 3_600_000 }
        await("bloom-result")
        val saved = session.prefs.value
        assertTrue(saved.contains("bloom-run"))
        val restored = requireNotNull(activity).getSharedPreferences("F8-after-kill", Context.MODE_PRIVATE)
        assertTrue(restored.edit().clear().currentTestInstall().putString(LANGUAGE_KEY, "en").commit())
        val checkpoint = SharedPreferences.OnSharedPreferenceChangeListener { prefs, changed ->
            if (changed == "bloom-run" && !prefs.contains(changed)) {
                // The first disk write can land before the process reaches the next edit.
                restored.edit().putString("active-board", prefs.getString("active-board", null)).apply()
            }
        }
        saved.registerOnSharedPreferenceChangeListener(checkpoint)
        open("home", "home-screen")
        saved.unregisterOnSharedPreferenceChangeListener(checkpoint)
        runOnIdle { session.prefs.value = restored }
        waitUntil(timeoutMillis = 5_000) { exists("home-screen") || exists("hp") }
        assertTrue("A cold launch after dismissing the result started a new Bloom run", exists("home-screen"))
    }

    private class Session(prefs: SharedPreferences) {
        val prefs = mutableStateOf(prefs)
        val now = mutableLongStateOf(1_800_000_000_000L)
        lateinit var view: View
    }

    private fun withApp(test: AndroidComposeUiTest<ComponentActivity>.(Session) -> Unit) =
        runAndroidComposeUiTest<ComponentActivity> {
            val host = requireNotNull(activity)
            val prefs = host.getSharedPreferences("F8", Context.MODE_PRIVATE)
            check(prefs.edit().clear().putString(LANGUAGE_KEY, "en").putBoolean("sound", false).putBoolean("haptics", false).commit())
            fun read(name: String) = host.assets.open("$name.bin").use { it.readBytes() }
            val engine = Engine(read("lexicon"), read("certified"), read("dailies"))
            val session = Session(prefs)
            setContent {
                val view = LocalView.current
                SideEffect { session.view = view }
                val currentPrefs = session.prefs.value
                key(currentPrefs) {
                    val clock = { session.now.longValue }
                    App(engine, currentPrefs, { launchDate }, clock, clock, bootCount = { 7 })
                }
            }
            test(session)
        }

    private fun ComposeUiTest.tag(name: String) = onNodeWithTag(name, useUnmergedTree = true)
    private fun ComposeUiTest.exists(name: String) = onAllNodesWithTag(name, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.await(name: String) = waitUntil(timeoutMillis = 5_000) { exists(name) }
    private fun ComposeUiTest.open(from: String, to: String) { tag(from).performClick(); await(to) }
}

@Implements(Settings.Secure::class)
class BloomSecureSettingsShadow : ShadowSettings.ShadowSecure() {
    companion object {
        @Volatile var readOnMain = false

        @JvmStatic
        @Implementation(methodName = "getString")
        protected fun readSetting(resolver: ContentResolver, name: String): String? {
            if (name == Settings.Secure.ANDROID_ID) {
                if (Looper.myLooper() == Looper.getMainLooper()) readOnMain = true
                return "123456789abcdef0"
            }
            return Shadow.directlyOn(Settings.Secure::class.java, "getString",
                ClassParameter.from(ContentResolver::class.java, resolver), ClassParameter.from(String::class.java, name))
        }
    }
}
