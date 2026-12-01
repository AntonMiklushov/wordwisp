package com.miklushov.wordwisp.ui

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.waitUntilAtLeastOneExists

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.selectFirstLaunchLanguage(language: String) {
    val picker = "lang:$language"
    waitUntilAtLeastOneExists(hasTestTag(picker), timeoutMillis = 10_000, useUnmergedTree = true)
    onNodeWithTag(picker, useUnmergedTree = true).performClick()
    waitUntilAtLeastOneExists(hasTestTag("tutorial-close"), timeoutMillis = 10_000, useUnmergedTree = true)
    onNodeWithTag("tutorial-close", useUnmergedTree = true).performClick()
    waitForIdle()
}
