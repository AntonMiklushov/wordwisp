package com.miklushov.wordwisp.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import com.miklushov.wordwisp.engine.Trace
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi", shadows = [F56WheelPath::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class W28WheelGuardTest {
    @Test fun theExposedCapKeepsItsRadiusWhenTheNextLetterIsTaken() = withWheel(Trace.None) { points ->
        val wheel = motionTag("wheel")
        wheel.performTouchInput { down(points[0]) }
        repeat(24) { frame() }
        val failures = mutableListOf<String>()
        for (slot in 1..2) {
            val target = points[slot]
            val chord = target - points[slot - 1]
            val along = chord / chord.getDistance()
            wheel.performTouchInput { moveTo(target - along * 40f, delayMillis = 16) }
            repeat(24) { frame() }
            val beforePoint = target - along * 32f
            wheel.performTouchInput { moveTo(beforePoint, delayMillis = 16) }
            val before = frame().tailAt(beforePoint)
            val letter = motionTag("letter:$slot")
            assertEquals(false, letter.fetchSemanticsNode().config[SemanticsProperties.Selected])
            val afterPoint = target - along * 23f
            wheel.performTouchInput { moveTo(afterPoint, delayMillis = 16) }
            val after = frame().tailAt(afterPoint)
            assertEquals(true, letter.fetchSemanticsNode().config[SemanticsProperties.Selected])
            if (abs(after - before) > .05f * before)
                failures += "${"STONE"[slot]} cap radius $before → $after px (5% limit)"
            wheel.performTouchInput { moveTo(target, delayMillis = 16) }
            repeat(24) { frame() }
        }
        wheel.performTouchInput { up() }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun bonusFlightsStartAtTheirPaintedDiscDiameters() = withWheel(Trace.Bonus) { points ->
        val wheel = motionTag("wheel")
        wheel.performTouchInput {
            down(points[1])
            moveTo(points[2], delayMillis = 16)
            moveTo(points[3], delayMillis = 16)
        }
        repeat(24) { frame() }
        val discs = frame().filter { it.kind == "disc" }
        val expected = (1..3).map { slot ->
            2 * discs.single { (Offset(it.x, it.y) - points[slot]).getDistance() < 2f }.r
        }
        val controls = wheel.fetchSemanticsNode().layoutInfo.parentInfo!!
        wheel.performTouchInput { up() }
        val departure = FloatArray(3)
        repeat(12) {
            frame()
            runOnUiThread {
                controls.children().mapNotNull { node ->
                    node.layers().firstOrNull { it.translationX != 0f }?.let { node to it }
                }.forEachIndexed { i, (node, layer) ->
                    if (departure[i] == 0f && layer.alpha > .05f) departure[i] = node.width * layer.scaleX
                }
            }
        }
        assertTrue("TON wheel diameters $expected, flight diameters ${departure.toList()}",
            departure.zip(expected).all { (actual, painted) -> abs(actual - painted) <= 1f })
    }

    private fun withWheel(verdict: Trace, check: ComposeUiTest.(List<Offset>) -> Unit) =
        runAndroidComposeUiTest<ComponentActivity> {
            runOnUiThread { F56WheelPath.reset() }
            setContent {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    PlayArea("STONE", 319.dp, 390.dp, 48.dp, false, 0, rememberPalette(1),
                        { _, _ -> }, Modifier, null, {}) { word, _, reply ->
                        if (verdict == Trace.Bonus) assertEquals("TON", word)
                        reply(verdict)
                    }
                }
            }
            val origin = motionTag("wheel").fetchSemanticsNode().boundsInRoot.topLeft
            val points = (0..4).map { motionTag("letter:$it").fetchSemanticsNode().boundsInRoot.center - origin }
            mainClock.autoAdvance = false
            check(points)
        }

    private fun ComposeUiTest.frame(): List<F56WheelPath.Circle> {
        mainClock.advanceTimeByFrame()
        onRoot().captureToImage()
        return runOnUiThread { F56WheelPath.latest() }
    }

    private fun List<F56WheelPath.Circle>.tailAt(point: Offset) =
        single { it.kind == "tail" && (Offset(it.x, it.y) - point).getDistance() < 4f }.r

    @Suppress("UNCHECKED_CAST")
    private fun LayoutInfo.children(): List<LayoutInfo> =
        javaClass.methods.first { it.name.startsWith("getChildren\$") }.invoke(this) as List<LayoutInfo>

    private fun LayoutInfo.layers(): List<GraphicsLayer> = getModifierInfo().mapNotNull { entry ->
        val owner = entry.extra ?: return@mapNotNull null
        owner.javaClass.declaredFields.firstOrNull { it.type == GraphicsLayer::class.java }
            ?.apply { isAccessible = true }?.get(owner) as? GraphicsLayer
    }.distinct()
}
