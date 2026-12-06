package com.miklushov.wordwisp.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.Tier
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

private val monday = LocalDate.of(2026, 11, 30)
private val today = monday.plusDays(2)
private val homeControls = listOf("daily", "mode:endless", "mode:bloom", "custom", "archive", "stats", "settings")

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class HomeTest {
    @Test
    @Config(
        shadows = [HomeClickRequestShadow::class],
        instrumentedPackages = ["com.miklushov.wordwisp.ui"],
    )
    fun menuPressesRespectFeedbackSettings() = withApp { app ->
        val failures = mutableListOf<String>()
        val routes = homeControls.map { listOf(it) } + listOf(
            listOf("archive", "archive:1"),
            listOf("archive", "home"), listOf("stats", "home"), listOf("settings", "home"),
            listOf("settings", "setting:tapMode"), listOf("settings", "setting:sound"),
            listOf("settings", "setting:haptics"), listOf("settings", "setting:theme"),
            listOf("settings", "about"), listOf("settings", "licences"),
            listOf("settings", "about", "home"), listOf("settings", "licences", "home"),
            listOf("settings", "system back"), listOf("tier:EASY", "system back"),
        )
        for (enabled in listOf(true, false)) {
            fun probe(route: List<String>): Pair<Boolean, Boolean> {
                app.reset(GameSettings(sound = enabled, haptics = enabled))
                for (name in route.dropLast(1)) tap(name)
                val name = f101Route(route.last())
                if (name == "system back") {
                    await(if (route.first() == "settings") "settings-screen" else "game")
                } else {
                    reach(name)
                    assertTrue("$name has no click action", hasClickAction().matches(tag(name).fetchSemanticsNode()))
                }
                val before = runOnUiThread {
                    app.view().performHapticFeedback(-1)
                    assertEquals(-1, shadowOf(app.view()).lastHapticFeedbackPerformed())
                    HomeClickRequestShadow.requests
                }
                if (name == "system back") back() else if (name == "hint") f101RevealHint() else tag(name).performTouchInput { click() }
                return runOnUiThread {
                    (shadowOf(app.view()).lastHapticFeedbackPerformed() != -1) to
                        (HomeClickRequestShadow.requests > before)
                }
            }

            assertEquals("Gameplay hint must calibrate haptic and click request probes", enabled to enabled,
                probe(listOf("tier:EASY", "hint")))
            for (route in routes) {
                val (haptic, sound) = probe(route)
                if (haptic != enabled || sound != enabled) {
                    failures += "${route.joinToString(" → ")} with feedback $enabled: haptic=$haptic, click request=$sound"
                }
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun dailyCardAndWeekShowStoredHistoryAndHomeShowsModeProgress() = withApp {
        val failures = mutableListOf<String>()
        val card = find("daily")
        if (card == null) failures += "Daily action is missing"
        val labels = card?.subtree().orEmpty().flatMap { it.text() }
        if (labels.none { Regex("\\bWed(?:nesday)?\\b", RegexOption.IGNORE_CASE).containsMatchIn(it) }) failures += "Daily should show Wednesday: $labels"
        val descendants = find("daily-card")?.children.orEmpty().flatMap { it.subtree() }
        if (descendants.none { it.name == "daily-preview" }) failures += "Daily hero has no daily-preview silhouette"
        val week = descendants.singleOrNull { it.name == "week" }
        val states = week?.children?.map { it.config.getOrNull(SemanticsProperties.StateDescription)?.lowercase(Locale.ROOT) }
        val expected = listOf("solved", "missed", "today", "upcoming", "upcoming", "upcoming", "upcoming")
        if (states?.size != expected.size || states.zip(expected).any { (state, status) ->
                state == null || !Regex("\\b$status\\b").containsMatchIn(state)
            }) failures += "Daily week states expected $expected, got $states"
        for (name in homeControls + "streak") {
            if (find(name) == null) failures += "Home tag $name is missing"
        }

        for ((offset, tier) in Tier.entries.withIndex()) {
            f101SelectTier(tier)
            val level = offset + 3
            val labels = find("mode:endless")?.subtree().orEmpty().flatMap { it.text() }
            if (labels.none { Regex("\\b$level\\b").containsMatchIn(it) }) {
                failures += "Endless should show next $tier level $level: $labels"
            }
        }
        // The legacy 925 is a Medium record, and the loop above leaves the slider on Expert.
        f101SelectTier(Tier.MEDIUM)
        val bloom = find("mode:bloom")?.subtree().orEmpty().flatMap { it.text() }
        if (bloom.none { Regex("\\b925\\b").containsMatchIn(it) }) failures += "Bloom should show personal best 925: $bloom"
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun homeControlsFitSixWindows() {
        for ((width, height) in listOf(360 to 640, 390 to 844, 412 to 460, 844 to 390, 712 to 820, 1180 to 820)) {
            withApp(width, height) {
                onRoot().assertWidthIsEqualTo(width.dp).assertHeightIsEqualTo(height.dp)
                for (name in homeControls) {
                    reach(name)
                    val minimum = with(density) { 48.dp.toPx() }
                    val node = tag(name).fetchSemanticsNode()
                    assertTrue("${width}x$height $name has no click action", hasClickAction().matches(node))
                    val target = node.touchBoundsInRoot
                    assertTrue("${width}x$height $name cannot be reached after scrolling", node.boundsInRoot.contains(target.center))
                    assertTrue("${width}x$height $name: reachable touch bounds $target are smaller than 48 dp",
                        target.width >= minimum && target.height >= minimum)
                    val neighbors = onAllNodes(hasClickAction(), useUnmergedTree = true).fetchSemanticsNodes()
                    for (other in neighbors.filter { it.id != node.id && it.name in homeControls }) {
                        val bounds = other.touchBoundsInRoot
                        assertTrue("${width}x$height $name $target overlaps ${other.name} $bounds",
                            bounds.width <= 0 || bounds.height <= 0 || !target.overlaps(bounds))
                    }
                }
            }
        }
    }

    @Test fun homeTextDoesNotContainTodaysGridWords() = withApp { app ->
        val words = app.engine.daily(Tier.MEDIUM, 2).words.map { it.word }
        val texts = tag("home-screen").fetchSemanticsNode().subtree().flatMap { it.text() }
        assertTrue("Home text must be present", texts.isNotEmpty())
        val spoilers = words.mapNotNull { word ->
            // A label such as Settings does not disclose the answer SET.
            val answer = Regex("(?<!\\p{L})${Regex.escape(word)}(?!\\p{L})", RegexOption.IGNORE_CASE)
            texts.firstOrNull { answer.containsMatchIn(it) }?.let { "'$word' in '$it'" }
        }
        assertTrue("Home text reveals Daily grid words $spoilers", spoilers.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun hintIconRendersWithoutDashedStrokes() = withApp { app ->
        tap("tier:EASY")
        await("hint")
        val bounds = tag("hint").fetchSemanticsNode().boundsInRoot
        val dashed = runOnUiThread {
            val view = app.view()
            val canvas = HintCanvas(Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888), bounds)
            view.draw(canvas)
            assertTrue("No hint drawing commands were observed", canvas.hintDraws > 0)
            canvas.dashedDraws
        }
        assertEquals("Hint renders with a dashed path effect", 0, dashed)
    }

    @Test fun navigationAnimatesForThreeFramesAndFinishesWithin400ms() = withApp {
        val failures = mutableListOf<String>()
        fun transition(from: String, action: String, to: String) {
            val via = f101Route(action)
            reach(via)
            mainClock.autoAdvance = false
            try {
                tag(via).performTouchInput { click() }
                val start = mainClock.currentTime
                val frames = mutableListOf<ScreenFrame>()
                while (mainClock.currentTime < start + 400) {
                    mainClock.advanceTimeByFrame()
                    frames += screenFrame(to)
                }
                val end = frames.last()
                val overlap = frames.count { (it.snapshotAlpha ?: 0f) > 0f && it.incoming != null }
                val poses = frames.mapNotNull { it.incoming }.distinct().size
                if (overlap < 3 && poses < 3) failures += "$from → $to: $overlap snapshot overlap frames and $poses distinct incoming poses"
                if (frames.none { (it.snapshotAlpha ?: 0f) in .01f..0.99f }) {
                    failures += "$from → $to: no frame showed the outgoing snapshot fading"
                }
                val afterDeadline = List(3) {
                    mainClock.advanceTimeByFrame()
                    screenFrame(to)
                }
                if (end.snapshotAlpha != null || end.incoming == null || end.incoming.alpha <= 0f || afterDeadline.any { it != end }) {
                    failures += "$from → $to: transition had not finished at 400 ms"
                }
            } finally {
                mainClock.autoAdvance = true
            }
            await(to)
        }
        transition("home-screen", "settings", "settings-screen")
        transition("settings-screen", "home", "home-screen")
        transition("home-screen", "tier:EASY", "game")
        back()
        await("home-screen")
        transition("home-screen", "stats", "stats-screen")
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    private data class Pose(val offset: Offset, val alpha: Float)
    private data class ScreenFrame(val snapshotAlpha: Float?, val incoming: Pose?)

    private fun ComposeUiTest.screenFrame(to: String): ScreenFrame {
        val snapshot = find("page-snapshot")
        val incoming = find(to)
        return runOnUiThread {
            ScreenFrame(snapshot?.computeEffectiveAlpha(), incoming?.let { Pose(it.positionInRoot, it.computeEffectiveAlpha()) })
        }
    }

    private class AppFixture(val engine: Engine, val view: () -> View, val reset: (GameSettings) -> Unit)

    private fun withApp(
        width: Int = 390, height: Int = 844,
        test: AndroidComposeUiTest<ComponentActivity>.(AppFixture) -> Unit,
    ) {
        val orientation = if (width > height) "land" else "port"
        RuntimeEnvironment.setQualifiers("en-rUS-w${width}dp-h${height}dp-$orientation-notnight-mdpi")
        runAndroidComposeUiTest<ComponentActivity> {
            val host = requireNotNull(activity)
            runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
            val prefs = host.getSharedPreferences("home-oracle", Context.MODE_PRIVATE)
            check(prefs.edit().clear().commit())
            fun asset(name: String) = host.assets.open("$name.bin").use { it.readBytes() }
            val engine = Engine(asset("lexicon"), asset("certified"))
            val store = ProgressStore(prefs)
            store.saveSettings(GameSettings(sound = false, haptics = false))
            store.markPlayed(0)
            store.finish("daily:0", 0, monday, GameProgress(emptySet()), 31_000)
            store.markPlayed(1)
            for ((i, tier) in Tier.entries.withIndex()) store.advance(tier, i + 1, "endless:${tier.name}:${i + 1}")
            val easyIndex = store.endlessIndex(Tier.EASY)
            store.rememberLevel("endless:EASY:$easyIndex", engine.endless(Tier.EASY, easyIndex))
            runBlocking {
                for ((day, score) in listOf(925, 470).withIndex()) {
                    val timestamp = monday.plusDays(day.toLong()).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
                    val start = BloomRun.start(engine, timestamp, timestamp)
                    val elapsed = start.msUntilEmpty() + 1_000
                    val run = start.advance(timestamp + elapsed).copy(score = score)
                    store.saveBloom(BloomSave(run, Stamp(timestamp + elapsed, elapsed, 1)), record = true, confirmed = null)
                }
            }
            store.clearBloom()
            val mountedPrefs = mutableStateOf(prefs)
            var mount = 0
            lateinit var composeView: View
            setContent {
                val view = LocalView.current
                SideEffect { composeView = view }
                val current = mountedPrefs.value
                key(current) { App(engine, current, today = { today }) }
            }
            test(AppFixture(engine, { composeView }) { settings ->
                val next = host.getSharedPreferences("home-oracle-${++mount}", Context.MODE_PRIVATE)
                check(next.edit().clear().putString(LANGUAGE_KEY, "en").commit())
                ProgressStore(next).saveSettings(settings)
                runOnIdle {
                    mountedPrefs.value = next
                }
                await("home-screen")
            })
        }
    }

    private fun ComposeUiTest.tag(name: String) = onNodeWithTag(name, useUnmergedTree = true)
    private fun ComposeUiTest.find(name: String) = onAllNodes(hasTestTag(name), useUnmergedTree = true)
        .fetchSemanticsNodes().singleOrNull()
    private fun ComposeUiTest.await(name: String) =
        waitUntilAtLeastOneExists(hasTestTag(name), timeoutMillis = 5_000, useUnmergedTree = true)

    private fun ComposeUiTest.reach(name: String) {
        if (find(name) == null && find("home-screen") != null) {
            val scroller = tag("home-screen").fetchSemanticsNode().subtree().firstOrNull { hasScrollAction().matches(it) }
            if (scroller != null) {
                onNode(SemanticsMatcher("home scroll container") { it.id == scroller.id },
                    useUnmergedTree = true).performScrollToNode(hasTestTag(name))
            }
        }
        await(name)
        val node = tag(name).fetchSemanticsNode()
        if (node.boundsInRoot.height < node.size.height || node.boundsInRoot.width < node.size.width) {
            tag(name).performScrollTo()
        }
    }

    private fun ComposeUiTest.tap(action: String) {
        val name = f101Route(action)
        reach(name)
        tag(name).performTouchInput { click() }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.back() = runOnUiThread {
        requireNotNull(activity).onBackPressedDispatcher.onBackPressed()
    }

    private val SemanticsNode.name get() = config.getOrNull(SemanticsProperties.TestTag)
    private fun SemanticsNode.subtree(): List<SemanticsNode> = listOf(this) + children.flatMap { it.subtree() }
    private fun SemanticsNode.text() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
}

@Implements(className = "com.miklushov.wordwisp.ui.ClickPlayer", isInAndroidSdk = false)
internal class HomeClickRequestShadow {
    @Implementation protected fun prepare() = Unit

    @Implementation protected fun play(beat: Beat, index: Int) {
        requests++
    }

    companion object {
        var requests = 0
    }
}

private class HintCanvas(bitmap: Bitmap, private val hint: Rect) : Canvas(bitmap) {
    var hintDraws = 0
        private set
    var dashedDraws = 0
        private set

    @Suppress("DEPRECATION")
    private fun record(x: Float, y: Float, paint: Paint) {
        val point = floatArrayOf(x, y)
        val transform = Matrix()
        getMatrix(transform)
        transform.mapPoints(point)
        if (hint.contains(Offset(point[0], point[1]))) {
            hintDraws++
            if (paint.pathEffect is DashPathEffect) dashedDraws++
        }
    }

    override fun drawRoundRect(left: Float, top: Float, right: Float, bottom: Float, rx: Float, ry: Float, paint: Paint) {
        record((left + right) / 2, (top + bottom) / 2, paint)
        super.drawRoundRect(left, top, right, bottom, rx, ry, paint)
    }

    override fun drawPath(path: Path, paint: Paint) {
        val bounds = RectF()
        path.computeBounds(bounds, true)
        record(bounds.centerX(), bounds.centerY(), paint)
        super.drawPath(path, paint)
    }

    override fun drawCircle(cx: Float, cy: Float, radius: Float, paint: Paint) {
        record(cx, cy, paint)
        super.drawCircle(cx, cy, radius, paint)
    }
}
