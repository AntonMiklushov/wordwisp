package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.BloomScore
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.PROGRESS_PREFS
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.R
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.bloomPreferences
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.BloomStage
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.launchDate
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.SECONDS
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import org.xmlpull.v1.XmlPullParser

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F29PlayerTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val start = 1_800_000_000_000L

    @Test fun failedBloomMigrationCanRetryWithoutLosingRunOrTopTen() = runBlocking {
        val old = app.getSharedPreferences("f29-legacy", Context.MODE_PRIVATE)
        val destination = app.getSharedPreferences("f29-new", Context.MODE_PRIVATE)
        check(destination.all.isEmpty())
        val run = BloomRun.start(app.motionEngine(), 19, start)
        checkNotNull(ProgressStore(old).saveBloom(BloomSave(run, Stamp(start, 10_000, 1)), false, null))
        val expected = (10 downTo 1).map { BloomScore(it * 50, "2026-12-01") }
        check(old.edit().putString("bloom-top", expected.joinToString(",", "[", "]") {
            "[${it.score},\"${it.date}\"]"
        }).commit())

        blockPreferenceWrite("f29-new") {
            check(ProgressStore(old, bloomPrefs = destination).bloom()?.run == run)
        }

        // Reopening in the same process can retry. Then reload the committed bytes as a cold process would.
        ProgressStore(old, bloomPrefs = destination).bloom()
        flushPrefs()
        val reopened = ProgressStore(readDisk("f29-legacy"), bloomPrefs = readDisk("f29-new"))
        val recoveredRun = reopened.bloom()?.run?.seed
        val recoveredScores = reopened.bloomScores().map(BloomScore::score)
        assertEquals("Reopening after one failed migration must preserve the run seed and every top-ten score",
            run.seed to expected.map(BloomScore::score), recoveredRun to recoveredScores)
    }

    @Test fun deviceTransferIncludesTheMigratedBloomRunAndScores() = runBlocking {
        val prefs = app.getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)
        val run = BloomRun.start(app.motionEngine(), 19, start)
        checkNotNull(ProgressStore(prefs).saveBloom(BloomSave(run, Stamp(start, 10_000, 1)), false, null))
        check(prefs.edit().putString("bloom-top", "[[500,\"2026-12-01\"]]").commit())
        val upgraded = ProgressStore(prefs, bloomPrefs = app.bloomPreferences(prefs))
        check(upgraded.bloom()?.run == run && upgraded.bloomScores().single().score == 500)
        flushPrefs()

        val destination = Class.forName("android.app.backup.BackupAnnotations\$BackupDestination")
            .getField("DEVICE_TRANSFER").getInt(null)
        val scheme = ReflectionHelpers.callConstructor(Class.forName("android.app.backup.FullBackup\$BackupScheme"),
            ClassParameter.from(Context::class.java, app), ClassParameter.from(Int::class.javaPrimitiveType!!, destination))
        fun paths(entries: Collection<Any>) = entries.map { ReflectionHelpers.callInstanceMethod<String>(it, "getPath") }
        val includes = mutableMapOf<String, Set<Any>>()
        val excludes = mutableSetOf<Any>()
        app.resources.getXml(R.xml.data_extraction_rules).use { rules ->
            check(ReflectionHelpers.callInstanceMethod<Boolean>(scheme, "parseNewBackupSchemeFromXmlLocked",
                ClassParameter.from(XmlPullParser::class.java, rules), ClassParameter.from(String::class.java, "device-transfer"),
                ClassParameter.from(Set::class.java, excludes), ClassParameter.from(Map::class.java, includes)))
        }
        val transferPaths = paths(includes.values.flatten())
        val excludedPaths = paths(excludes)
        val bloomFiles = prefsFile(PROGRESS_PREFS).parentFile!!.listFiles().orEmpty().filter { file ->
            file.extension == "xml" && readDisk(file.nameWithoutExtension).all.keys.any { it.startsWith("bloom-") }
        }
        check(bloomFiles.isNotEmpty())
        fun covers(path: String, file: File) = file.toPath().startsWith(File(path).toPath())
        val omitted = bloomFiles.filter { file ->
            (includes.isNotEmpty() && transferPaths.none { covers(it, file) }) || excludedPaths.any { covers(it, file) }
        }.map(File::getName)
        assertEquals("Android device-transfer rules omit files holding saved Bloom runs or scores", emptyList<String>(), omitted)
    }

    @Test
    @Config(shadows = [F29EndlessGeneration::class], instrumentedPackages = ["com.miklushov.wordwisp.engine"])
    fun endlessPrefetchDoesNotGenerateOrWriteWhileStopped() = runEmptyComposeUiTest {
        val gate = F29EndlessGeneration.gate
        val engine = app.motionEngine()
        val prefs = app.getSharedPreferences("f29-endless", Context.MODE_PRIVATE)
        check(prefs.edit().putString(LANGUAGE_KEY, "en").putBoolean("sound", false).commit())
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            try {
                scenario.onActivity { it.setContent { App(engine, prefs, { launchDate }) } }
                waitUntil("Home is visible", 5_000) { motionTagExists("home-screen") }
                motionTag("tier:EASY").performClick()
                waitUntil("The Easy board is playable and next-level generation reached the gate", 5_000) {
                    motionTagExists("wheel") && gate.entered.count == 0L
                }
                scenario.moveToState(Lifecycle.State.CREATED)
                gate.release.countDown()
                val completed = gate.finished.await(2, SECONDS)
                val persisted = completed && (1..100).any {
                    Thread.sleep(10)
                    prefs.contains("level:endless:EASY:1")
                }
                assertFalse("Easy level 2 was generated after the activity stopped (persisted=$persisted)", completed)
            } finally {
                gate.release.countDown()
            }
        }
    }

    @Test
    @Config(shadows = [F29BloomGeneration::class], instrumentedPackages = ["com.miklushov.wordwisp.engine"])
    fun bloomPrefetchDoesNotGenerateWhileStopped() = runEmptyComposeUiTest {
        val gate = F29BloomGeneration.gate
        val engine = app.motionEngine()
        val prefs = app.getSharedPreferences("f29-bloom-prefetch", Context.MODE_PRIVATE)
        check(prefs.edit().putString(LANGUAGE_KEY, "en").putBoolean("sound", false).commit())
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            try {
                scenario.onActivity { it.setContent { App(engine, prefs, { launchDate }, { start }, { 10_000 }, { 1 }) } }
                waitUntil("Home is visible", 5_000) { motionTagExists("home-screen") }
                motionTag("mode:bloom").performClick()
                waitUntil("Bloom is playable and next-stage generation reached the gate", 5_000) {
                    motionTagExists("wheel") && gate.entered.count == 0L
                }
                scenario.moveToState(Lifecycle.State.CREATED)
                gate.release.countDown()
                assertFalse("Bloom stage 2 was generated after the activity stopped", gate.finished.await(2, SECONDS))
            } finally {
                gate.release.countDown()
            }
        }
    }

    private fun ComposeUiTest.hpOrNull() = if (motionTagExists("hp"))
        motionTag("hp").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current.toDouble()
    else null

    private fun prefsFile(name: String) = File(app.applicationInfo.dataDir, "shared_prefs/$name.xml")

    private inline fun blockPreferenceWrite(name: String, action: () -> Unit) {
        // Force a failed Android editor write while other preference files remain writable.
        val xml = prefsFile(name)
        val original = File("$xml.f29-original")
        if (xml.exists()) check(xml.renameTo(original))
        val obstacle = File(xml, "obstacle")
        val backup = File("$xml.bak")
        check(xml.mkdir() && obstacle.createNewFile() && backup.createNewFile())
        try {
            action()
        } finally {
            flushPrefs()
            check(obstacle.delete() && xml.delete() && backup.delete())
            if (original.exists()) check(original.renameTo(xml))
        }
    }

    private fun readDisk(name: String): SharedPreferences =
        (ReflectionHelpers.callConstructor(Class.forName("android.app.SharedPreferencesImpl"),
            ClassParameter.from(File::class.java, prefsFile(name)),
            ClassParameter.from(Int::class.javaPrimitiveType!!, Context.MODE_PRIVATE)) as SharedPreferences)
            .also { it.all }

    private fun flushPrefs() = ReflectionHelpers.callStaticMethod<Unit>(Class.forName("android.app.QueuedWork"), "waitToFinish")
}

class F29GenerationGate {
    val entered = CountDownLatch(1)
    val release = CountDownLatch(1)
    val finished = CountDownLatch(1)

    fun <T> observe(generate: () -> T): T {
        entered.countDown()
        check(release.await(15, SECONDS))
        return generate().also { finished.countDown() }
    }
}

@Implements(Engine::class, isInAndroidSdk = false)
class F29EndlessGeneration {
    @RealObject private lateinit var engine: Engine

    @Implementation
    protected fun endless(tier: Tier, index: Int): Level {
        fun generate(): Level = Shadow.directlyOn(engine, Engine::class.java, "endless",
            ClassParameter.from(Tier::class.java, tier), ClassParameter.from(Int::class.javaPrimitiveType!!, index))
        return if (tier == Tier.EASY && index == 1) gate.observe(::generate) else generate()
    }

    companion object { val gate = F29GenerationGate() }
}

@Implements(className = "com.miklushov.wordwisp.engine.Bloom", isInAndroidSdk = false)
class F29BloomGeneration {
    @RealObject private lateinit var bloom: Any

    @Implementation
    protected fun next(seed: Long, previous: BloomStage): BloomStage = gate.observe {
        Shadow.directlyOn(bloom, bloom.javaClass, "next",
            ClassParameter.from(Long::class.javaPrimitiveType!!, seed), ClassParameter.from(BloomStage::class.java, previous))
    }

    companion object { val gate = F29GenerationGate() }
}
