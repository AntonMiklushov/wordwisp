package com.miklushov.wordwisp.ui

import android.content.SharedPreferences
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.R
import com.miklushov.wordwisp.readEngine
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class F147BloomFailureOracleTest {
    @Test fun unwritableBloomHasPinnedHomeForTouch() = checkHome(staleSession = false) { performTouchInput { click() } }

    @Test fun invalidBloomSessionHasPinnedHomeForAccessibility() = checkHome(staleSession = true) { performClick() }

    private fun checkHome(staleSession: Boolean, activate: SemanticsNodeInteraction.() -> Unit) = f101Window { prefs ->
        val host = requireNotNull(activity)
        val engine = host.assets.readEngine("en")
        val unwritable = object : SharedPreferences by prefs {
            override fun edit(): SharedPreferences.Editor {
                val real = prefs.edit()
                return object : SharedPreferences.Editor by real {
                    override fun remove(key: String): SharedPreferences.Editor = apply { real.remove(key) }
                    override fun commit() = false
                }
            }
        }
        val store = if (staleSession) ProgressStore(prefs, session = -1L)
            else ProgressStore(prefs, bloomPrefs = unwritable)
        val wentHome = mutableStateOf(false)
        setContent {
            if (wentHome.value) Box(Modifier.fillMaxSize().testTag("returned-home"))
            else BloomScreen(engine, store, { 1_000_000L }, { 1_000_000L }, { 1 },
                home = { wentHome.value = true }, dismiss = { error("No completed run to dismiss") })
        }

        val message = host.getString(R.string.bloom_unavailable)
        waitUntilAtLeastOneExists(hasText(message), 10_000)
        onNodeWithText(message).assertIsDisplayed()
        val label = host.getString(R.string.home)
        val named = hasText(label) or hasContentDescription(label)
        val home = onNode(named and hasClickAction() and
            SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        home.assertExists("Bloom failure must offer a named, accessible Home button")
        home.assertIsDisplayed().assertIsEnabled()
        val root = onRoot().fetchSemanticsNode().boundsInRoot
        val button = home.fetchSemanticsNode().boundsInRoot
        assertTrue("Home must be pinned in the bottom quarter: button=$button page=$root",
            button.center.y >= root.top + root.height * .75f && button.bottom <= root.bottom)
        onNode(named and hasClickAction() and hasAnyAncestor(hasScrollAction())).assertDoesNotExist()
        home.activate()
        onNodeWithTag("returned-home").assertIsDisplayed()
    }
}
