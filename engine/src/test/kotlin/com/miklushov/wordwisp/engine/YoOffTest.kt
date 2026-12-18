package com.miklushov.wordwisp.engine

import org.junit.Assert.assertEquals
import org.junit.Test
import java.security.MessageDigest

internal val yoShape = (0..3).flatMap { listOf(Cell(0, it), Cell(it, 0)) }.toSet()

class YoOffTest {
    // Board fingerprints from 92dc268, beyond DailyGoldenTest and GoldenModesTest.
    private fun boards(lang: String): List<String> {
        val engine = if (lang == "en") shippedEngine() else Engine(asset("ru/lexicon.bin"), asset("ru/certified.bin"))
        fun pin(value: Any) = MessageDigest.getInstance("SHA-256").digest(value.toString().toByteArray())
            .take(12).joinToString("") { "%02x".format(it) }
        return buildList {
            for (tier in Tier.entries) add(pin(listOf(30, 31, 365).map { engine.daily(tier, it) }))
            for (chaos in listOf(false, true)) {
                add(pin(Tier.entries.map { engine.endless(it, 7, 42L, chaos) }))
                if (lang == "ru" || chaos) {
                    add(pin((engine.custom(yoShape, 7, chaos) as CustomResult.Filled).level))
                    add(pin(engine.bloomNext(7, engine.bloomStart(7, chaotic = chaos), chaotic = chaos)))
                }
            }
        }
    }

    @Test fun offBoardsStayStable() {
        assertEquals(listOf(
            "e69b6329465e7f54bbc91639",
            "3790d91e8bed2a67af13a6ef",
            "352491b5cad676b434e44a60",
            "f562d50ba3aaf76770a4cdb5",
            "97a8465a3231290e81984e72",
            "97a8465a3231290e81984e72",
            "0d3299912a3126d5bc564731",
            "bfb913aad0e94060e03f8154"), boards("en"))
        assertEquals(listOf(
            "f70a115af3ec09ad7aca4183",
            "fb9c9bc72714e26f14113219",
            "358446d4497a0533d126ebdc",
            "b992c19735ec79098c23ab6c",
            "00458b09919b102bf32ded30",
            "9ed48c6c8fe68340659e7eab",
            "3cc12852b28e5eebdba2e024",
            "c43e53f86401a0819560c066",
            "03561c77deab9dddf056b83c",
            "37e3d2d63d695210dc2ecfda"), boards("ru"))
    }

    @Test fun russianV5CodesStayStable() {
        assertEquals(listOf(
            "U4MVZ2400000QG",
            "U5MVZ2400001SR",
            "U4MVZ2400002P8",
            "U5MVZ2400003R0",
            "U4MVZ2400004M0",
            "U5MVZ2400005T8",
            "U4MVZ2400006NR",
            "U5MVZ2400007VG",
            "U4MVZ2400008GG",
            "U5MVZ2400009YR"),
            (0..9).map { ShareCode.encode(yoShape, it, "ru", it % 2 == 1) })
    }
}
