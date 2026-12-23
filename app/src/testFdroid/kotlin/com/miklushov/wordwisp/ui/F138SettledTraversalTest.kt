package com.miklushov.wordwisp.ui

import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import com.miklushov.wordwisp.ProgressStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class F138SettledTraversalTest {
    @Test fun settledSettingsKeepsKeyboardAndAndroidAccessibilityOrder() = f101Window { prefs ->
        val accessibility = requireNotNull(requireNotNull(activity).getSystemService(AccessibilityManager::class.java))
        shadowOf(accessibility).apply {
            setEnabledAccessibilityServiceList(listOf(AccessibilityServiceInfo()))
            setEnabled(true)
            setTouchExplorationEnabled(true)
        }
        val grouped = mutableStateOf(false)
        val settings = ProgressStore(prefs).settings()
        lateinit var focus: FocusManager
        lateinit var inputMode: InputModeManager
        setContent {
            focus = LocalFocusManager.current
            inputMode = LocalInputModeManager.current
            val page: @Composable () -> Unit = {
                SettingsScreen(settings, "en", rememberPalette(), {}, {}, {}, {})
            }
            if (grouped.value) Arriving(Unit) { page() } else page()
        }

        val tags = listOf("tapMode", "sound", "haptics", "theme", "language", "chaos", "lockPortrait", "howto")
            .map { "setting:$it" } + listOf("about", "licences", "home")
        // TalkBack also stops at the volume knob, right after its tile.
        val stops = tags.flatMap { if (it == "setting:sound") listOf(it, "setting:volume") else listOf(it) }
        fun keyboardOrder(): List<String?> {
            val first = onNodeWithTag(tags.first()).fetchSemanticsNode()
            val view = (first.root as ViewRootForTest).view
            runOnIdle {
                check(inputMode.requestInputMode(InputMode.Keyboard)) { "Could not enter keyboard mode" }
                focus.clearFocus(force = true)
                val provider = requireNotNull(view.accessibilityNodeProvider)
                assertTrue("Could not focus the first setting in ${inputMode.inputMode}",
                    provider.performAction(first.id, AccessibilityNodeInfo.ACTION_FOCUS, null))
            }
            return tags.indices.map { step ->
                if (step > 0) runOnIdle {
                    assertTrue("Tab step $step rejected in ${inputMode.inputMode}", focus.moveFocus(FocusDirection.Next))
                }
                onAllNodes(isFocused(), useUnmergedTree = true).fetchSemanticsNodes().single()
                    .config.getOrNull(SemanticsProperties.TestTag)
            }
        }
        fun accessibilitySuccessors(): List<String?> {
            val nodes = stops.associateWith { onNodeWithTag(it).fetchSemanticsNode() }
            val tagsById = nodes.entries.associate { (tag, node) -> node.id to tag }
            val view = (nodes.values.first().root as ViewRootForTest).view
            return runOnIdle {
                val provider = requireNotNull(view.accessibilityNodeProvider)
                nodes.values.map { node ->
                    val info = requireNotNull(provider.createAccessibilityNodeInfo(node.id))
                    assertTrue(info.isVisibleToUser && info.isScreenReaderFocusable)
                    tagsById[info.extras.getInt(
                        "android.view.accessibility.extra.EXTRA_DATA_TEST_TRAVERSALBEFORE_VAL", -1)]
                }
            }
        }

        val beforeKeyboard = keyboardOrder()
        val beforeAccessibility = accessibilitySuccessors()
        assertEquals(tags, beforeKeyboard)
        assertEquals(stops.drop(1) + listOf(null), beforeAccessibility)
        runOnIdle { grouped.value = true }
        waitForIdle()
        assertEquals("Tab order changes inside the settled focus group", beforeKeyboard, keyboardOrder())
        assertEquals("Android accessibility successor order changes inside the settled focus group",
            beforeAccessibility, accessibilitySuccessors())
        println("Settings Tab order: $beforeKeyboard. Android successor order: $beforeAccessibility")
    }
}
