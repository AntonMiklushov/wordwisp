package com.miklushov.wordwisp.ui

import android.content.Context
import android.media.AudioTrack
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.BloomRun
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadows.ShadowAudioTrack
import org.robolectric.shadows.ShadowSystem

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
class F63SessionFinalTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)
    private val bloom get() = app.getSharedPreferences("wordwisp-bloom", Context.MODE_PRIVATE)
    private val store get() = ProgressStore(prefs, "en", bloom)

    @Before fun returningPlayer() {
        check(prefs.edit().putString(LANGUAGE_KEY, "en").putBoolean("tutorial-done", true)
            .putBoolean("sound", false).putBoolean("haptics", false).commit())
    }

    @Test fun coldStartConsumesAnEndedConfirmationWithoutRecordingAnAlreadyRecordedRunAgain() =
        runEmptyComposeUiTest {
            val active = bloomSave()
            val ended = active.copy(run = active.run.copy(hp = 0.0, ended = active.run.at))
            runBlocking { checkNotNull(store.saveBloom(ended, true, null)) }
            val original = bloom.getString("bloom-top", null)
            check(bloom.edit().putString("bloom-confirmed", bloom.getString("bloom-run", null)).commit())

            ActivityScenario.launch(MainActivity::class.java).use {
                waitUntilAtLeastOneExists(hasTestTag("home-screen"), timeoutMillis = 5000)
                assertEquals("Finished Bloom data stays and its transient confirmation is consumed",
                    original, bloom.getString("bloom-top", null))
                assertFalse(bloom.contains("bloom-confirmed"))
            }
        }

    @Test fun coldStartDropsAnUnreadableBloomCheckpointAndKeepsScores() = runEmptyComposeUiTest {
        val savedTop = """[[180,"2026-12-01"]]"""
        check(bloom.edit().putString("bloom-top", savedTop)
            .putString("bloom-run", "{}").putString("bloom-confirmed", "[").commit())
        ActivityScenario.launch(MainActivity::class.java).use {
            waitUntilAtLeastOneExists(hasTestTag("home-screen"), timeoutMillis = 5000)
            assertEquals("Unreadable session checkpoints are discarded on close",
                mapOf("bloom-top" to savedTop), bloom.all.filterKeys { it.startsWith("bloom-") })
        }
    }

    @Test fun coldHomeIsUsableWhileAnOlderBloomWriteIsPending() = runEmptyComposeUiTest {
        val writeStarted = CountDownLatch(1)
        val releaseWrite = CountDownLatch(1)
        val prepared = bloomSave()
        val writer = FutureTask {
            runBlocking {
                store.saveBloom(prepared, false) {
                    writeStarted.countDown()
                    check(releaseWrite.await(15, SECONDS))
                }
            }
        }
        Thread(writer, "f63-bloom-writer").start()
        try {
            check(writeStarted.await(5, SECONDS))
            ActivityScenario.launch(MainActivity::class.java).use {
                waitUntilAtLeastOneExists(hasTestTag("home-screen"), timeoutMillis = 3000)
                assertFalse("The previous Bloom write is still pending", writer.isDone)
                releaseWrite.countDown()
                writer.get(5, SECONDS)
                waitUntil("Neither snapshot survives the cold launch", 5000) {
                    !bloom.contains("bloom-run") && !bloom.contains("bloom-confirmed")
                }
                assertEquals("A still-running Bloom leaves history unchanged", emptyList<BloomScore>(), store.bloomScores())
            }
        } finally {
            releaseWrite.countDown()
            writer.get(5, SECONDS)
        }
    }

    @Test fun reducedMotionStillFadesTheSheetOut() =
        runAndroidComposeUiTest<ComponentActivity>(ComposeUiTestConfig(effectContext = object : MotionDurationScale {
            override val scaleFactor = 0f
        })) {
            val engine = app.assets.readEngine("en")
            setContent { App(engine, prefs, { launchDate.plusDays(1) }) }
            onNodeWithTag("daily", useUnmergedTree = true).performClick()
            waitUntilAtLeastOneExists(hasTestTag("game-menu"), timeoutMillis = 5000)
            tag("game-menu").performClick()
            tag("menu-continue").assertIsDisplayed()
            mainClock.autoAdvance = false
            tag("menu-continue").performClick()
            mainClock.advanceTimeBy(64)
            tag("menu-continue").assertExists("Reduced motion should fade out across several frames")
            mainClock.advanceTimeBy(300)
            tag("menu-continue").assertDoesNotExist()
        }

    @Test
    @Config(shadows = [F63AudioPreparationShadow::class])
    fun onStopReleasesAudioAlreadyAllocatedByAnInFlightPreparation() = runEmptyComposeUiTest {
        check(prefs.edit().putBoolean("sound", true).commit())
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            try {
                waitUntil("Audio preparation reaches its second write", 5000) {
                    F63AudioPreparationShadow.secondWrite.count == 0L
                }
                val track = checkNotNull(F63AudioPreparationShadow.firstTrack)
                assertEquals(AudioTrack.STATE_INITIALIZED, track.state)
                activity.moveToState(Lifecycle.State.CREATED)
                assertEquals("An AudioTrack from the in-flight bank is still allocated after ON_STOP",
                    AudioTrack.STATE_UNINITIALIZED, track.state)
            } finally {
                F63AudioPreparationShadow.releaseWrite.countDown()
            }
        }
    }

    private fun bloomSave(): BloomSave {
        val wall = ShadowSystem.currentTimeMillis()
        val run = BloomRun.start(app.assets.readEngine("en"), 63L, wall).copy(score = 180)
        return BloomSave(run, Stamp(wall, SystemClock.elapsedRealtime(), null))
    }

    private fun ComposeUiTest.tag(value: String) = onNodeWithTag(value, useUnmergedTree = true)
}

@Implements(AudioTrack::class)
class F63AudioPreparationShadow : ShadowAudioTrack() {
    @RealObject private lateinit var track: AudioTrack

    @Suppress("UNUSED_PARAMETER", "FunctionName")
    @Implementation
    protected fun native_write_short(data: ShortArray, offset: Int, size: Int, format: Int, blocking: Boolean): Int {
        when (writes.incrementAndGet()) {
            1 -> firstTrack = track
            2 -> {
                secondWrite.countDown()
                check(releaseWrite.await(15, SECONDS))
            }
        }
        return size
    }

    companion object {
        private val writes = AtomicInteger()
        val secondWrite = CountDownLatch(1)
        val releaseWrite = CountDownLatch(1)
        @Volatile var firstTrack: AudioTrack? = null
    }
}
