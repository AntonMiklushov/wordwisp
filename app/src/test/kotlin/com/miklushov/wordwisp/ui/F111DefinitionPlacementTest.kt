package com.miklushov.wordwisp.ui

import android.content.res.AssetManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowArscAssetManager14
import org.robolectric.util.ReflectionHelpers.ClassParameter

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F111DefinitionPlacementTest {
    @Test fun paddingCannotTriggerRestOnlyFallbackWhenTheWholeCardFitsAboveThePath() = f101Window {
        val atTap = List(5) { i -> Rect(42f + i * 60, 165f, 94f + i * 60, 217f) }
        val atRest = List(5) { i -> Rect(77f + i * 48, 320f, 119f + i * 48, 362f) }
        val wheel = Rect(0f, 515f, 390f, 844f)
        openCard(atRest, atTap, wheel)
        waitForDefinition("stone")
        val card = motionTag("definition").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val swept = Rect(42f, 165f, 334f, 362f)
        assertTrue("Fixture can fit measured card ${card.size} in the clear 390×157 dp band above $swept",
            card.width <= 374f && card.height <= 157f && card.width >= 160f)
        assertTrue("W1: card $card overlaps camera path $swept despite a usable top band",
            !card.overlaps(swept) && !card.overlaps(wheel))
    }

    @Test
    @Config(sdk = [35], shadows = [F111DefinitionReadShadow::class])
    fun cardTopStaysFixedWhenDefinitionArrivesDuringCameraMovement() = f101Window {
        val from = listOf(Rect(122f, 340f, 172f, 390f), Rect(182f, 340f, 232f, 390f))
        val rest = from.map { it.translate(0f, 40f) }
        val wheel = Rect(0f, 520f, 390f, 844f)
        val gate = F111DefinitionReadShadow.Gate()
        F111DefinitionReadShadow.gate = gate
        mainClock.autoAdvance = false
        try {
            openCard(rest, from, wheel)
            mainClock.advanceTimeBy(200)
            waitUntil("The definition file read is waiting", 5_000) { gate.entered.count == 0L }
            val card = motionTag("definition").assertIsDisplayed()
            motionTag("definition-text").assertDoesNotExist()
            val before = card.fetchSemanticsNode().boundsInRoot
            gate.release.countDown()
            waitUntil("The card received text while the camera clock was held", 5_000) {
                runOnUiThread { mainClock.scheduler.runCurrent() }
                mainClock.advanceTimeByFrame()
                motionTagExists("definition-text")
            }
            val after = card.fetchSemanticsNode().boundsInRoot
            assertTrue("Fixture should load enough text to grow the card: $before to $after", after.height > before.height)
            assertEquals("W1: the card moves when its text arrives, $before to $after", before.top, after.top, 1f)
        } finally {
            gate.release.countDown()
            F111DefinitionReadShadow.gate = null
            mainClock.autoAdvance = true
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.openCard(rest: List<Rect>, from: List<Rect>, wheel: Rect) {
        setContent {
            val definitions = remember { Definitions() }
            DefinitionLayer(definitions, "en", rememberPalette(), Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().testTag("open-definition").clickable {
                    definitions.show(listOf("stone"), rest, wheel, from)
                })
            }
        }
        motionTag("open-definition").performClick()
    }
}

@Implements(AssetManager::class)
class F111DefinitionReadShadow : ShadowArscAssetManager14() {
    @RealObject private lateinit var assets: AssetManager

    @Implementation
    fun open(fileName: String, accessMode: Int): InputStream {
        if (fileName == "definitions.bin") gate?.let {
            it.entered.countDown()
            check(it.release.await(15, TimeUnit.SECONDS))
        }
        return Shadow.directlyOn(assets, AssetManager::class.java, "open",
            ClassParameter.from(String::class.java, fileName),
            ClassParameter.from(Int::class.javaPrimitiveType, accessMode))
    }

    class Gate {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
    }

    companion object {
        @Volatile var gate: Gate? = null
    }
}
