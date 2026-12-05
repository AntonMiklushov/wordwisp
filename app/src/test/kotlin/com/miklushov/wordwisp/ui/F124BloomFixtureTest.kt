package com.miklushov.wordwisp.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.readEngine
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class F124BloomFixtureTest {
    @Test fun englishLedgerRetainsItsOriginalStageBudget() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val checkpoints = F117BloomTest::class.java.getDeclaredMethod("checkpoints", Engine::class.java)
        checkpoints.isAccessible = true
        val output = ByteArrayOutputStream()
        val stdout = System.out
        PrintStream(output, true, Charsets.UTF_8.name()).use { capture ->
            try {
                System.setOut(capture)
                checkpoints.invoke(F117BloomTest(), app.assets.readEngine("en"))
            } finally {
                System.setOut(stdout)
            }
        }
        val summary = output.toString(Charsets.UTF_8.name()).lineSequence().first { it.startsWith("en: 16 runs,") }
        val stages = summary.substringAfter("en: 16 runs, ").substringBefore(" stages").toInt()
        assertEquals(summary, 560 + 15 * 40, stages)
    }
}
