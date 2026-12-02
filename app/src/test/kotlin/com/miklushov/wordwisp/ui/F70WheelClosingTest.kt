package com.miklushov.wordwisp.ui

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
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
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
class F70WheelClosingTest {
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun aDepartingBonusLetterDoesNotDeformTheStationaryLetter() =
        runAndroidComposeUiTest<ComponentActivity> {
            runOnUiThread {
                WindowCompat.setDecorFitsSystemWindows(requireNotNull(activity).window, false)
            }
            val level = Level(Tier.MEDIUM, "stone", "stone",
                listOf(Placed("stone", 0, 0, 0), Placed("note", 0, 3, 1)),
                emptyList(), emptyList(), 0.0, 0, 0)
            val submitted = mutableListOf<String>()
            setContent {
                CompositionLocalProvider(LocalGameSettings provides
                    GameSettings(sound = false, haptics = false, theme = "light")) {
                    GameScreen(level, { word, _ ->
                        submitted += word
                        if (word.equals("ton", ignoreCase = true)) Trace.Bonus else Trace.None
                    }, {})
                }
            }
            val wheel = motionTag("wheel")
            val origin = wheel.fetchSemanticsNode().boundsInRoot.topLeft
            val points = (1..3).map { motionTag("letter:$it").fetchSemanticsNode().boundsInRoot.center }
            val letter = points[1]
            fun area() = onRoot().captureToImage().asAndroidBitmap().largestInkOutline(letter)
            mainClock.autoAdvance = false
            wheel.performTouchInput { down(points[0] - origin) }
            repeat(9) { mainClock.advanceTimeByFrame() }
            for ((from, to) in points.zipWithNext()) for (step in 1..10) {
                wheel.performTouchInput {
                    moveTo(from + (to - from) * (step / 10f) - origin, delayMillis = 0)
                }
                mainClock.advanceTimeByFrame()
            }
            repeat(8) { mainClock.advanceTimeByFrame() }
            val single = area()
            assertTrue("Expected visible ink for the selected O, got $single px", single > 100)
            wheel.performTouchInput { up() }
            val departure = List(11) {
                mainClock.advanceTimeByFrame()
                area()
            }
            assertEquals(listOf("TON"), runOnUiThread { submitted.map(String::uppercase) })
            assertTrue("Stationary O has $single connected ink pixels before release, then $departure. " +
                "A single outline should retain its area within 10%.",
                departure.all { it.toFloat() / single in .90f..1.10f })
        }

    private fun Bitmap.largestInkOutline(center: Offset): Int {
        val x = center.x.roundToInt()
        val y = center.y.roundToInt()
        val ink = mutableSetOf<Pair<Int, Int>>()
        for (row in y - 27..y + 24) for (col in x - 43..x + 32) {
            val pixel = getPixel(col, row)
            if ((pixel shr 16 and 255) < 120 && (pixel shr 8 and 255) < 120 && (pixel and 255) < 120) {
                ink.add(col to row)
            }
        }
        var largest = 0
        while (ink.isNotEmpty()) {
            val seed = ink.first()
            ink.remove(seed)
            val pending = mutableListOf(seed)
            var area = 0
            while (pending.isNotEmpty()) {
                val (col, row) = pending.removeAt(pending.lastIndex)
                area++
                for (ny in row - 1..row + 1) for (nx in col - 1..col + 1) {
                    val neighbour = nx to ny
                    if (ink.remove(neighbour)) pending += neighbour
                }
            }
            largest = maxOf(largest, area)
        }
        return largest
    }
}
