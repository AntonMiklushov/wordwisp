package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.SharedPreferences
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.miklushov.wordwisp.ENDLESS_SALT_KEY
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.engine.BloomRules
import com.miklushov.wordwisp.engine.ShareCode
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ThreadContextElement
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F101SliderHomeOracleTest {
    @Test fun accessibleSliderDefaultsToMediumAndPersistsAcrossLanguages() = f101Window { prefs ->
        prefs.edit().putBoolean("yo", false).apply()
        val mount = mutableIntStateOf(0)
        val engines = listOf("en", "ru").associateWith(requireNotNull(activity).assets::readEngine)
        setContent {
            key(mount.intValue) {
                App(prefs, today = { launchDate.plusDays(5) }) { Result.success(engines.getValue(it)) }
            }
        }
        val control = slider()
        val node = control.fetchSemanticsNode()
        assertTrue("Difficulty caption is accessible", "Difficulty" in f101Labels(node))
        assertEquals("Medium", node.config[SemanticsProperties.StateDescription])
        assertEquals("Four selectable stops", 2, node.config[SemanticsProperties.ProgressBarRangeInfo].steps)
        assertEquals(1f / 3, progress(control), .01f)
        assertEquals("One adjustable node", 1, onAllNodes(
            SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress) and
                (hasTestTag("difficulty") or hasAnyAncestor(hasTestTag("difficulty"))),
            useUnmergedTree = true
        ).fetchSemanticsNodes().size)
        val beforeTap = runOnIdle { prefs.all.toMap() }
        control.performTouchInput { click(Offset(width * .95f, center.y)) }
        assertEquals("Track tap chooses last stop", 1f, progress(control), .01f)
        assertNotEquals("Releasing at Expert persists a device preference", beforeTap, runOnIdle { prefs.all.toMap() })
        runOnIdle { mount.intValue++ }
        assertEquals("Expert", slider().fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        f101Tap("settings")
        f101Tap("setting:language")
        f101Tap("home")
        assertEquals("Эксперт", slider().fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        f101Tap("mode:endless")
        waitUntilAtLeastOneExists(hasTestTag("wheel"), 5_000)
        val route = runOnIdle { ProgressStore(prefs, "ru").activeRoute() }
        assertTrue("Endless opens the selected tier: $route", route?.startsWith("endless:EXPERT:") == true)
    }

    @Test fun lightScreensUseOnlyTheSelectedHue() = checkScreenHues("light")
    @Test fun darkScreensUseOnlyTheSelectedHue() = checkScreenHues("dark")

    private fun checkScreenHues(theme: String) = f101Window { prefs ->
        check(prefs.edit().putString("theme", theme).commit())
        val host = requireNotNull(activity)
        val engine = host.assets.readEngine("en")
        val loaded = mutableIntStateOf(1)
        val millis = mutableLongStateOf(1000L)
        val store = ProgressStore(prefs)
        val custom = engine.daily(Tier.MEDIUM, 3)
        val shape = custom.words.flatMap { it.cells() }.toSet()
        val code = ShareCode.encode(shape, seed = 1, language = "en")
        store.saveEditorShape(shape)
        store.saveEditorFill(custom to code)
        for (tier in Tier.entries) {
            val archived = engine.daily(tier, 1)
            val key = dailyKey(1, tier)
            val solved = GameProgress(archived.words.flatMap { it.cells() }.toSet())
            store.rememberLevel(key, archived)
            store.saveProgress(key, solved, key, 65_000)
            store.finish(key, null, launchDate.plusDays(5), solved, 65_000)
        }
        store.closeBoard()
        setContent {
            App(prefs, today = { launchDate.plusDays(5) }, now = { millis.longValue }, monotonic = { millis.longValue }) {
                if (loaded.intValue == 1) Result.success(engine) else null
            }
        }
        val failures = mutableListOf<String>()
        fun checkHue(screen: String, expected: Int) {
            val image = onRoot().captureToImage()
            val saturated = image.accentHues()
            // Loading and prose-only pages can express the accent entirely through tinted ink.
            val tolerance = if (saturated.sum() >= 20) 18 else 29
            val buckets = if (tolerance == 18) saturated else image.accentHues(.009f)
            val total = buckets.sum()
            val wrong = buckets.indices.filter { hueDistance(it, expected) > tolerance }.sumOf { buckets[it] }
            if (total < 5 || wrong > total * .025) {
                val peaks = buckets.indices.sortedByDescending { buckets[it] }.take(4).associateWith { buckets[it] }
                failures += "$screen expected $expected degrees only, $wrong/$total off-hue pixels, peaks $peaks"
            }
        }
        fun back() {
            runOnUiThread { host.onBackPressedDispatcher.onBackPressed() }
            waitForIdle()
        }
        for ((index, hue) in listOf(165, 250, 315, 45).withIndex()) {
            f101SelectTier(Tier.entries[index])
            checkHue("Home", hue)
            for ((tag, screen) in listOf(
                "daily" to "Daily board", "archive" to "Archive", "stats" to "Stats",
                "mode:bloom" to "Bloom board", "custom" to "Custom editor", "settings" to "Settings"
            )) {
                f101Tap(if (tag == "custom" && !motionTagExists(tag)) "mode:custom" else tag)
                if (tag in listOf("daily", "mode:bloom")) waitUntilAtLeastOneExists(hasTestTag("wheel"), 5_000)
                checkHue(screen, hue)
                if (tag == "mode:bloom") {
                    // Stage 1 starts at 0.5 HP; expiry takes 0.5 / drain seconds in this tier, plus the old 30 s margin.
                    runOnIdle { millis.longValue += (500 / BloomRules.drainPerSecond(1, Tier.entries[index])).toLong() + 30_000L }
                    waitUntilAtLeastOneExists(hasTestTag("bloom-result"), 5_000)
                    checkHue("Bloom result", hue)
                }
                if (tag == "archive") {
                    f101Tap("archive:3")
                    waitUntilAtLeastOneExists(hasTestTag("wheel"), 5_000)
                    checkHue("Archived Daily board", hue)
                    back()
                    f101Tap("archive")
                    f101Tap("archive:2")
                    waitUntilAtLeastOneExists(hasTestTag("result"), 5_000)
                    checkHue("Result", hue)
                }
                if (tag == "custom") {
                    f101Tap("play-custom")
                    waitUntilAtLeastOneExists(hasTestTag("wheel"), 5_000)
                    checkHue("Custom board", hue)
                }
                if (tag == "settings") {
                    for ((action, name) in listOf("about" to "About", "licences" to "Licences", "setting:howto" to "Tutorial")) {
                        f101Tap(action)
                        checkHue(name, hue)
                        back()
                        f101Tap("settings")
                    }
                }
                back()
            }
            f101OpenEndless(Tier.entries[index])
            waitUntilAtLeastOneExists(hasTestTag("wheel"), 5_000)
            checkHue("Endless board", hue)
            back()
            runOnIdle { loaded.intValue = 0 }
            checkHue("Loading", hue)
            runOnIdle { loaded.intValue = 1 }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun dragChangesHueAndThumbBeforeSnapping() = checkDrag(1f)
    @Test fun reducedMotionSnapsOnFirstFrame() = checkDrag(0f)

    private fun checkDrag(scale: Float) = f101Window(motionScale = scale) { prefs ->
        val mount = mutableIntStateOf(0)
        seedHard(prefs)
        val engine = requireNotNull(activity).assets.readEngine("en")
        setContent { key(mount.intValue) { App(engine, prefs, today = { launchDate.plusDays(5) }) } }
        val slider = slider()
        val home = motionTag("home-screen")
        fun selectAndReadThumb(tier: Tier): Float {
            f101SelectTier(tier)
            val key = "level:${dailyKey(5, tier)}"
            waitUntil("the selected $tier Daily is stored", 10_000) { prefs.contains(key) }
            return slider.captureToImage().darkThumbX()
        }
        val hard = selectAndReadThumb(Tier.HARD)
        val expert = selectAndReadThumb(Tier.EXPERT)
        val medium = selectAndReadThumb(Tier.MEDIUM)
        val firstSample = hard + (expert - hard) * .10f
        val secondSample = hard + (expert - hard) * .38f
        val initialY = slider.fetchSemanticsNode().boundsInRoot.top
        val initial = home.captureToImage().accentHues().peak()
        val store = ProgressStore(prefs)
        slider.performTouchInput {
            down(Offset(width * medium, center.y))
            moveTo(Offset(width * .02f, center.y))
        }
        val firstLanding = store.difficulty()
        slider.performTouchInput { moveTo(Offset(width * firstSample, center.y)) }
        val first = home.captureToImage().accentHues().peak()
        val firstThumb = slider.captureToImage().darkThumbX()
        slider.performTouchInput { moveTo(Offset(width * secondSample, center.y)) }
        val second = home.captureToImage().accentHues().peak()
        val secondThumb = slider.captureToImage().darkThumbX()
        assertHardHome(prefs)
        assertEquals("Easy must be saved while held", Tier.EASY, firstLanding)
        val tolerance = with(density) { 8.dp.toPx() } / slider.fetchSemanticsNode().size.width
        assertEquals("Thumb follows the first finger position", firstSample, firstThumb, tolerance)
        assertEquals("Thumb follows the second finger position before release", secondSample, secondThumb, tolerance)
        assertTrue("Horizontal drag keeps page scroll fixed", abs(initialY - slider.fetchSemanticsNode().boundsInRoot.top) <= 1)
        assertTrue("Hue changes during both drag samples: $initial to $first to $second",
            hueDistance(initial, first) > 10 && hueDistance(first, second) > 5)
        assertTrue("Expert is approached through pink: $first to $second", first in 300..350 && second in 325..360)
        mainClock.autoAdvance = false
        try {
            slider.performTouchInput { up() }
            mainClock.advanceTimeByFrame()
            if (scale != 0f) {
                val firstFrame = slider.captureToImage().darkThumbX()
                mainClock.advanceTimeBy(500)
                val settled = slider.captureToImage().darkThumbX()
                assertTrue("Normal motion animates the thumb back to Hard", firstFrame > settled + .02f)
            } else {
                assertEquals("Reduced motion draws the thumb at Hard on the first frame",
                    hard, slider.captureToImage().darkThumbX(), tolerance)
            }
            assertEquals("Release below halfway to Expert snaps to Hard", 2f / 3, progress(slider), .01f)
            assertTrue("Hard hue after snap", hueDistance(home.captureToImage().accentHues().peak(), 315) <= 18)
        } finally {
            mainClock.autoAdvance = true
        }
        runOnIdle { mount.intValue++ }
        assertEquals("Released drag persists after remount", "Hard",
            slider().fetchSemanticsNode().config[SemanticsProperties.StateDescription])
    }

    @Test
    @Config(shadows = [HomeClickRequestShadow::class], instrumentedPackages = ["com.miklushov.wordwisp.ui"])
    fun crossingAStopRequestsSoundAndHapticBeforeRelease() = f101Window { prefs ->
        check(prefs.edit().putBoolean("sound", true).putBoolean("haptics", true).commit())
        val engine = requireNotNull(activity).assets.readEngine("en")
        lateinit var view: View
        setContent {
            val local = LocalView.current
            SideEffect { view = local }
            App(engine, prefs, today = { launchDate.plusDays(5) })
        }
        val control = slider()
        control.performTouchInput { down(Offset(width / 3f, center.y)); moveTo(Offset(width * .47f, center.y)) }
        val before = runOnUiThread {
            view.performHapticFeedback(-1)
            HomeClickRequestShadow.requests
        }
        control.performTouchInput { moveTo(Offset(width * .83f, center.y)) }
        runOnUiThread {
            assertTrue("Crossing Hard requests a click before release", HomeClickRequestShadow.requests > before)
            assertNotEquals("Crossing Hard requests a haptic before release", -1, shadowOf(view).lastHapticFeedbackPerformed())
        }
        control.performTouchInput { up() }
    }

    @Test fun cancelCannotUndoTheLastHomeSelection() = f101Window { prefs ->
        seedHard(prefs)
        f101App(prefs)
        slider().performTouchInput {
            down(Offset(width / 3f, center.y))
            moveTo(Offset(width * .65f, center.y))
            cancel()
        }
        waitForIdle()
        assertHardHome(prefs)
    }

    @Test fun verticalSwipeStartingOnSliderStillScrolls() = f101Window(F101Window(320, 520, 2f, "ru")) { prefs ->
        f101App(prefs)
        val slider = slider()
        val initial = slider.fetchSemanticsNode().boundsInRoot.top
        val selected = progress(slider)
        slider.performTouchInput { swipe(center, center - Offset(0f, 110f)) }
        assertTrue("Vertical slider swipe moves the overflowing page", slider.fetchSemanticsNode().boundsInRoot.top < initial - 8)
        assertEquals("Vertical swipe leaves the selected stop alone", selected, progress(slider), .01f)
    }

    @Test fun choosingADayAnimatesBothTitleAndGrid() = f101Window { prefs ->
        val engine = requireNotNull(activity).assets.readEngine("en")
        val store = ProgressStore(prefs)
        store.rememberLevel("daily:5:MEDIUM", engine.daily(Tier.MEDIUM, 5))
        store.rememberLevel("replay:2", engine.daily(Tier.MEDIUM, 2))
        f101App(prefs)
        val choice = motionTag("day:2").assertExists("Missing day selection for title and grid motion")
        val tags = listOf("daily-title", "daily-preview")
        fun frame() = tags.map { motionTag(it).pixels() }
        val before = frame()
        mainClock.autoAdvance = false
        try {
            choice.performClick()
            val frames = List(25) { mainClock.advanceTimeByFrame(); frame() }
            for ((i, tag) in tags.withIndex()) {
                val after = frames.last()[i]
                assertNotEquals("$tag did not change", before[i], after)
                assertTrue("$tag changed in one frame", frames.any { it[i] != before[i] && it[i] != after })
                assertEquals("$tag still moving", after, frames[23][i])
            }
        } finally {
            mainClock.autoAdvance = true
        }
    }

    @Test
    @Config(shadows = [WeekClickShadow::class], instrumentedPackages = ["com.miklushov.wordwisp.ui"])
    fun choosingADayRequestsExactlyOneTapAndHaptic() {
        val failures = mutableListOf<String>()
        for (window in weekWindows) for (target in listOf("daily-title", "daily-preview")) for (day in listOf(5, 2)) f101Window(window) { prefs ->
            prefs.edit().putBoolean("sound", true).putBoolean("haptics", true).commit()
            val host = requireNotNull(activity)
            val engine = host.assets.readEngine(window.language)
            val haptics = mutableListOf<Int>()
            val view = object : View(host) {
                override fun performHapticFeedback(effect: Int) = haptics.add(effect)
            }
            setContent {
                androidx.compose.runtime.CompositionLocalProvider(LocalView provides view) {
                    App(engine, prefs, today = { launchDate.plusDays(5) })
                }
            }
            waitUntilAtLeastOneExists(hasTestTag("home-screen"), 5000)
            val store = ProgressStore(prefs, window.language)
            fun touch(tag: String) {
                WeekClickShadow.beats.clear()
                haptics.clear()
                motionTag(tag).performTouchInput { click() }
                waitForIdle()
                if (WeekClickShadow.beats != listOf(Beat.Tap) || haptics.size != 1)
                    failures += "$window $tag day $day beats=${WeekClickShadow.beats}, haptics=${haptics.size}"
            }
            touch("day:$day")
            motionTag("day:$day").assertIsSelected()
            assertNull("Picking must stay on Home", store.activeRoute())
            val card = hasTestTag("daily-card")
            val actions = onAllNodes((card or hasAnyAncestor(card)) and hasClickAction()).fetchSemanticsNodes()
                .map { it.config.getOrNull(SemanticsProperties.TestTag) }.sortedBy { it == "daily" }
            assertEquals("Only weekday picks and one Play pill", (0..6).map { "day:$it" } + "daily",
                actions)
            touch(target)
            waitUntil("the opened puzzle route is saved", 10_000) { store.activeRoute() != null }
            val expected = if (day == 5) "daily:5:MEDIUM" else "replay:2"
            if (store.activeRoute() != expected) failures += "$window $target expected $expected, opened ${store.activeRoute()}"
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun homeTargetsAndLabelsAcrossWindows() {
        val failures = mutableListOf<String>()
        for (window in f101Windows) f101Window(window) { prefs ->
            f101App(prefs)
            val tags = listOf("daily", "mode:endless", "mode:bloom", "difficulty", "custom", "archive", "stats", "settings")
            if (tags.all { motionTagExists(it) }) {
                val positions = tags.associateWith { motionTag(it).fetchSemanticsNode().positionInRoot }
                val endless = positions.getValue("mode:endless")
                val bloom = positions.getValue("mode:bloom")
                if (abs(endless.y - bloom.y) > 1 || endless.x >= bloom.x) failures += "$window mode tiles do not share a row"
                // Guard the utility order below the slider, including the large-text two-row layout.
                val utilities = tags.drop(4).map(positions::getValue)
                val columns = if (window.font >= 2f || window.width == 360 && window.font == 1.3f) 2 else 4
                val rows = utilities.chunked(columns)
                if (rows.any { row -> row.zipWithNext().any { (a, b) -> a.x >= b.x || abs(a.y - b.y) > 1 } } ||
                    rows.zipWithNext().any { (a, b) -> a.first().y >= b.first().y || abs(a.first().x - b.first().x) > 1 }
                ) failures += "$window Custom, Archive, Stats, Settings out of order $utilities"
                val daily = positions.getValue("daily")
                if (window.width > window.height && daily.x >= endless.x) failures += "$window Daily should be left of the mode tiles"
                if (window.width < window.height && daily.y >= endless.y) failures += "$window Daily should precede the mode tiles"
                val sliderY = positions.getValue("difficulty").y
                if (sliderY <= endless.y || tags.drop(4).any { positions.getValue(it).y <= sliderY }) {
                    failures += "$window slider should sit between the modes and utilities"
                }
                val dailyText = onAllNodes(hasTestTag("daily") or hasAnyAncestor(hasTestTag("daily")), useUnmergedTree = true)
                    .fetchSemanticsNodes().flatMap(::f101Labels).joinToString(" ")
                val tierNames = Regex("(?iu)\\b(easy|medium|hard|expert|лёгкий|средний|сложный|эксперт)\\b")
                if (tierNames.containsMatchIn(dailyText)) failures += "$window Daily still has a tier name: $dailyText"
            }
            for (tag in tags) {
                try {
                    f101Target(tag, slider = tag == "difficulty")
                } catch (failure: AssertionError) {
                    failures += "$window $tag: " + failure.message?.lineSequence()?.firstOrNull()
                }
            }
            if (Tier.entries.any { motionTagExists("tier:" + it.name) }) failures += "$window still exposes tier chips"
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    private fun ComposeUiTest.slider(): SemanticsNodeInteraction {
        assertTrue("Home must expose the four-stop slider with test tag difficulty", motionTagExists("difficulty"))
        val control = motionTag("difficulty")
        if (!control.isDisplayed() || control.fetchSemanticsNode().boundsInRoot.height < control.fetchSemanticsNode().size.height) {
            control.performScrollTo()
        }
        return control.assertIsDisplayed()
    }

    private fun progress(control: SemanticsNodeInteraction): Float {
        val range = control.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        return (range.current - range.range.start) / (range.range.endInclusive - range.range.start)
    }
}

@org.robolectric.annotation.Implements(className = "com.miklushov.wordwisp.ui.ClickPlayer", isInAndroidSdk = false)
internal class WeekClickShadow {
    @org.robolectric.annotation.Implementation protected fun prepare() = Unit
    @org.robolectric.annotation.Implementation protected fun play(beat: Beat, index: Int) { beats += beat }
    companion object { val beats = mutableListOf<Beat>() }
}

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WeekCardATest {
    @Test fun pickingADayMovesNothingForShortAndLongSolveTimes() {
        val errors=mutableListOf<String>()
        for(seconds in listOf(3599,65432)) for(lang in listOf("en","ru")) for(width in listOf(320,360,411)) for(scale in listOf(2f,1f)) {
            val window=F101Window(width,780,scale,lang)
            f101Window(window) { prefs ->
                prefs.edit().putString((if(lang=="ru") "ru:" else "")+"result:daily:5:MEDIUM","[$seconds]").commit()
                f101App(prefs)
                checkPicks(listOf(5,2,0,1,3,4), window, errors, seconds)
                for(day in listOf(5,2)) {
                    motionTag("day:"+day).performClick()
                    for(tag in listOf("daily","daily-title")) try { f101Target(tag,slider=tag!="daily") }
                    catch(e:AssertionError){ errors.add("$seconds s $window day $day "+e.message) }
                }
            }
        }
        assertTrue(errors.joinToString("\n"), errors.isEmpty())
    }

    @Test fun changingDailyDigitsNeverMovesHomeOrCutsTheNumber() {
        val errors = mutableListOf<String>()
        for (lang in listOf("en", "ru")) for (width in listOf(320, 360, 411)) for (scale in listOf(1f, 2f)) {
            val window = F101Window(width, 780, scale, lang)
            f101Window(window) { prefs ->
                val engine = requireNotNull(activity).assets.readEngine(lang)
                val today = mutableIntStateOf(13)
                setContent {
                    val index = today.intValue
                    key(index) { App(engine, prefs, today = { launchDate.plusDays(index.toLong()) }) }
                }
                for (sunday in listOf(14, 21, 105, 1001)) {
                    val last = sunday - 1
                    runOnIdle { today.intValue = last }
                    waitUntilAtLeastOneExists(hasTestTag("day:$last"), 5000)
                    checkPicks(listOf(last) + (last - 6 until last), window, errors)
                }
            }
        }
        assertTrue(errors.joinToString("\n"), errors.isEmpty())
    }

    private fun ComposeUiTest.checkPicks(days: List<Int>, window: F101Window, errors: MutableList<String>, seconds: Int? = null) {
        val tags = listOf("daily-card", "daily-title", "daily-preview", "daily", "difficulty",
            "mode:endless", "mode:bloom", "settings", "day:${days.min()}")
        fun positions() = tags.associateWith { motionTag(it).fetchSemanticsNode().let { it.positionInRoot to it.size } }
        val initial = positions()
        for (day in days) {
            if (day != days.first()) motionTag("day:$day").performClick()
            waitForIdle()
            val now = positions()
            val case = "$window ${seconds?.let { "$it s " }.orEmpty()}#${days.first()+1} -> #${day+1}"
            for (tag in tags) if (initial[tag] != now[tag]) errors += "$case $tag ${initial[tag]} -> ${now[tag]}"
            if (seconds != null) continue

            val expected = (if (window.language == "ru") "Дейлик №" else "Daily #") + (day + 1)
            val number = onAllNodes(hasAnyAncestor(hasTestTag("daily-title")) and hasText(expected), useUnmergedTree = true)
            val nodes = number.fetchSemanticsNodes()
            val layouts = mutableListOf<TextLayoutResult>()
            if (nodes.size == 1) number[0].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.singleOrNull()
            if (layout == null) {
                errors += "$case daily-title expected one '$expected', got ${layouts.size} layouts"
                continue
            }
            val visible = nodes.single().boundsInRoot.intersect(motionTag("daily-card").fetchSemanticsNode().boundsInRoot)
            val x = nodes.single().positionInRoot.x
            val left = x + layout.getLineLeft(0)
            val right = x + layout.getLineRight(0)
            if (layout.lineCount != 1 || layout.hasVisualOverflow || layout.isLineEllipsized(0) ||
                layout.getLineEnd(0) != expected.length || left < visible.left - 1f || right > visible.right + 1f)
                errors += "$case daily-title expected '$expected' whole on one line in $visible, got " +
                    "${layout.lineCount} lines [$left,$right] end=${layout.getLineEnd(0)} overflow=${layout.hasVisualOverflow} ellipsis=${layout.isLineEllipsized(0)}"
        }
    }

    @Test fun pickingEarlierCannotReplaceTodaysPuzzle() = switchDuringLoad(5, 2)
    @Test fun pickingTodayCannotReplaceReplayPuzzle() = switchDuringLoad(2, 5)

    // A tap handled between the date broadcast and the next frame must not open a day of last week.
    @Test fun dateBroadcastBeforeNextFrameCannotOpenLastWeek() = f101Window { prefs ->
        var date = launchDate.plusDays(13)
        val host = requireNotNull(activity)
        val engine = host.assets.readEngine("en")
        setContent { App(engine, prefs, today = { date }) }
        waitUntilAtLeastOneExists(hasTestTag("home-screen"), 5000)
        f101Tap("day:12")
        val click = motionTag("daily").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        val intent = android.content.Intent(android.content.Intent.ACTION_DATE_CHANGED)
        val receivers = shadowOf(host.application).getReceiversForIntent(intent)
        check(receivers.isNotEmpty())
        prefs.edit().putLong("elapsed:replay:12", 321).commit()
        runOnUiThread {
            date = date.plusDays(1)
            receivers.forEach { it.onReceive(host, intent) }
            check(click())
        }
        waitForIdle()
        val store = ProgressStore(prefs)
        waitUntil(timeoutMillis = 10000) { motionTagExists("day:14") || store.activeRoute() != null }
        assertNull("Stale Sunday tap launched a puzzle", store.activeRoute())
        assertEquals(321L, prefs.getLong("elapsed:replay:12", 0))
        motionTag("day:14").assertIsSelected()
    }

    private fun switchDuringLoad(from: Int, to: Int) {
        val gate = PreviewGate()
        f101Window(effectContext = gate) { prefs ->
            val store = ProgressStore(prefs)
            val engine = requireNotNull(activity).assets.readEngine("en")
            val keys = mapOf(5 to "daily:5:MEDIUM", 2 to "replay:2")
            val expected = keys.keys.associateWith { engine.daily(Tier.MEDIUM, it) }
            // Skip the initial preview in the reverse case, then start with both keys absent.
            if (from == 2) store.rememberLevel(keys.getValue(5), expected.getValue(5))
            try {
                setContent { App(engine, prefs, today = { launchDate.plusDays(5) }) }
                waitUntilAtLeastOneExists(hasTestTag("home-screen"), 5000)
                if (from == 2) {
                    prefs.edit().remove("level:daily:5:MEDIUM").apply()
                    f101Tap("day:2")
                }
                check(gate.started.await(5, TimeUnit.SECONDS))
                check(keys.values.all { store.level(it) == null })
                val click = motionTag("day:$to").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
                // The selection changes before the next frame can cancel the old effect.
                runOnUiThread {
                    check(click())
                    gate.release.countDown()
                    check(gate.done.await(10, TimeUnit.SECONDS))
                }
            } finally {
                gate.release.countDown()
            }
            motionTag("day:$to").assertIsSelected()
            waitUntil(timeoutMillis = 10000) { keys.values.all { store.level(it) != null } }
            val wrong = keys.filter { (day, key) -> store.level(key) != expected[day] }
            f101Tap("day:$from")
            f101Tap("daily")
            waitUntilAtLeastOneExists(hasTestTag("wheel"), 5000)
            assertEquals(keys[from], store.activeRoute())
            val letters = onAllNodes(SemanticsMatcher("wheel letters") {
                it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("letter:") == true
            }, useUnmergedTree = true).fetchSemanticsNodes().flatMap { f101Labels(it) }.sorted()
            val wheel = expected.getValue(from).wheel.uppercase().map(Char::toString).sorted()
            assertTrue("Wrong stored levels $wrong, Play expected $wheel got $letters", wrong.isEmpty() && letters == wheel)
        }
    }

    @Test fun lateExpertPreviewCannotReplaceHardAfterRapidReversal() {
        val gate = PreviewGate()
        f101Window(effectContext = gate) { prefs ->
            val engine = requireNotNull(activity).assets.readEngine("en")
            val store = ProgressStore(prefs)
            for (tier in listOf(Tier.EASY, Tier.HARD)) {
                store.rememberLevel(dailyKey(5, tier), engine.daily(tier, 5))
            }
            store.saveDifficulty(Tier.HARD)
            seedHard(prefs)
            f101App(prefs)
            waitForIdle()
            assertHardHome(prefs)
            val preview = motionTag("daily-preview")
            val hard = preview.pixels()
            f101SelectTier(Tier.EASY)
            assertNotEquals(hard, preview.pixels())
            val control = motionTag("difficulty")
            try {
                control.performTouchInput {
                    down(Offset(24f, center.y))
                    moveTo(Offset(width - 24f, center.y))
                }
                mainClock.advanceTimeByFrame()
                waitForIdle()
                val expert = store.difficulty()
                control.performTouchInput {
                    moveTo(Offset(24f, center.y))
                    moveTo(Offset(width * .65f, center.y))
                    up()
                }
                waitForIdle()
                assertHardHome(prefs)
                assertEquals(hard, preview.pixels())
                assertEquals("Expert must be selected before reversing", Tier.EXPERT, expert)
                assertTrue("Expert load started", gate.started.await(5, TimeUnit.SECONDS))
            } finally {
                gate.release.countDown()
            }
            assertTrue(gate.done.await(10, TimeUnit.SECONDS))
            waitForIdle()
            assertHardHome(prefs)
            assertEquals("Late Daily replaced Hard", hard, preview.pixels())
        }
    }

    private class PreviewGate : AbstractCoroutineContextElement(Key), ThreadContextElement<Boolean> {
        companion object Key : CoroutineContext.Key<PreviewGate>
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val done = CountDownLatch(1)
        override fun updateThreadContext(context: CoroutineContext): Boolean {
            if (context[ContinuationInterceptor] != Dispatchers.Default || started.count == 0L) return false
            started.countDown()
            release.await(20, TimeUnit.SECONDS)
            return true
        }
        override fun restoreThreadContext(context: CoroutineContext, oldState: Boolean) {
            if (oldState) done.countDown()
        }
    }

    @Test fun weekdayTargetsFitAndWordsStayWhole() {
        for (width in listOf(320, 360, 411)) for (language in listOf("en", "ru")) {
            f101Window(F101Window(width, 844, if (width == 320) 2f else 1f, language)) { prefs ->
                val engine = requireNotNull(activity).assets.readEngine(language)
                setContent { App(engine, prefs, today = { launchDate.plusDays(6) }) }
                waitUntilAtLeastOneExists(hasTestTag("home-screen"), 5000)
                val days = (0..6).map { index ->
                    val tag = "day:$index"
                    motionTag(tag).assertExists("Missing $width dp weekday target $tag").assertIsEnabled()
                    val rect = f101Target(tag)
                    assertTrue("$tag bounds $rect", rect.width >= 48 && rect.height >= 48)
                    rect
                }
                val card = motionTag("daily-card").fetchSemanticsNode().boundsInRoot
                val play = f101Target("daily")
                for ((i, rect) in days.withIndex()) {
                    assertTrue("Day $i outside Daily card", card.contains(rect.center))
                    assertFalse("Overlapping day $i", days.take(i).any(rect::overlaps) || rect.overlaps(play))
                }
                val rows = days.groupBy { it.center.y.roundToInt() }.values
                assertTrue("Week order", rows.all { row -> row.zipWithNext().all { (a, b) -> a.right <= b.left } })
                assertEquals("Week rows at $width", if (width == 411) listOf(7) else listOf(4, 3), rows.map { it.size })
                if (width == 320) assertTrue("Play needs its own line at 200%", play.top >= days.last().bottom)
                else if (width == 360) assertTrue("Play beside row two", play.left >= days.last().right &&
                    play.center.y in days.last().top..days.last().bottom)
                f101Target("daily-title", slider = true)
            }
        }
    }

    @Test fun pickingKeepsHomeStillAndUtilitiesVisibleWithInlineWeekdayNote() {
        val failures = mutableListOf<String>()
        val utilities = listOf("custom", "archive", "stats", "settings")
        val modes = listOf("mode:endless", "mode:bloom")
        val tags = listOf("daily-card", "daily-title", "daily-preview", "daily", "difficulty") +
            (0..6).map { "day:$it" } + modes + utilities
        for (window in weekWindows) for (solved in listOf(false, true)) {
            val (w, h, _, lang) = window
            f101Window(window) { prefs ->
                if (solved) prefs.edit().putString((if (lang == "ru") "ru:" else "") + "result:daily:5:MEDIUM", "[105]").commit()
                f101App(prefs)
                fun bounds() = tags.associateWith { tag ->
                    val node = motionTag(tag).fetchSemanticsNode()
                    Rect(node.positionInRoot, androidx.compose.ui.geometry.Size(node.size.width.toFloat(), node.size.height.toFloat()))
                }
                val before = bounds()
                for (day in listOf(5, 3)) {
                    if (day == 3) motionTag("day:3").performTouchInput { click() }
                    motionTag("day:$day").assertIsSelected()
                    val rects = bounds()
                    val label = "${w}x$h $lang solved=$solved day $day"
                    val moved = tags.filter { before[it] != rects[it] }
                    if (moved.isNotEmpty()) failures += "$label moved $moved"
                    val preview = rects.getValue("daily-preview").height
                    val tiles = modes.map { rects.getValue(it).height }
                    if (preview !in 72f..164f || tiles.any { it < 136 || (preview < 110 && it > 136) })
                        failures += "$label preview=$preview modes=$tiles"
                    val clipped = utilities.filter { tag ->
                        val r = rects.getValue(tag)
                        r.left < 0 || r.top < 0 || r.right > w || r.bottom > h ||
                            motionTag(tag).fetchSemanticsNode().boundsInRoot != r
                    }
                    if (clipped.isNotEmpty()) failures += "$label clipped $clipped bottom=${utilities.maxOf { rects.getValue(it).bottom }} preview=$preview modes=$tiles"
                }
                val expected = if (lang == "en") "Thursday · not counted in statistics" else "четверг · не идёт в статистику"
                val note = expected.substringAfter(" · ")
                val separate = hasText(note, ignoreCase = true) and hasAnyAncestor(hasTestTag("daily-card"))
                if (onAllNodes(separate, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
                    failures += "$window separate replay note"
                val title = onAllNodes(hasAnyAncestor(hasTestTag("daily-title")) and
                    SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
                val layouts = mutableListOf<TextLayoutResult>()
                for (i in title.fetchSemanticsNodes().indices)
                    title[i].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                if (layouts.none { it.layoutInput.text.text.equals(expected, ignoreCase = true) &&
                        it.lineCount == 1 && !it.hasVisualOverflow && !it.isLineEllipsized(0) })
                    failures += "${w}x$h $lang missing single line '$expected': ${layouts.map { it.layoutInput.text.text }}"
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun todayOutlineAndPickedFillRemainDistinct() = f101Window { prefs ->
        val engine = requireNotNull(activity).assets.readEngine("en")
        val date = mutableIntStateOf(5)
        setContent { App(engine, prefs, today = { launchDate.plusDays(date.intValue.toLong()) }) }
        waitUntilAtLeastOneExists(hasTestTag("home-screen"), 5000)
        val today = motionTag("day:5").assertIsSelected()
        val both = today.pixels()
        f101Tap("day:4")
        today.assertIsNotSelected()
        motionTag("day:4").assertIsSelected()
        val outline = today.pixels()
        runOnIdle { date.intValue = 6 }
        waitForIdle()
        val plain = today.pixels()
        f101Tap("day:5")
        val fill = today.pixels()
        assertEquals("Plain, outlined, filled and outlined+filled must all look different",
            4, setOf(plain, outline, fill, both).size)
    }
}

private fun seedHard(prefs: SharedPreferences) {
    prefs.edit().putInt("index:HARD", 16).putString("bloom-top:hard", "[[843,\"2026-01-01\"]]")
        .putString("result:${dailyKey(5, Tier.HARD)}", "[105]").apply()
}

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.assertHardHome(prefs: SharedPreferences) {
    val slider = motionTag("difficulty").fetchSemanticsNode()
    assertEquals("Hard", slider.config[SemanticsProperties.StateDescription])
    assertEquals(2f, slider.config[SemanticsProperties.ProgressBarRangeInfo].current)
    assertEquals(Tier.HARD, ProgressStore(prefs).difficulty())
    fun visible(tag: String, text: String) {
        onNode(hasText(text) and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true).assertIsDisplayed()
    }
    visible("difficulty", "Hard")
    visible("daily", "Solved · 1:45")
    visible("mode:endless", "level 17")
    visible("mode:bloom", "best 843")
}

@OptIn(ExperimentalTestApi::class)
private fun SemanticsNodeInteraction.pixels(): Int {
    val map = captureToImage().toPixelMap()
    var hash = 1
    for (y in 0 until map.height) for (x in 0 until map.width) hash = hash * 31 + map[x, y].hashCode()
    return hash
}

private fun hueDistance(a: Int, b: Int) = minOf(abs(a - b), 360 - abs(a - b))
private fun IntArray.peak() = indices.maxBy { this[it] }

private fun ImageBitmap.accentHues(minChroma: Float = .025f): IntArray {
    val pixels = toPixelMap()
    val result = IntArray(360)
    val cache = mutableMapOf<ULong, Int>()
    for (y in 0 until height step 3) for (x in 0 until width step 3) {
        val color = pixels[x, y]
        val hue = cache.getOrPut(color.value) {
            val lab = color.convert(ColorSpaces.Oklab)
            if (hypot(lab.green, lab.blue) < minChroma) -1
            else (Math.toDegrees(atan2(lab.blue, lab.green).toDouble()).toInt() + 360) % 360
        }
        if (hue >= 0) result[hue]++
    }
    return result
}

private fun ImageBitmap.darkThumbX(): Float {
    val pixels = toPixelMap()
    val dark = IntArray(width) { x ->
        (height / 3 until height).count { y -> pixels[x, y].convert(ColorSpaces.Oklab).red < .38f }
    }
    val peak = dark.max()
    assertTrue("Slider has a visible dark thumb mark", peak > 0)
    return dark.indices.filter { dark[it] == peak }.average().toFloat() / width
}

private val weekWindows = listOf(360 to 780, 360 to 720, 411 to 840, 320 to 780).flatMap { (w, h) ->
    listOf("en", "ru").map { F101Window(w, h, 1f, it) }
}

internal data class F101Window(val width: Int, val height: Int, val font: Float, val language: String)

internal val f101Windows = listOf(
    F101Window(320, 640, 1f, "en"), F101Window(320, 640, 2f, "ru"),
    F101Window(360, 720, 1.3f, "ru"), F101Window(360, 720, 2f, "en"),
    F101Window(411, 844, 1f, "ru"), F101Window(411, 844, 1.3f, "en"),
    F101Window(844, 390, 1f, "en"), F101Window(844, 390, 2f, "ru")
)

@OptIn(ExperimentalTestApi::class)
internal fun f101Window(
    window: F101Window = F101Window(390, 844, 1f, "en"),
    motionScale: Float = 1f,
    effectContext: CoroutineContext = EmptyCoroutineContext,
    finalWidth: Int = window.width,
    test: AndroidComposeUiTest<ComponentActivity>.(SharedPreferences) -> Unit
) {
    val qualifiers = RuntimeEnvironment.getQualifiers()
    val font = RuntimeEnvironment.getFontScale()
    val orientation = if (window.width > window.height) "land" else "port"
    val size = "w"+window.width+"dp-h"+window.height+"dp"
    RuntimeEnvironment.setQualifiers("en-rUS-$size-$orientation-notnight-mdpi")
    RuntimeEnvironment.setFontScale(window.font)
    try {
        runAndroidComposeUiTest<ComponentActivity>(ComposeUiTestConfig(effectContext = effectContext + object : MotionDurationScale {
            override val scaleFactor = motionScale
        })) {
            val host = requireNotNull(activity)
            val prefs = host.getSharedPreferences("f101", Context.MODE_PRIVATE)
            check(prefs.edit().clear().currentTestInstall().putString("game-language", window.language)
                .putLong(ENDLESS_SALT_KEY, 1L).putBoolean("sound", false).putBoolean("haptics", false)
                // A Russian window is an answered player: the ё question does not stand before Home.
                .apply { if (window.language == "ru") putBoolean("yo", false) }.commit())
            test(prefs)
            assertEquals(finalWidth, host.window.decorView.width)
            assertEquals(window.height, host.window.decorView.height)
            assertEquals(window.font, host.resources.configuration.fontScale, .001f)
        }
    } finally {
        RuntimeEnvironment.setQualifiers(qualifiers)
        RuntimeEnvironment.setFontScale(font)
    }
}

@OptIn(ExperimentalTestApi::class)
internal fun AndroidComposeUiTest<ComponentActivity>.f101App(prefs: SharedPreferences) {
    val engine = requireNotNull(activity).assets.readEngine(prefs.getString("game-language", "en")!!)
    setContent { App(engine, prefs, today = { launchDate.plusDays(5) }) }
    waitUntilAtLeastOneExists(hasTestTag("home-screen"), 5_000)
}

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.f101Tap(tag: String) {
    val node = motionTag(tag)
    val bounds = node.fetchSemanticsNode()
    if (!node.isDisplayed() || bounds.boundsInRoot.height < bounds.size.height - 1) node.performScrollTo()
    node.performClick()
    waitForIdle()
}

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.f101SelectTier(tier: Tier) {
    val control = motionTag("difficulty")
    if (!control.isDisplayed()) control.performScrollTo()
    val range = control.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].range
    val stop = range.start + (range.endInclusive - range.start) * tier.ordinal / (Tier.entries.size - 1)
    control.performSemanticsAction(SemanticsActions.SetProgress) { it(stop) }
    waitForIdle()
}

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.f101EndlessTag(tier: Tier): String {
    waitUntil("waiting for Home", 10_000) { motionTagExists("difficulty") }
    f101SelectTier(tier)
    return "mode:endless"
}

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.f101OpenEndless(tier: Tier) = f101Tap(f101EndlessTag(tier))

internal fun f101Labels(node: SemanticsNode): List<String> =
    node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
        node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.f101Target(tag: String, slider: Boolean = false, scroll: Boolean = true): Rect {
    val control = motionTag(tag).assertExists()
    val initial = control.fetchSemanticsNode()
    if (scroll && (!control.isDisplayed() || initial.boundsInRoot.height < initial.size.height - 1)) control.performScrollTo()
    val node = control.assertIsDisplayed().fetchSemanticsNode()
    if (!slider) control.assertHasClickAction()
    val min = with(density) { 48.dp.toPx() }
    val touch = node.touchBoundsInRoot
    assertTrue("$tag touch target $touch is smaller than 48 dp", touch.width >= min - 1 && touch.height >= min - 1)
    fun checkVisible(n: SemanticsNode) {
        assertTrue("$tag clips its content at "+n.boundsInRoot,
            n.boundsInRoot.width >= n.size.width - 1 && n.boundsInRoot.height >= n.size.height - 1)
    }
    checkVisible(node)
    val labels = onAllNodes(
        (hasTestTag(tag) or hasAnyAncestor(hasTestTag(tag))) and SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
        useUnmergedTree = true
    )
    val textNodes = labels.fetchSemanticsNodes()
    assertTrue("$tag has no rendered label", textNodes.isNotEmpty())
    for ((index, label) in textNodes.withIndex()) {
        checkVisible(label)
        val layouts = mutableListOf<TextLayoutResult>()
        labels[index].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        for (layout in layouts) {
            val value = layout.layoutInput.text.text
            val drawn = (0 until layout.lineCount).all { line ->
                !layout.isLineEllipsized(line) && layout.getLineLeft(line) >= -1f &&
                    layout.getLineRight(line) <= layout.size.width + 1f &&
                    layout.getLineTop(line) >= -1f && layout.getLineBottom(line) <= layout.size.height + 1f
            }
            assertTrue("$tag clips or ellipsizes '$value'", drawn &&
                layout.lineCount > 0 && layout.getLineEnd(layout.lineCount - 1) == value.length)
            for (line in 1 until layout.lineCount) {
                val offset = layout.getLineStart(line)
                assertFalse("$tag breaks '$value' at $offset", offset in 1 until value.length &&
                    value[offset - 1].isLetterOrDigit() && value[offset].isLetterOrDigit())
            }
        }
    }
    return node.boundsInRoot
}

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.f101Route(tag: String): String = when {
    tag.startsWith("tier:") -> f101EndlessTag(Tier.valueOf(tag.substringAfter(':')))
    tag == "mode:custom" -> "custom"
    else -> tag
}
