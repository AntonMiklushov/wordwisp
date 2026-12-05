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
import java.util.zip.GZIPInputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.ThreadContextElement
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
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

    @Test fun shortDefinitionSitsWithinAboutHalfACellAboveAndBelowItsWord() {
        for (above in listOf(false, true)) f101Window {
            val text = requireNotNull(activity).assets.open("definitions.bin").use { asset ->
                GZIPInputStream(asset).bufferedReader().useLines { lines ->
                    lines.map { it.split('\t', limit = 3) }.first { it[0] == "stone" }.also {
                        assertTrue("Fixture needs a short direct definition", it[1] != "=" && it[2].length in 1..60)
                    }[2]
                }
            }
            val cells = List(5) { index -> Rect(55f + index * 57f, 320f, 105f + index * 57f, 370f) }
            val wheel = Rect(0f, if (above) 395f else 600f, 390f, 844f)
            openCard(cells, cells, wheel)
            waitForDefinition("stone")
            motionTag("definition-text").assertTextEquals(text)
            val card = motionTag("definition").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val window = onRoot().fetchSemanticsNode().boundsInRoot
            val side = if (above) "above" else "below"
            val cell = cells.first()
            val band = if (above) cell.top - window.top else wheel.top - cell.bottom
            val largestGap = .6f * cell.height
            assertTrue("Fixture has room $side: band $band px, card ${card.size}, gap up to $largestGap px",
                band >= card.height + largestGap + 8f && window.width >= card.width + 16f)
            val gap = (if (above) cell.top - card.bottom else card.top - cell.bottom) / cell.height
            println("Short definition $side: gap $gap cells, band $band px, card ${card.size}")
            assertTrue("W1: short definition $side leaves $gap cells (expected 0.25–0.6)", gap in 0.25f..0.6f)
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
        val stream: InputStream = Shadow.directlyOn(assets, AssetManager::class.java, "open",
            ClassParameter.from(String::class.java, fileName),
            ClassParameter.from(Int::class.javaPrimitiveType, accessMode))
        if (fileName == "definitions.bin") gate?.hold()
        return stream
    }

    companion object {
        @Volatile internal var gate: F111ReadGate? = null
    }
}


internal class F111ReadGate {
    val entered = CountDownLatch(1)
    val release = CountDownLatch(1)
    val finished = CountDownLatch(1)

    fun hold() {
        val job = checkNotNull(ReadJob.current.get()) { "Run the test with the read-gate effect context" }
        job.invokeOnCompletion { finished.countDown() }
        entered.countDown()
        check(release.await(15, TimeUnit.SECONDS)) { "The test did not release the read" }
    }

    // An asset can close before the parser's IO coroutine has returned its result.
    object ReadJob : ThreadContextElement<Job?>, AbstractCoroutineContextElement(Key) {
        object Key : CoroutineContext.Key<ReadJob>
        val current = ThreadLocal<Job?>()

        override fun updateThreadContext(context: CoroutineContext): Job? =
            current.get().also { current.set(context[Job]) }

        override fun restoreThreadContext(context: CoroutineContext, oldState: Job?) = current.set(oldState)
    }
}

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.awaitHeldRead(gate: F111ReadGate) {
    repeat(2) { mainClock.advanceTimeByFrame() }
    waitUntil("The requested read is held", 5_000) { gate.entered.count == 0L }
}

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.releaseRead(gate: F111ReadGate) {
    gate.release.countDown()
    waitUntil("The IO coroutine has returned the read result", 5_000) { gate.finished.count == 0L }
}
