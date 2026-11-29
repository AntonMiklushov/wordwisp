package com.miklushov.wordwisp

import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SmokeTest {
    @get:Rule val rule = createComposeRule()

    @Test fun renders() {
        rule.setContent { BasicText("Wordwisp") }
        rule.onNodeWithText("Wordwisp").assertExists()
    }
}
