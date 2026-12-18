package com.miklushov.wordwisp.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.engine.BloomStage
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w320dp-h720dp-port-notnight-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F58PagesVerifyTest {
    @Test fun archiveColumnCountRespectsFontScale() {
        for (scale in listOf(1f, 1.3f, 1.5f, 2f)) archive("en", scale, 6) {
            val firstRowTop = archiveTag(6).getUnclippedBoundsInRoot().top
            val columns = (1..6).map { archiveTag(it) }.count {
                it.isDisplayed() && it.getUnclippedBoundsInRoot().top == firstRowTop
            }
            val allowed = if (scale <= 1.3f) 3..3 else 1..3
            assertTrue("320dp Archive has $columns columns at ${scale}x, expected $allowed", columns in allowed)
        }
    }

    @Test fun archiveDailyNumberDoesNotBreakAcrossLines() = archive("ru", 1.3f, 3650) {
        val text = "№3650"
        val layout = labelLayout("archive:3650", text)
        assertTrue("320dp/1.3x Archive breaks or clips '$text': " +
            (0 until layout.lineCount).map { text.substring(layout.getLineStart(it), layout.getLineEnd(it)) },
            layout.lineCount == 1 && !layout.hasVisualOverflow)
    }

    @Test fun archiveUnplayedStatusFitsAt320dp() = archive("ru", 1.3f, 6) {
        val text = "Не сыграно"
        val layout = labelLayout("archive:6", text)
        assertTrue("320dp/1.3x Archive clips '$text' at ${layout.layoutInput.style.fontSize}",
            !layout.hasVisualOverflow)
    }

    @Test
    @Config(
        shadows = [F58PausedPrefetchShadow::class, F58BloomClockShadow::class],
        instrumentedPackages = ["com.miklushov.wordwisp.engine", "androidx.compose.ui.test"],
        qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi",
    )
    fun bloomSchedulerMistakesPrefetchCompletionForATick() {
        try {
            PerfTest().stoppedBloomSchedulesNoTicksAndCatchesUpOnResume()
        } finally {
            F58PausedPrefetchShadow.release.countDown()
        }
    }

    private fun archive(language: String, scale: Float, days: Long,
        test: ComposeUiTest.() -> Unit,
    ) {
        val previousScale = RuntimeEnvironment.getFontScale()
        RuntimeEnvironment.setFontScale(scale)
        try {
            val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("f58-archive", Context.MODE_PRIVATE)
            check(prefs.edit().clear().putBoolean("yo", false).currentTestInstall().putString(LANGUAGE_KEY, language).commit())
            val date = launchDate.plusDays(days)
            val store = ProgressStore(prefs, language)
            store.saveSettings(GameSettings(sound = false, haptics = false, theme = "light"))
            store.openBoard("archive")
            val engine = RuntimeEnvironment.getApplication().assets.readEngine(language)
            runAndroidComposeUiTest<ComponentActivity> {
                val host = requireNotNull(activity)
                runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
                setContent { App(engine, prefs, { date }) }
                runOnIdle {
                    assertEquals(320, host.window.decorView.width)
                    assertEquals(scale, host.resources.configuration.fontScale, .001f)
                }
                test()
            }
        } finally {
            RuntimeEnvironment.setFontScale(previousScale)
        }
    }

    private fun ComposeUiTest.archiveTag(number: Int) = onNodeWithTag("archive:$number", useUnmergedTree = true)

    private fun ComposeUiTest.labelLayout(tag: String, text: String): TextLayoutResult {
        val inTile = hasTestTag(tag) or hasAnyAncestor(hasTestTag(tag))
        val label = onNode(inTile and
            hasText(text) and SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
        val layouts = mutableListOf<TextLayoutResult>()
        label.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts.single()
    }
}

@Implements(className = "com.miklushov.wordwisp.engine.Bloom", isInAndroidSdk = false)
class F58PausedPrefetchShadow {
    @RealObject private lateinit var bloom: Any

    @Implementation
    protected fun next(seed: Long, previous: BloomStage): BloomStage {
        val next = Shadow.directlyOn<BloomStage, Any>(bloom, bloom.javaClass, "next",
            ClassParameter.from(Long::class.javaPrimitiveType!!, seed), ClassParameter.from(BloomStage::class.java, previous))
        started.countDown()
        check(release.await(10, TimeUnit.SECONDS))
        return next
    }

    companion object {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
    }
}

@Implements(className = "androidx.compose.ui.test.AbstractMainTestClock", isInAndroidSdk = false)
class F58BloomClockShadow {
    @RealObject private lateinit var clock: Any

    @Implementation
    protected fun advanceTimeBy(milliseconds: Long, ignoreFrameDuration: Boolean) {
        // PerfTest records its stopped baseline immediately before this advance.
        if (milliseconds == 10_000L) {
            check(F58PausedPrefetchShadow.started.await(2, TimeUnit.SECONDS))
            val scheduler = ReflectionHelpers.callInstanceMethod<Any>(clock, "getScheduler")
            fun registrations(): Long = ReflectionHelpers.getField(scheduler, "count\$volatile")
            val before = registrations()
            F58PausedPrefetchShadow.release.countDown()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            while (registrations() == before && System.nanoTime() < deadline) Thread.sleep(1)
            check(registrations() > before) { "Prefetch completion did not register" }
            println("Released Bloom prefetch after PerfTest's stopped baseline; registrations +${registrations() - before}")
        }
        val declaringClass = requireNotNull(clock.javaClass.superclass)
        Shadow.directlyOn<Unit, Any>(clock, declaringClass, "advanceTimeBy",
            ClassParameter.from(Long::class.javaPrimitiveType!!, milliseconds),
            ClassParameter.from(Boolean::class.javaPrimitiveType!!, ignoreFrameDuration))
    }
}
