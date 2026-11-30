package com.miklushov.wordwisp.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.engine.Cell
import com.miklushov.wordwisp.engine.CustomResult
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.ShareCode
import com.miklushov.wordwisp.engine.Trace
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w360dp-h640dp-port-notnight-mdpi")
class F24PlayerTest {
    @Test fun wheelsAllowFastDiagonalsAndNormalThumbOffsetsNearShuffle() {
        val failures = mutableListOf<String>()
        for (length in 4..8) for (side in listOf(210.dp, 300.dp)) {
            val letters = "KEYBOARD".take(length)
            withWheel(letters, side) { submitted, _ ->
                val wheel = onNodeWithTag("wheel")
                val bounds = wheel.fetchSemanticsNode().boundsInRoot
                fun letter(slot: Int) = onNodeWithTag("letter:$slot", useUnmergedTree = true)
                    .fetchSemanticsNode().boundsInRoot.center - bounds.topLeft
                val first = 1
                val second = (first + length / 2) % length
                val a = letter(first)
                val b = letter(second)
                val inward = bounds.center - bounds.topLeft - a
                val offsetA = a + inward * (22f / inward.getDistance())
                fun drag(start: Offset, end: Offset): List<String> {
                    wheel.performTouchInput {
                        down(start)
                        moveTo(end, delayMillis = 8)
                        up()
                    }
                    return runOnIdle { submitted.toList().also { submitted.clear() } }
                }
                val forward = "${letters[first]}${letters[second]}"
                val backward = forward.reversed()
                assertEquals("$length letters, $side, centered 8 ms diagonal", listOf(forward), drag(a, b))
                val actual = listOf(drag(offsetA, b), drag(b, offsetA))
                if (actual != listOf(listOf(forward), listOf(backward))) {
                    failures += "$length letters, $side, 22 dp toward shuffle: expected $forward / $backward; got $actual"
                }
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun gooOutsideWheelKeepsTheActiveLetterReadable() = withWheel { _, palette ->
        val wheel = onNodeWithTag("wheel")
        val origin = wheel.fetchSemanticsNode().boundsInRoot.topLeft
        val k = onNodeWithTag("letter:0", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
        wheel.performTouchInput { down(k - origin) }
        val label = onAllNodesWithText("K", useUnmergedTree = true).fetchSemanticsNodes()
            .map { it.boundsInRoot }.single { it.bottom <= origin.y }
        fun ink(pixels: PixelMap): Int {
            return (label.top.roundToInt() until label.bottom.roundToInt()).sumOf { y ->
                (label.left.roundToInt() until label.right.roundToInt()).count { x -> pixels[x, y] == palette.onAccent }
            }
        }
        val before = ink(onRoot().captureToImage().toPixelMap())
        assertTrue("Active K must be visible before leaving the wheel", before > 0)
        wheel.performTouchInput { moveTo(label.center - origin) }
        val after = ink(onRoot().captureToImage().toPixelMap())
        wheel.performTouchInput { up() }
        assertEquals("Legible active K when goo passes over the word label", before, after)
    }

    @Test fun importingAnEnglishCustomCodeInRussianReopensTheSharersPuzzle() {
        runAndroidComposeUiTest<ComponentActivity> {
            val host = requireNotNull(activity)
            fun load(directory: String): Engine {
                val parts = listOf("lexicon", "certified", "dailies").map { name ->
                    host.assets.open("$directory$name.bin").use { it.readBytes() }
                }
                return Engine(parts[0], parts[1], parts[2])
            }
            val shape = (0..4).flatMap { listOf(Cell(2, it), Cell(it, 2)) }.toSet()
            val expected = (load("").custom(shape, 1) as CustomResult.Filled).level
            val received = ConcurrentLinkedQueue<Level>()
            val russian = load("ru/")
            setContent { CustomScreen(engine = russian, onPlay = { level, _ -> received.add(level) }) }
            onNodeWithTag("code-input").performTextReplacement(ShareCode.encode(shape, 1))
            onNodeWithTag("import").performClick()
            waitUntil(timeoutMillis = 10_000) { received.isNotEmpty() }
            assertEquals("One share code must recreate the original grid words", expected.words.map { it.word },
                received.single().words.map { it.word })
        }
    }

    private fun withWheel(
        letters: String = "KEYBOARD", side: Dp = 210.dp,
        check: ComposeUiTest.(MutableList<String>, Palette) -> Unit,
    ) {
        runAndroidComposeUiTest<ComponentActivity> {
            runOnUiThread { WindowCompat.setDecorFitsSystemWindows(requireNotNull(activity).window, false) }
            val submitted = mutableListOf<String>()
            lateinit var colors: Palette
            setContent {
                colors = rememberPalette(1)
                CompositionLocalProvider(LocalGameSettings provides GameSettings(sound = false, haptics = false)) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        PlayArea(letters, side, 360.dp, 48.dp, true, 0, colors, { _, _ -> },
                            Modifier, null, {}) { word, _, reply -> submitted += word; reply(Trace.None) }
                    }
                }
            }
            check(submitted, runOnIdle { colors })
        }
    }
}
