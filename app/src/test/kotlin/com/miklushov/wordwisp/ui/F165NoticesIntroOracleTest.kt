package com.miklushov.wordwisp.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class F165NoticesIntroOracleTest {
    @Test fun russianIntroIsLocalizedAndPrecedesTheNoticeHeadings() = assertRussianNoticesIntro()
}

@OptIn(ExperimentalTestApi::class)
internal fun assertRussianNoticesIntro() = f101Window(F101Window(360, 640, 1f, "ru")) { prefs ->
    val russian = "Ниже приведены оригинальные тексты лицензий и сведения об авторах."
    val english = "The original licence texts and attribution notices follow."
    val inPage = hasAnyAncestor(hasTestTag("notices"))
    val scrollable = inPage and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
    val heading = inPage and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and hasText("Wordwisp")

    f101App(prefs)
    f101Tap("settings")
    f101Tap("licences")
    waitUntilAtLeastOneExists(heading, 5_000, useUnmergedTree = true)
    val firstHeading = onNode(heading, useUnmergedTree = true).fetchSemanticsNode()
    val bodyText = hasAnyAncestor(scrollable) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)
    val firstBodyText = onAllNodes(bodyText, useUnmergedTree = true).fetchSemanticsNodes()
        .filter { it.boundsInRoot.height > 0 }
        .minBy { it.boundsInRoot.top }
    assertEquals("First body text in Russian Licences", russian,
        firstBodyText.config[SemanticsProperties.Text].single().text)
    assertTrue("The introduction must sit above the first heading",
        firstBodyText.boundsInRoot.bottom <= firstHeading.boundsInRoot.top)

    val scroller = onNode(scrollable, useUnmergedTree = true)
    val englishIntro = onAllNodes(inPage and hasText(english, substring = true), useUnmergedTree = true)
    repeat(500) {
        englishIntro.assertCountEquals(0)
        val viewport = scroller.fetchSemanticsNode()
        val axis = viewport.config[SemanticsProperties.VerticalScrollAxisRange]
        if (runOnIdle { axis.value() >= axis.maxValue() }) return@f101Window
        scroller.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, viewport.size.height * .65f) }
        waitForIdle()
    }
    error("The licence page did not reach the end")
}
