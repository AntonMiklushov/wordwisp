package com.miklushov.wordwisp.ui

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.waitUntilAtLeastOneExists

// Shared by every UI test class; a class that needs another timeout keeps its own private `await`.
internal fun ComposeUiTest.tag(name: String) = onNodeWithTag(name, useUnmergedTree = true)

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.await(name: String) =
    waitUntilAtLeastOneExists(hasTestTag(name), timeoutMillis = 10_000, useUnmergedTree = true)
