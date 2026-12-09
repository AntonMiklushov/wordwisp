package com.miklushov.wordwisp.engine

import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * CONCEPT, Stability contract: a Daily opened for the first time is the same wherever the generator and
 * dictionary versions are the same. This pins the first 30 Dailies per tier and language to a SHA-256 of
 * `"$day ${engine.daily(tier, day)}"`, i.e. of `Level.toString()`.
 *
 * What the pin is not: it is not the persisted board bytes (the saved JSON, `Level.encode()`). `toString()` also
 * prints `difficulty`, `step` and `ops`, which are generator diagnostics. The digests therefore change when
 * diagnostics change, even if no player-visible board does; regenerate them in that case too. A deliberate change
 * of the player-visible Daily must bump GEN_VERSION or DICT_VERSION. It covers `Engine.daily` only, not the app's
 * route/storage keys; F143PageHandoffOracleTest.beforeLaunchOpensTheWeekdayTierPreviewOfDayZero guards the weekday-tier key mapping.
 */
class DailyGoldenTest {
    private val expected = mapOf(
        "en EASY" to
            "60c77628daca7d9e5d56ebf9aac12ca4fea834ec1c87880377924c9d84463cb8",
        "en MEDIUM" to
            "66a6a65512f05e82f2322a675a1dc421c05222233e354f2ed41649dbacc894d3",
        "en HARD" to
            "bd4e1a339fa5584187d89b839f9401fb0757133854e29733570466610c7aaa22",
        "en EXPERT" to
            "09a43c92db2d7c8a6dcebb3b6cc624ec3363a75aca08f2015c2021152e275a45",
        "ru EASY" to
            "6c0cfc4dc7170cb2669f328f3c1f46eb1734ea37b047db261877db842fcb24b7",
        "ru MEDIUM" to
            "57618b89eac592eab6db2493a5a5059ceda0d06847ee1aafba717520852c7f5c",
        "ru HARD" to
            "480b7911e55c5f4892ea2c5bd07f3fbbb583fa6d861ffd503fb5c785210080ae",
        "ru EXPERT" to
            "6b364ca34c842c6300fb3ce3a8c7f247eac9763dafc0cbb540faa876a530b18d",
    )

    @Test fun firstThirtyDailiesPerTierAndLanguageAreUnchanged() {
        val actual = linkedMapOf<String, String>()
        for (language in listOf("en", "ru")) {
            val engine = d1Engine(language)
            for (tier in Tier.entries) {
                val digest = MessageDigest.getInstance("SHA-256")
                for (day in 0 until 30) digest.update("$day ${engine.daily(tier, day)}\n".toByteArray(Charsets.UTF_8))
                actual["$language $tier"] = digest.digest().joinToString("") { "%02x".format(it) }
            }
        }
        println("DAILY-GOLDEN " + actual.entries.joinToString(" ") { "${it.key}=${it.value}" })
        assertEquals("Daily level output changed (Level.toString digest, includes ops and diagnostics; generator ${GEN_VERSION}, dictionary ${DICT_VERSION})", expected, actual)
    }
}
