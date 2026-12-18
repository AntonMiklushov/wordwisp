package com.miklushov.wordwisp.ui

import android.content.Context
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.encode
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.readEngine
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** C166 cases A, A2, B, C and D with each language's actual preference keys. */
@RunWith(RobolectricTestRunner::class)
class F191LegacyMarkerOracleTest {
    private enum class Case(val playField: String?, val chaos: Boolean, val nextSaved: Boolean) {
        A("elapsed", false, true),
        A2("progress", false, true),
        B(null, false, false),
        C("elapsed", true, true),
        D(null, true, false),
    }

    @Test fun caseAEnglish() = verify("en", Case.A)
    @Test fun caseA2English() = verify("en", Case.A2)
    @Test fun caseBEnglish() = verify("en", Case.B)
    @Test fun caseCEnglish() = verify("en", Case.C)
    @Test fun caseDEnglish() = verify("en", Case.D)
    @Test fun caseARussian() = verify("ru", Case.A)
    @Test fun caseA2Russian() = verify("ru", Case.A2)
    @Test fun caseBRussian() = verify("ru", Case.B)
    @Test fun caseCRussian() = verify("ru", Case.C)
    @Test fun caseDRussian() = verify("ru", Case.D)

    private fun verify(language: String, case: Case) {
        val context = RuntimeEnvironment.getApplication()
        val engine = context.assets.readEngine(language)
        val tier = Tier.MEDIUM
        val index = if (language == "en") 607 else 455
        val salt = 777L
        val prefix = if (language == "en") "" else "$language:"
        val route = "endless:$tier:$index"
        val next = "endless:$tier:${index + 1}"
        val marker = "${prefix}shown:endless:$tier"
        val started = case.playField != null
        val priorBoard = engine.endless(tier, index, salt, case.chaos)
        val prefs = context.getSharedPreferences("f191-legacy-$language-${case.name}", Context.MODE_PRIVATE)
        check(prefs.edit().clear().currentTestInstall().putString("game-language", language)
            .putLong("endless-salt", salt).putInt("${prefix}index:$tier", index)
            .putBoolean("chaos", case.chaos).putString("${prefix}level:$route", priorBoard.encode(case.chaos))
            .apply {
                if (case.nextSaved) putString("${prefix}level:$next",
                    engine.endless(tier, index + 1, salt, case.chaos).encode(case.chaos))
                if (case.playField == "elapsed") putLong("${prefix}elapsed:$route", 0L)
                if (case.playField == "progress") putString("${prefix}progress:$route", "{}")
            }.commit())
        ProgressStore.closeSession(prefs, prefs, language) { Stamp(1_796_241_600_000L, 100L, 1) }
        fun verifyMarker() = assertEquals("$language ${case.name} migrated shown marker",
            route.takeIf { started }, prefs.getString(marker, null))
        verifyMarker()
        if (started) {
            // Omit the marker write from closeSession's output while keeping its cold-start cleanup.
            val migrated = checkNotNull(prefs.getString(marker, null))
            check(prefs.edit().remove(marker).commit())
            try {
                val failure = assertThrows(AssertionError::class.java) { verifyMarker() }
                println("F191 omitted marker mutation rejected: ${failure.message}")
            } finally {
                check(prefs.edit().putString(marker, migrated).commit())
            }
        }
        check(prefs.edit().putBoolean("chaos", !case.chaos).commit())
        val store = ProgressStore(prefs, language)
        val expectedChaos = if (started) case.chaos else !case.chaos
        val actual = runBlocking { store.endless({ engine }, tier, index) }
        fun flag(key: String) = JSONArray(checkNotNull(prefs.getString("${prefix}level:$key", null))).optBoolean(10)
        assertEquals("$language ${case.name} current board mode", expectedChaos, flag(route))
        assertEquals("$language ${case.name} current board", engine.endless(tier, index, salt, expectedChaos), actual)
        assertFalse("Legacy elapsed cleared", prefs.contains("${prefix}elapsed:$route"))
        assertFalse("Legacy progress cleared", prefs.contains("${prefix}progress:$route"))
        if (case.nextSaved) {
            val nextBoard = runBlocking { store.endless({ engine }, tier, index + 1) }
            assertEquals("Unstarted next board follows switch", !case.chaos, flag(next))
            assertEquals(engine.endless(tier, index + 1, salt, !case.chaos), nextBoard)
        }
    }
}
